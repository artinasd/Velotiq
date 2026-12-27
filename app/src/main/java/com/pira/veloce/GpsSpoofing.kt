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
    private const val PERIOD_MS = 1_000L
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
                    state.value.status == GpsStatus.CLEANUP_REQUIRED))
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
                state.value.status == GpsStatus.CLEANUP_REQUIRED))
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
    private val knownProviders = setOf("gps", "network")

    override fun allowed(): Boolean =
        appOps?.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(),
            context.packageName) == AppOpsManager.MODE_ALLOWED

    override fun locationEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return locations?.isLocationEnabled == true
        return Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE,
            Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF
    }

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
        val manager = checkNotNull(locations)
        check(allowed())
        // Persist an ownership intent before mutating Android so abrupt process
        // death during add/enabling still leaves a recoverable marker. A failed
        // add is also cleaned by the engine (non-test providers are handled as absent).
        mark(provider, true)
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
            if (provider == "gps") Criteria.ACCURACY_FINE else Criteria.ACCURACY_COARSE,
        )
        manager.setTestProviderEnabled(provider, true)
    }

    override fun inject(provider: String, coordinates: GpsCoordinates) {
        check(allowed())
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

    override fun remove(provider: String): Boolean {
        if (provider !in owned()) return true
        if (!allowed()) return false
        val manager = locations ?: return false
        try {
            manager.removeTestProvider(provider)
        } catch (_: IllegalArgumentException) {
            // The provider is no longer a test provider (e.g. Android restored it).
        } catch (_: Exception) {
            return false
        }
        return runCatching { mark(provider, false) }.isSuccess
    }
}
