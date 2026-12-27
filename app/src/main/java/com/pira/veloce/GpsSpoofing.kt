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

internal data class GpsUiState(
    val enabled: Boolean = false,
    val status: GpsStatus = GpsStatus.OFF,
    val target: GpsTarget? = null,
    val exitLabel: String? = null,
) {
    val diagnosticTarget: GpsTarget?
        get() = target?.takeIf {
            enabled && status in setOf(GpsStatus.SYNCING, GpsStatus.ACTIVE, GpsStatus.DEGRADED)
        }
}

/**
 * Explicit, device-local opt-in, separate from importable/exportable profiles.
 * The existing foreground VPN service owns injection even when the UI is closed.
 * Injection requires no real-location read. The separate foreground guide can
 * request read permission for a user-initiated local diagnostic.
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
            if (shouldTick()) handler.postDelayed(this, PERIOD_MS)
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
        schedule()
    }

    /** Called after a connection phase or exit-location change from any thread. */
    fun requestRefresh() {
        handler.post {
            refresh()
            schedule()
        }
    }

    private fun shouldTick(): Boolean =
        state.value.status == GpsStatus.RESTORING ||
            (service != null && (state.value.enabled ||
                state.value.status == GpsStatus.CLEANUP_REQUIRED))

    private fun schedule() {
        handler.removeCallbacks(tick)
        if (shouldTick()) handler.postDelayed(tick, PERIOD_MS)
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
        mutableState.value = GpsUiState(enabled, status, target.takeIf { enabled },
            session.exit?.label?.takeIf { enabled && target != null })
    }
}

private class AndroidGpsBackend(
    private val context: Context,
    private val prefs: SharedPreferences,
) : GpsProviderBackend {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val knownProviders = setOf("gps", "network", "fused", GOOGLE)

    // One Google operation at a time. Capture the coordinates of the actual
    // submitted fix, never those of a subsequent refresh.
    private var fusedClient: FusedLocationProviderClient? = null
    private var googleBusy = false
    private var googleModeConfirmed = false
    private var googleConfirmedFix: GpsCoordinates? = null
    private var googleFailure = false
    private var googleRemoveFailed = false
    private var googleRemoveRetryAt = 0L

    override fun allowed(): Boolean =
        appOps?.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(),
            context.packageName) == AppOpsManager.MODE_ALLOWED

    override fun locationEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return locations?.isLocationEnabled == true
        return Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE,
            Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF
    }

    override fun available(provider: String): Boolean = when (provider) {
        GOOGLE -> googleAvailable()
        "fused" -> locations?.allProviders?.contains(provider) == true
        else -> true
    }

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

    private fun reportGoogleFailure() {
        if (googleFailure) {
            googleFailure = false
            // The engine owns the retry delay and keeps its warning until success.
            error("Google mock operation failed")
        }
    }

    private fun installGoogle() {
        reportGoogleFailure()
        if (googleModeConfirmed) return
        if (googleBusy) throw GpsPendingException()
        if (GOOGLE !in owned()) mark(GOOGLE, true)
        runGoogle({ googleClient().setMockMode(true) }) { ok ->
            googleModeConfirmed = ok
            googleFailure = !ok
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
        reportGoogleFailure()
        if (!googleModeConfirmed) installGoogle()
        // Keep a previously confirmed fix healthy during routine refreshes.
        if (googleBusy) {
            if (googleConfirmedFix == coordinates) return
            throw GpsPendingException()
        }
        val fix = Location("fused").apply {
            latitude = coordinates.latitude
            longitude = coordinates.longitude
            accuracy = 5_000f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        runGoogle({ googleClient().setMockLocation(fix) }) { ok ->
            val firstForTarget = googleConfirmedFix != coordinates
            if (ok) {
                googleConfirmedFix = coordinates
            } else {
                // Invalidate the old confirmation and retry mock mode after
                // the engine's backoff. Never report a failed fix as healthy.
                googleConfirmedFix = null
                googleModeConfirmed = false
                googleFailure = true
            }
            firstForTarget || !ok
        }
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
        if (googleBusy) return if (googleRemoveFailed) GpsRemoveResult.FAILED
            else GpsRemoveResult.PENDING
        if (!allowed()) return GpsRemoveResult.FAILED
        if (SystemClock.elapsedRealtime() < googleRemoveRetryAt)
            return GpsRemoveResult.FAILED
        runGoogle({ googleClient().setMockMode(false) }) { ok ->
            if (ok) {
                googleModeConfirmed = false
                googleConfirmedFix = null
                googleFailure = false
            }
            val removed = ok && runCatching { mark(GOOGLE, false) }.isSuccess
            googleRemoveFailed = !removed
            googleRemoveRetryAt = if (removed) 0L else SystemClock.elapsedRealtime() + 5_000L
            true
        }
        return if (googleRemoveFailed) GpsRemoveResult.FAILED else GpsRemoveResult.PENDING
    }

    private fun runGoogle(operation: () -> Task<Void>, done: (Boolean) -> Boolean) {
        check(!googleBusy)
        googleBusy = true
        // Explicit Exception for the Google Tasks API, including synchronous errors.
        val task = runCatching(operation).getOrElse {
            com.google.android.gms.tasks.Tasks.forException(Exception(it))
        }
        task.addOnCompleteListener { completed ->
            googleBusy = false
            val notify = done(completed.isSuccessful)
            if (notify || GpsSpoofing.state.value.status == GpsStatus.RESTORING ||
                GpsSpoofing.state.value.status == GpsStatus.CLEANUP_REQUIRED)
                GpsSpoofing.requestRefresh()
        }
    }

    private companion object {
        const val GOOGLE = "google"
    }
}
