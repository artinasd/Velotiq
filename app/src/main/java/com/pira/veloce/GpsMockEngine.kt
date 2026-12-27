package com.pira.veloce

/** Approximate public IP-geolocation coordinates, never the phone's real fix. */
@ConsistentCopyVisibility
data class GpsCoordinates private constructor(val latitude: Double, val longitude: Double) {
    companion object {
        fun from(latitude: Double, longitude: Double): GpsCoordinates? =
            if (latitude.isFinite() && longitude.isFinite() &&
                latitude in -90.0..90.0 && longitude in -180.0..180.0)
                GpsCoordinates(latitude, longitude)
            else null
    }
}

internal data class GpsTarget(val connection: ExitConnectionKey, val coordinates: GpsCoordinates)
internal enum class GpsConnection { DISCONNECTED, VPN, PROXY }

/** READY means setup passed, not that any location has been spoofed. */
internal enum class GpsStatus {
    OFF, NEEDS_PERMISSION, LOCATION_OFF, READY, PROXY_ONLY, WAITING_EXIT,
    ACTIVE, ERROR, CLEANUP_REQUIRED
}

/** Android boundary, separated so the lifecycle can be tested without a device. */
internal interface GpsProviderBackend {
    fun allowed(): Boolean
    fun locationEnabled(): Boolean
    /** Providers installed by Veloce, including markers from an interrupted process. */
    fun owned(): Set<String>
    fun install(provider: String)
    fun inject(provider: String, coordinates: GpsCoordinates)
    /** True when removed or confirmed absent; false if restoration is unconfirmed. */
    fun remove(provider: String): Boolean
}

/**
 * Drive both Android framework GPS and network test providers only for the current
 * VPN connection. A new connection, a missing exit, disable or revoked permission
 * always tears down the old target. This does not claim to alter GNSS hardware.
 * All calls are serialized by the Android coordinator on the main looper.
 */
internal class GpsMockEngine(private val backend: GpsProviderBackend) {
    private val providers = listOf("gps", "network")
    private var active: GpsTarget? = null

    fun clear(): Boolean {
        active = null
        // Attempt both removals even when the first one fails.
        var restored = true
        for (provider in backend.owned()) {
            if (!runCatching { backend.remove(provider) }.getOrDefault(false))
                restored = false
        }
        return restored
    }

    private fun inactive(status: GpsStatus) =
        if (clear()) status else GpsStatus.CLEANUP_REQUIRED

    fun update(enabled: Boolean, connection: GpsConnection, target: GpsTarget?): GpsStatus {
        if (!enabled) return inactive(GpsStatus.OFF)
        if (!runCatching { backend.allowed() }.getOrDefault(false))
            return inactive(GpsStatus.NEEDS_PERMISSION)
        if (!runCatching { backend.locationEnabled() }.getOrDefault(false))
            return inactive(GpsStatus.LOCATION_OFF)
        if (connection == GpsConnection.PROXY) return inactive(GpsStatus.PROXY_ONLY)
        if (connection != GpsConnection.VPN) return inactive(GpsStatus.READY)
        if (target == null) return inactive(GpsStatus.WAITING_EXIT)

        if (active != target && !clear()) return GpsStatus.CLEANUP_REQUIRED
        return try {
            if (active == null) providers.forEach(backend::install)
            for (provider in providers) backend.inject(provider, target.coordinates)
            check(backend.allowed()) // permission may have changed mid-injection
            // Do not display ACTIVE until every required provider accepted a fix.
            active = target
            GpsStatus.ACTIVE
        } catch (_: Exception) {
            inactive(GpsStatus.ERROR)
        }
    }
}
