@file:Suppress("DEPRECATION")

package com.pira.veloce

import android.app.AppOpsManager
import android.content.Context
import android.content.SharedPreferences
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class GpsUiState(val enabled: Boolean = false, val status: GpsStatus = GpsStatus.OFF)

/**
 * Explicit, device-local opt-in, separate from importable/exportable profiles.
 * The existing foreground VPN service owns injection even when the UI is closed.
 * No location permission, location reading, extra network requests or root needed.
 * All entry points except requestRefresh() are called on the main looper.
 */
internal object GpsSpoofing {
    private const val PREFS = "gps_spoofing"
    private const val ENABLED = "enabled"
    // About twice per second, so fused consumers never see a stale fix age out.
    private const val PERIOD_MS = 500L
    private val handler = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(GpsUiState())
    val state = mutableState.asStateFlow()
    private var preferences: SharedPreferences? = null
    private var engine: GpsMockEngine? = null
    private var service: Context? = null

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            if (service != null && (state.value.enabled ||
                    state.value.status == GpsStatus.CLEANUP_REQUIRED ||
                    state.value.status == GpsStatus.RESTORING))
                handler.postDelayed(this, PERIOD_MS)
        }
    }

    fun initialize(context: Context) {
        if (preferences != null) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        preferences = prefs
        engine = GpsMockEngine(AndroidGpsBackend(app, prefs))
        refresh()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        preferences?.edit()?.putBoolean(ENABLED, enabled)?.apply()
        refresh()
        schedule()
    }

    fun attachService(context: Context) {
        initialize(context)
        service = context
        refresh()
        schedule()
    }

    fun detachService(context: Context) {
        if (service !== context) return
        service = null
        handler.removeCallbacks(tick)
        // Restores real framework providers even if the session still says ON.
        refresh()
    }

    /** Called after a connection phase or exit-location change from any thread. */
    fun requestRefresh() {
        handler.post {
            refresh()
            schedule()
        }
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        if (service != null && (state.value.enabled ||
                state.value.status == GpsStatus.CLEANUP_REQUIRED ||
                state.value.status == GpsStatus.RESTORING))
            handler.postDelayed(tick, PERIOD_MS)
    }

    fun refresh() {
        val prefs = preferences ?: return
        val controller = engine ?: return
        val enabled = prefs.getBoolean(ENABLED, false)
        val session = Tunnel.live.value
        val connection = when {
            service == null || session.phase != Phase.ON -> GpsConnection.DISCONNECTED
            !session.vpn -> GpsConnection.PROXY
            else -> GpsConnection.VPN
        }
        val target = if (connection == GpsConnection.VPN)
            session.exit?.coordinates?.let {
                GpsTarget(ExitConnectionKey(session.id, session.started), it)
            } else null
        val status = controller.update(enabled, connection, target)
        mutableState.value = GpsUiState(enabled, status)
    }
}

private class AndroidGpsBackend(
    private val context: Context,
    private val prefs: SharedPreferences,
) : GpsProviderBackend {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val knownProviders = setOf("gps", "network", "fused", GOOGLE)

    // Google Play Services Fused Location mock state. Every enable/fix/disable
    // operation is serialized through one queue so callbacks can never land
    // out of order (e.g. a late enable resurrecting mock mode after disable).
    private var fusedClient: FusedLocationProviderClient? = null
    private val googleQueue = ArrayDeque<() -> Task<Void>>()
    private var googleBusy = false
    private var googleModeConfirmed = false
    private var googleEnablePending = false
    private var googleDisablePending = false
    private var googleConfirmedFix: GpsCoordinates? = null
    private var googlePendingFix: GpsCoordinates? = null
    private var googleError = false
    private var googleLastAttemptMs = 0L

    override fun allowed(): Boolean =
        appOps?.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(),
            context.packageName) == AppOpsManager.MODE_ALLOWED

    override fun locationEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return locations?.isLocationEnabled == true
        return Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE,
            Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF
    }

    override fun available(provider: String): Boolean =
        provider != GOOGLE || googleAvailable()

    private fun googleAvailable(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo("com.google.android.gms", 0)
        true
    }.getOrDefault(false) && runCatching { googleClient() }.isSuccess

    private fun googleClient(): FusedLocationProviderClient =
        fusedClient ?: LocationServices.getFusedLocationProviderClient(context)
            .also { fusedClient = it }

    override fun owned(): Set<String> =
        prefs.getStringSet("owned_providers", emptySet()).orEmpty().toSet()
            .intersect(knownProviders)

    private fun mark(provider: String, present: Boolean) {
        val next = if (present) owned() + provider else owned() - provider
        // Synchronous persistence only when adding/removing providers, so a process
        // killed mid-session can repair its own stale mock providers on next launch.
        check(prefs.edit().putStringSet("owned_providers", next).commit())
    }

    override fun install(provider: String) {
        require(provider in knownProviders)
        check(allowed())
        if (provider == GOOGLE) return installGoogle()
        val manager = checkNotNull(locations)
        // Persist an ownership intent before mutating Android so abrupt process
        // death during add/enabling still leaves a recoverable marker. A failed
        // add is also cleaned by the engine (non-test providers are handled as absent).
        mark(provider, true)
        try {
            manager.addTestProvider(
                provider,
                false, // no real network is needed for a synthetic fix
                provider == "gps",
                false,
                false,
                false,
                false,
                false,
                Criteria.POWER_LOW,
                if (provider == "network") Criteria.ACCURACY_COARSE
                else Criteria.ACCURACY_FINE,
            )
        } catch (_: IllegalArgumentException) {
            // Already a test provider (e.g. reinstalled after a partial failure);
            // enabling below is what matters.
        }
        manager.setTestProviderEnabled(provider, true)
    }

    private fun installGoogle() {
        if (googleModeConfirmed) return
        if (googleEnablePending) throw GpsPendingException()
        throttleGoogle()
        mark(GOOGLE, true)
        googleEnablePending = true
        googleError = false
        enqueueGoogle({ googleClient().setMockMode(true) }) { ok ->
            googleEnablePending = false
            googleModeConfirmed = ok
            googleError = !ok
            true
        }
        throw GpsPendingException()
    }

    override fun inject(provider: String, coordinates: GpsCoordinates) {
        check(allowed())
        if (provider == GOOGLE) return injectGoogle(coordinates)
        val fix = Location(provider).apply {
            latitude = coordinates.latitude
            longitude = coordinates.longitude
            // IP geolocation is only approximate (usually city/region level).
            accuracy = 5_000f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        checkNotNull(locations).setTestProviderLocation(provider, fix)
    }

    private fun injectGoogle(coordinates: GpsCoordinates) {
        if (!googleModeConfirmed) {
            if (googleEnablePending) throw GpsPendingException()
            check(!googleError) { "Google mock mode was rejected" }
            throw GpsPendingException()
        }
        if (googlePendingFix != null) {
            // Coalesce refreshes behind the in-flight fix instead of queueing
            // one task per tick; a confirmed fix for this target stays healthy.
            googlePendingFix = coordinates
            if (googleConfirmedFix == coordinates) return
            throw GpsPendingException()
        }
        if (googleError && googleConfirmedFix != coordinates) {
            throttleGoogle()
            googleError = false
        }
        googlePendingFix = coordinates
        val fix = Location("fused").apply {
            latitude = coordinates.latitude
            longitude = coordinates.longitude
            accuracy = 5_000f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        enqueueGoogle({ googleClient().setMockLocation(fix) }) { ok ->
            val sent = googlePendingFix
            val firstForTarget = googleConfirmedFix != sent
            googlePendingFix = null
            if (ok) {
                googleConfirmedFix = sent
                googleError = false
            } else googleError = true
            // Only a first confirmation (or an error) changes the status;
            // routine refreshes must not drive a refresh loop.
            firstForTarget || !ok
        }
        // The first fix for a target must be confirmed before claiming Active;
        // later refreshes of the same target do not flip the status back.
        if (googleConfirmedFix != coordinates) throw GpsPendingException()
    }

    override fun remove(provider: String): GpsRemoveResult {
        if (provider !in owned()) return GpsRemoveResult.REMOVED
        if (provider == GOOGLE) return removeGoogle()
        if (!allowed()) return GpsRemoveResult.FAILED
        val manager = locations ?: return GpsRemoveResult.FAILED
        try {
            manager.removeTestProvider(provider)
        } catch (_: IllegalArgumentException) {
            // The provider is no longer a test provider (e.g. Android restored it).
        } catch (_: Exception) {
            return GpsRemoveResult.FAILED
        }
        return if (runCatching { mark(provider, false) }.isSuccess)
            GpsRemoveResult.REMOVED else GpsRemoveResult.FAILED
    }

    private fun removeGoogle(): GpsRemoveResult {
        if (googleDisablePending) return GpsRemoveResult.PENDING
        if (!googleModeConfirmed && !googleEnablePending && googleConfirmedFix == null &&
            !googleError) {
            // Marker from an interrupted process with nothing confirmed in this
            // one: still ask Google to leave mock mode, below.
        }
        if (!allowed()) return GpsRemoveResult.FAILED
        runCatching { throttleGoogle() }.getOrElse { return GpsRemoveResult.PENDING }
        googleDisablePending = true
        enqueueGoogle({ googleClient().setMockMode(false) }) { ok ->
            googleDisablePending = false
            if (ok) {
                googleModeConfirmed = false
                googleConfirmedFix = null
                googlePendingFix = null
                googleError = false
                runCatching { mark(GOOGLE, false) }
            } else googleError = true
            true
        }
        return GpsRemoveResult.PENDING
    }

    /** At most one fresh Google attempt every two seconds after a failure. */
    private fun throttleGoogle() {
        val now = SystemClock.elapsedRealtime()
        check(now - googleLastAttemptMs >= 2_000L) { "Google mock retry throttled" }
        googleLastAttemptMs = now
    }

    private fun enqueueGoogle(operation: () -> Task<Void>, done: (Boolean) -> Boolean) {
        googleQueue.addLast {
            val task = runCatching(operation).getOrElse {
                // Surface a synchronous failure through the same callback path.
                com.google.android.gms.tasks.Tasks.forException(Exception(it))
            }
            task.addOnCompleteListener { completed ->
                val notify = done(completed.isSuccessful)
                googleBusy = false
                pumpGoogle()
                if (notify) GpsSpoofing.requestRefresh()
            }
            task
        }
        pumpGoogle()
    }

    private fun pumpGoogle() {
        if (googleBusy) return
        val next = googleQueue.removeFirstOrNull() ?: return
        googleBusy = true
        next()
    }

    private companion object {
        const val GOOGLE = "google"
    }
}
