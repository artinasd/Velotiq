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

/**
 * READY means setup passed, not that any location has been spoofed. SYNCING
 * means an asynchronous source (Google Play Services) has not confirmed the
 * current fix yet, DEGRADED means the core GPS/network fixes are live but an
 * optional fused source failed, and RESTORING means removal is still pending
 * confirmation. None of those is reported as plain ACTIVE.
 */
internal enum class GpsStatus {
    OFF, NEEDS_PERMISSION, LOCATION_OFF, READY, PROXY_ONLY, WAITING_EXIT,
    SYNCING, ACTIVE, DEGRADED, ERROR, RESTORING, CLEANUP_REQUIRED
}

/** Setup prerequisites are separate from the health of the running providers. */
internal val GpsStatus.setupComplete: Boolean
    get() = when (this) {
        GpsStatus.READY, GpsStatus.PROXY_ONLY, GpsStatus.WAITING_EXIT,
        GpsStatus.SYNCING, GpsStatus.ACTIVE, GpsStatus.DEGRADED, GpsStatus.ERROR -> true
        else -> false
    }

/** Thrown by a backend when an operation was queued but is not confirmed yet. */
internal class GpsPendingException : Exception("mock operation pending")

internal enum class GpsRemoveResult { REMOVED, PENDING, FAILED }

/** Android boundary, separated so the lifecycle can be tested without a device. */
internal interface GpsProviderBackend {
    fun allowed(): Boolean
    fun locationEnabled(): Boolean
    /** Whether this source exists on the device at all (e.g. Google Play Services). */
    fun available(provider: String): Boolean = true
    /** Providers installed by Veloce, including markers from an interrupted process. */
    fun owned(): Set<String>
    fun install(provider: String)
    fun inject(provider: String, coordinates: GpsCoordinates)
    /** REMOVED when removed or confirmed absent, PENDING while an async removal runs. */
    fun remove(provider: String): GpsRemoveResult
}

/**
 * Drive the Android framework GPS, network and fused test providers plus the
 * Google Play Services Fused Location mock mode, only for the current VPN
 * connection. A single failing source never tears down the healthy ones: the
 * core GPS/network pair decides ACTIVE/ERROR, while fused/Google failures are
 * surfaced as SYNCING (unconfirmed) or DEGRADED. A new connection, a missing
 * exit, disable or revoked permission always removes the old target. This does
 * not claim to alter GNSS hardware. All calls are serialized by the Android
 * coordinator on the main looper; asynchronous Google callbacks are serialized
 * inside the backend.
 */
internal class GpsMockEngine(
    private val backend: GpsProviderBackend,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val required = listOf("gps", "network")
    private val optional = listOf("fused", "google")
    private val installed = mutableSetOf<String>()
    private val failedOptional = mutableMapOf<String, Long>()
    private var active: GpsTarget? = null
    private var cleaning = false

    /** True when every owned provider is confirmed removed. */
    fun clear(): Boolean = clearResult() == GpsRemoveResult.REMOVED

    private fun clearResult(): GpsRemoveResult {
        active = null
        cleaning = true
        // Attempt every removal even when an earlier one fails or is pending.
        var result = GpsRemoveResult.REMOVED
        for (provider in backend.owned()) {
            val removed = runCatching { backend.remove(provider) }
                .getOrDefault(GpsRemoveResult.FAILED)
            if (removed == GpsRemoveResult.REMOVED) installed.remove(provider)
            else if (removed == GpsRemoveResult.PENDING &&
                result == GpsRemoveResult.REMOVED) result = GpsRemoveResult.PENDING
            else if (removed == GpsRemoveResult.FAILED) result = GpsRemoveResult.FAILED
        }
        if (result == GpsRemoveResult.REMOVED) {
            installed.clear()
            failedOptional.clear()
            cleaning = false
        }
        return result
    }

    private fun inactive(status: GpsStatus): GpsStatus = when (clearResult()) {
        GpsRemoveResult.REMOVED -> status
        GpsRemoveResult.PENDING -> GpsStatus.RESTORING
        GpsRemoveResult.FAILED -> GpsStatus.CLEANUP_REQUIRED
    }

    fun update(enabled: Boolean, connection: GpsConnection, target: GpsTarget?): GpsStatus {
        if (!enabled) return inactive(GpsStatus.OFF)
        if (!runCatching { backend.allowed() }.getOrDefault(false))
            return inactive(GpsStatus.NEEDS_PERMISSION)
        if (!runCatching { backend.locationEnabled() }.getOrDefault(false))
            return inactive(GpsStatus.LOCATION_OFF)
        if (connection == GpsConnection.PROXY) return inactive(GpsStatus.PROXY_ONLY)
        if (connection != GpsConnection.VPN) return inactive(GpsStatus.READY)
        if (target == null) return inactive(GpsStatus.WAITING_EXIT)

        // A stale target from an interrupted process must go before a new fix;
        // a live target change keeps healthy providers and just re-injects.
        if (cleaning || (active == null && backend.owned().isNotEmpty() && installed.isEmpty())) {
            when (clearResult()) {
                GpsRemoveResult.REMOVED -> Unit
                GpsRemoveResult.PENDING -> return GpsStatus.RESTORING
                GpsRemoveResult.FAILED -> return GpsStatus.CLEANUP_REQUIRED
            }
        }

        var requiredFailed = false
        var pending = false
        for (provider in required + optional) {
            if (provider in optional &&
                !runCatching { backend.available(provider) }.getOrDefault(false)) {
                failedOptional.remove(provider)
                continue
            }
            // Use elapsed time, independent of UI refreshes or asynchronous
            // callbacks. Keep the warning through pending retries until a
            // fresh fix actually succeeds, including failures after install.
            val retryAt = failedOptional[provider]
            if (retryAt != null && nowMs() < retryAt) continue
            try {
                if (provider !in installed) {
                    backend.install(provider)
                    installed.add(provider)
                }
                backend.inject(provider, target.coordinates)
                failedOptional.remove(provider)
            } catch (_: GpsPendingException) {
                pending = true
            } catch (_: Exception) {
                if (provider in required) requiredFailed = true
                else {
                    failedOptional[provider] = nowMs() + 5_000L
                }
            }
        }
        if (!runCatching { backend.allowed() }.getOrDefault(false))
            return inactive(GpsStatus.NEEDS_PERMISSION)
        if (requiredFailed) {
            // Healthy sources stay installed; the next refresh retries the
            // failed required provider instead of rolling everything back.
            active = null
            return GpsStatus.ERROR
        }
        active = target
        return when {
            failedOptional.isNotEmpty() -> GpsStatus.DEGRADED
            pending -> GpsStatus.SYNCING
            else -> GpsStatus.ACTIVE
        }
    }
}
