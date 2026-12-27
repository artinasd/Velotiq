package com.pira.veloce

import org.junit.Assert.*
import org.junit.Test

class GpsMockEngineTest {
    private val point = checkNotNull(GpsCoordinates.from(52.52, 13.405))
    private val target = GpsTarget(ExitConnectionKey("node-1", 1_000), point)

    private class Backend : GpsProviderBackend {
        var permission = true
        var locationOn = true
        var failInstall: String? = null
        var failInject: String? = null
        var failRemove: String? = null
        var pendingRemove: String? = null
        var pendingInject: String? = null
        var unavailable: String? = null
        val providers = linkedSetOf<String>()
        val operations = mutableListOf<String>()
        val fixes = mutableMapOf<String, GpsCoordinates>()
        override fun allowed() = permission
        override fun available(provider: String) = provider != unavailable
        override fun locationEnabled() = locationOn
        override fun owned() = providers.toSet()
        override fun install(provider: String) {
            operations += "install:$provider"
            check(permission && provider != failInstall)
            check(providers.add(provider))
        }
        override fun inject(provider: String, coordinates: GpsCoordinates) {
            operations += "inject:$provider"
            if (provider == pendingInject) throw GpsPendingException()
            check(permission && provider in providers && provider != failInject)
            fixes[provider] = coordinates
        }
        override fun remove(provider: String): GpsRemoveResult {
            operations += "remove:$provider"
            if (provider == pendingRemove) return GpsRemoveResult.PENDING
            if (!permission || provider == failRemove) return GpsRemoveResult.FAILED
            providers.remove(provider)
            fixes.remove(provider)
            return GpsRemoveResult.REMOVED
        }
    }

    @Test fun coordinateValidation() {
        assertNull(GpsCoordinates.from(Double.NaN, 1.0))
        assertNull(GpsCoordinates.from(1.0, Double.POSITIVE_INFINITY))
        assertNull(GpsCoordinates.from(90.001, 0.0))
        assertNull(GpsCoordinates.from(0.0, -180.001))
        assertNotNull(GpsCoordinates.from(0.0, 0.0))
        assertNotNull(GpsCoordinates.from(-90.0, 180.0))
        assertEquals(52.52, point.latitude, 0.0)
    }

    @Test fun defaultOffDoesNotTouchProviders() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        assertEquals(GpsStatus.OFF, engine.update(false, GpsConnection.VPN, target))
        assertTrue(backend.operations.isEmpty())
    }

    @Test fun setupRequiresPermissionAndLocation() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        backend.permission = false
        assertEquals(GpsStatus.NEEDS_PERMISSION, engine.update(true, GpsConnection.VPN, target))
        backend.permission = true
        backend.locationOn = false
        assertEquals(GpsStatus.LOCATION_OFF, engine.update(true, GpsConnection.VPN, target))
        backend.locationOn = true
        assertEquals(GpsStatus.READY, engine.update(true, GpsConnection.DISCONNECTED, null))
        assertEquals(GpsStatus.PROXY_ONLY, engine.update(true, GpsConnection.PROXY, target))
        assertEquals(GpsStatus.WAITING_EXIT, engine.update(true, GpsConnection.VPN, null))
        assertTrue(backend.operations.isEmpty())
    }

    @Test fun activeRequiresCoreProvidersAndRefreshesWithoutReinstalling() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertEquals(setOf("gps", "network", "fused", "google"), backend.providers)
        assertEquals(setOf("gps", "network", "fused", "google"), backend.fixes.keys)
        backend.operations.clear()
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertEquals(listOf("inject:gps", "inject:network", "inject:fused", "inject:google"),
            backend.operations)
    }

    @Test fun optionalFailureKeepsHealthyProvidersAndReportsDegraded() {
        val backend = Backend()
        var now = 0L
        val engine = GpsMockEngine(backend) { now }
        backend.failInstall = "fused"
        assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        assertEquals(setOf("gps", "network", "google"), backend.providers)
        // No rollback: healthy fixes stay, and the failed source is retried later.
        assertEquals(point, backend.fixes["gps"])
        backend.failInstall = null
        repeat(30) {
            assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        }
        now = 5_000L
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertTrue("fused" in backend.providers)
    }

    @Test fun failedGoogleFixKeepsWarningThroughoutRetryUntilConfirmed() {
        val backend = Backend()
        var now = 0L
        val engine = GpsMockEngine(backend) { now }
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        backend.failInject = "google"
        assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        backend.operations.clear()
        repeat(20) {
            assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        }
        assertFalse("Google retried before cooldown", "inject:google" in backend.operations)
        assertEquals(point, backend.fixes["gps"])
        now = 5_000L
        backend.failInject = null
        backend.pendingInject = "google"
        repeat(5) {
            assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        }
        backend.pendingInject = null
        backend.failInject = "google"
        assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        now += 5_000L
        backend.failInject = null
        backend.pendingInject = "google"
        assertEquals(GpsStatus.DEGRADED, engine.update(true, GpsConnection.VPN, target))
        backend.pendingInject = null
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
    }

    @Test fun setupDoesNotSwitchBackToInstructionsDuringProviderRetries() {
        for (status in listOf(GpsStatus.READY, GpsStatus.WAITING_EXIT, GpsStatus.SYNCING,
            GpsStatus.ACTIVE, GpsStatus.DEGRADED, GpsStatus.ERROR, GpsStatus.PROXY_ONLY)) {
            assertTrue(status.name, status.setupComplete)
        }
        assertFalse(GpsStatus.NEEDS_PERMISSION.setupComplete)
        assertFalse(GpsStatus.LOCATION_OFF.setupComplete)
    }

    @Test fun reenableWaitsForPendingCleanupBeforeInstallingProviders() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        engine.update(true, GpsConnection.VPN, target)
        backend.pendingRemove = "google"
        assertEquals(GpsStatus.RESTORING, engine.update(false, GpsConnection.VPN, target))
        backend.operations.clear()
        assertEquals(GpsStatus.RESTORING, engine.update(true, GpsConnection.VPN, target))
        assertTrue(backend.operations.all { it.startsWith("remove:") })
        backend.pendingRemove = null
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
    }

    @Test fun pendingGoogleFixReportsSyncingNotActive() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        backend.pendingInject = "google"
        assertEquals(GpsStatus.SYNCING, engine.update(true, GpsConnection.VPN, target))
        assertEquals(point, backend.fixes["gps"])
        backend.pendingInject = null
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
    }

    @Test fun unavailableGoogleStillActivatesFrameworkProviders() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        backend.unavailable = "google"
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertEquals(setOf("gps", "network", "fused"), backend.providers)
    }

    @Test fun pendingRemovalReportsRestoring() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        engine.update(true, GpsConnection.VPN, target)
        backend.pendingRemove = "google"
        assertEquals(GpsStatus.RESTORING, engine.update(false, GpsConnection.VPN, target))
        backend.pendingRemove = null
        assertEquals(GpsStatus.OFF, engine.update(false, GpsConnection.VPN, target))
        assertTrue(backend.providers.isEmpty())
    }

    @Test fun disconnectAndDisableRemoveBothProviders() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        engine.update(true, GpsConnection.VPN, target)
        assertEquals(GpsStatus.READY, engine.update(true, GpsConnection.DISCONNECTED, null))
        assertTrue(backend.providers.isEmpty())
        assertTrue(backend.fixes.isEmpty())
        engine.update(true, GpsConnection.VPN, target)
        assertEquals(GpsStatus.OFF, engine.update(false, GpsConnection.VPN, target))
        assertTrue(backend.providers.isEmpty())
    }

    @Test fun missingOrChangedExitCannotRetainOldMock() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        engine.update(true, GpsConnection.VPN, target)
        assertEquals(GpsStatus.WAITING_EXIT, engine.update(true, GpsConnection.VPN, null))
        assertTrue(backend.providers.isEmpty())
        engine.update(true, GpsConnection.VPN, target)
        backend.operations.clear()
        val changed = GpsTarget(ExitConnectionKey("node-2", 2_000),
            checkNotNull(GpsCoordinates.from(35.68, 139.69)))
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, changed))
        assertEquals(listOf("inject:gps", "inject:network", "inject:fused", "inject:google"),
            backend.operations)
        assertEquals(changed.coordinates, backend.fixes["gps"])
    }

    @Test fun requiredFailureNeverShowsActiveButKeepsHealthyProviders() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        backend.failInstall = "network"
        assertEquals(GpsStatus.ERROR, engine.update(true, GpsConnection.VPN, target))
        assertEquals(setOf("gps", "fused", "google"), backend.providers)
        backend.failInstall = null
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        backend.failInject = "network"
        assertEquals(GpsStatus.ERROR, engine.update(true, GpsConnection.VPN, target))
        assertEquals(point, backend.fixes["gps"])
        backend.failInject = null
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
    }

    @Test fun revocationAndFailedCleanupRemainVisibleUntilRestored() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        engine.update(true, GpsConnection.VPN, target)
        backend.permission = false
        assertEquals(GpsStatus.CLEANUP_REQUIRED, engine.update(true, GpsConnection.VPN, target))
        assertEquals(GpsStatus.CLEANUP_REQUIRED, engine.update(false, GpsConnection.VPN, target))
        backend.permission = true
        backend.failRemove = "gps"
        assertEquals(GpsStatus.CLEANUP_REQUIRED, engine.update(false, GpsConnection.VPN, target))
        assertEquals(setOf("gps"), backend.providers)
        backend.failRemove = null
        assertEquals(GpsStatus.OFF, engine.update(false, GpsConnection.VPN, target))
        assertTrue(backend.providers.isEmpty())
    }

    @Test fun interruptedProcessMarkersAreRecoveredBeforeAnyNewFix() {
        val backend = Backend()
        backend.providers.addAll(listOf("gps", "network"))
        val engine = GpsMockEngine(backend)
        assertEquals(GpsStatus.OFF, engine.update(false, GpsConnection.DISCONNECTED, null))
        assertTrue(backend.providers.isEmpty())
    }

    @Test fun allGuideStringsHaveAllSevenLanguages() {
        assertEquals(listOf("en", "fa", "ar", "zh", "ru", "de", "tr"), gpsLanguages)
        assertTrue(gpsStringKeys().size >= 50)
        for (key in gpsStringKeys()) {
            val translations = gpsLanguages.map { gpsText(it, key) }
            assertTrue("Empty translation: $key", translations.all { it.isNotBlank() })
            assertEquals("Duplicated translation: $key", gpsLanguages.size, translations.toSet().size)
            assertEquals(gpsText("en", key), gpsText("unsupported", key))
        }
    }
}
