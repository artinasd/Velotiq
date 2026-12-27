@file:Suppress("DEPRECATION")

package com.pira.veloce

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private enum class LocationAccess { NONE, APPROXIMATE, PRECISE }

private fun locationAccess(context: Context): LocationAccess = when {
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED -> LocationAccess.PRECISE
    context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED -> LocationAccess.APPROXIMATE
    else -> LocationAccess.NONE
}

/**
 * Optional one-shot diagnostic on explicit user action. Neither the service nor
 * the mock engine reads locations. The sampled fix is never logged, persisted
 * or sent by Veloce. Only the diagnostic outcome reaches the UI.
 */
@Composable
internal fun GpsLocationPermissionCard(state: GpsUiState) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lang = LocalLang.current
    var access by remember { mutableStateOf(locationAccess(context)) }
    var requested by rememberSaveable { mutableIntStateOf(0) }
    var handled by rememberSaveable { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Pair<GpsTarget?, String>?>(null) }
    var permissionPending by rememberSaveable { mutableStateOf(false) }
    val target = state.diagnosticTarget
    DisposableEffect(context, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) access = locationAccess(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionPending = false
        access = locationAccess(context)
        if (access != LocationAccess.NONE) requested++
        else result = target to "read_denied"
    }

    LaunchedEffect(requested, lifecycle, context, target) {
        if (handled == requested) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (handled == requested) return@repeatOnLifecycle
            handled = requested
            val allowed = locationAccess(context)
            access = allowed
            if (allowed == LocationAccess.NONE) {
                result = target to "read_denied"
            } else if (target == null || GpsSpoofing.state.value.diagnosticTarget != target) {
                result = target to "read_wait"
            } else {
                result = target to "read_checking"
                try {
                    val key = verifyLocation(context, target.coordinates, allowed)
                    if (GpsSpoofing.state.value.diagnosticTarget == target) result = target to key
                } finally {
                    if (result == (target to "read_checking"))
                        result = target to "read_cancelled"
                }
            }
        }
    }

    val currentResult = result?.takeIf { it.first == target }?.second
    val checking = currentResult == "read_checking"
    CardBox {
        Label(gpsText(lang, "read_title"))
        Text(gpsText(lang, "read_detail"), fontSize = 13.sp, color = Mist, lineHeight = 19.sp)
        Text(gpsText(lang, when (access) {
            LocationAccess.NONE -> "read_no_permission"
            LocationAccess.APPROXIMATE -> "read_approx"
            LocationAccess.PRECISE -> "read_precise"
        }), fontSize = 13.sp, color = Mist)
        Button(
            enabled = !permissionPending && !checking,
            onClick = {
                access = locationAccess(context)
                if (access == LocationAccess.NONE) {
                    permissionPending = true
                    launcher.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ))
                } else requested++
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(gpsText(lang, if (access == LocationAccess.NONE) "read_allow" else "read_check"))
        }
        OutlinedButton(
            enabled = !permissionPending && !checking,
            onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                }.onFailure { result = target to "settings_failed" }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(gpsText(lang, "read_app_settings")) }
        val visible = currentResult ?: if (target == null) "read_wait" else null
        if (visible != null)
            Text(gpsText(lang, visible), fontSize = 13.sp, lineHeight = 19.sp,
                color = if (visible == "read_match") tint else Mist)
    }
}

private suspend fun verifyLocation(
    context: Context, target: GpsCoordinates, access: LocationAccess,
): String {
    val google = runCatching {
        context.packageManager.getPackageInfo("com.google.android.gms", 0)
    }.isSuccess
    val start = SystemClock.elapsedRealtimeNanos()
    val fix = try {
        withTimeoutOrNull(10_000L) {
            if (google) readGoogle(context, access) else readFramework(context, access, start)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } ?: return "read_unavailable"
    // A cached result from before this check cannot establish a current fix.
    if (fix.elapsedRealtimeNanos < start) return "read_unavailable"
    val mock = if (Build.VERSION.SDK_INT >= 31) fix.isMock else fix.isFromMockProvider
    val distance = FloatArray(1)
    Location.distanceBetween(fix.latitude, fix.longitude, target.latitude, target.longitude, distance)
    val tolerance = if (access == LocationAccess.PRECISE) 100f else 10_000f
    return if (mock && distance[0] <= tolerance) "read_match" else "read_mismatch"
}

private suspend fun readGoogle(context: Context, access: LocationAccess): Location? =
    suspendCancellableCoroutine { continuation ->
        val token = CancellationTokenSource()
        continuation.invokeOnCancellation { token.cancel() }
        val priority = if (access == LocationAccess.PRECISE) Priority.PRIORITY_HIGH_ACCURACY
            else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = CurrentLocationRequest.Builder()
            .setPriority(priority)
            .setMaxUpdateAgeMillis(0L)
            .setDurationMillis(8_000L)
            .build()
        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(request, token.token)
            .addOnCompleteListener { task ->
                if (continuation.isActive) continuation.resume(if (task.isSuccessful) task.result else null)
            }
    }

private suspend fun readFramework(context: Context, access: LocationAccess, start: Long): Location? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val provider = if (access == LocationAccess.PRECISE) LocationManager.GPS_PROVIDER
        else LocationManager.NETWORK_PROVIDER
    var listener: LocationListener? = null
    try {
        return suspendCancellableCoroutine { continuation ->
            val receiver = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (location.elapsedRealtimeNanos >= start && continuation.isActive)
                        continuation.resume(location)
                }
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) {
                    if (continuation.isActive) continuation.resume(null)
                }
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            listener = receiver
            manager.requestLocationUpdates(provider, 0L, 0f, receiver, Looper.getMainLooper())
        }
    } finally {
        listener?.let { runCatching { manager.removeUpdates(it) } }
    }
}
