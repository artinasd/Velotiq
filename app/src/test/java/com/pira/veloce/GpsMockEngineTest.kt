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
        val providers = linkedSetOf<String>()
        val operations = mutableListOf<String>()
        val fixes = mutableMapOf<String, GpsCoordinates>()
        override fun allowed() = permission
        override fun locationEnabled() = locationOn
        override fun owned() = providers.toSet()
        override fun install(provider: String) {
            operations += "install:$provider"
            check(permission && provider != failInstall)
            check(providers.add(provider))
        }
        override fun inject(provider: String, coordinates: GpsCoordinates) {
            operations += "inject:$provider"
            check(permission && provider in providers && provider != failInject)
            fixes[provider] = coordinates
        }
        override fun remove(provider: String): Boolean {
            operations += "remove:$provider"
            if (!permission || provider == failRemove) return false
            providers.remove(provider)
            fixes.remove(provider)
            return true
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

    @Test fun activeRequiresBothProvidersAndRefreshesWithoutReinstalling() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertEquals(setOf("gps", "network"), backend.providers)
        assertEquals(mapOf("gps" to point, "network" to point), backend.fixes)
        backend.operations.clear()
        assertEquals(GpsStatus.ACTIVE, engine.update(true, GpsConnection.VPN, target))
        assertEquals(listOf("inject:gps", "inject:network"), backend.operations)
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
        assertEquals(listOf("remove:gps", "remove:network", "install:gps", "install:network",
            "inject:gps", "inject:network"), backend.operations)
        assertEquals(changed.coordinates, backend.fixes["gps"])
    }

    @Test fun failureNeverShowsActiveAndRollsBackPartialInstallOrFix() {
        val backend = Backend()
        val engine = GpsMockEngine(backend)
        backend.failInstall = "network"
        assertEquals(GpsStatus.ERROR, engine.update(true, GpsConnection.VPN, target))
        assertTrue(backend.providers.isEmpty())
        backend.failInstall = null
        backend.failInject = "network"
        assertEquals(GpsStatus.ERROR, engine.update(true, GpsConnection.VPN, target))
        assertTrue(backend.providers.isEmpty())
        assertTrue(backend.fixes.isEmpty())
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
