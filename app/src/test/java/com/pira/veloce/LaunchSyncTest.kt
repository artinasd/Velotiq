package com.pira.veloce

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchSyncTest {
    private fun node(id: String, name: String = id): Node =
        Node(id, name, "vless", "example.com", 443, """{"type":"vless"}""")

    @Test
    fun policyDefaultsAndJsonRoundTripForAutoUpdateAndSortByPing() {
        val defaultPolicy = Policy()
        assertTrue(defaultPolicy.autoUpdateAndPing)
        assertTrue(defaultPolicy.sortByPing)

        val roundTripDefault = Policy.read(defaultPolicy.json())
        assertTrue(roundTripDefault.autoUpdateAndPing)
        assertTrue(roundTripDefault.sortByPing)

        val legacyJson = JSONObject(defaultPolicy.json().toString()).apply {
            remove("AutoUpdateAndPing")
            remove("SortByPing")
        }
        val legacyRead = Policy.read(legacyJson)
        assertTrue(legacyRead.autoUpdateAndPing)
        assertTrue(legacyRead.sortByPing)

        val disabled = defaultPolicy.copy(autoUpdateAndPing = false, sortByPing = false)
        val roundTripDisabled = Policy.read(disabled.json())
        assertFalse(roundTripDisabled.autoUpdateAndPing)
        assertFalse(roundTripDisabled.sortByPing)
    }

    @Test
    fun togglingAutoUpdateAndSortDoesNotAffectTunnelOrPingCache() {
        val base = Policy()
        val toggled = base.copy(autoUpdateAndPing = false, sortByPing = false)
        assertTrue(base.tunnelConfigEquals(toggled))
        assertTrue(base.delayConfigEquals(toggled))
        assertFalse(policyAffectsPing(base, toggled))
    }

    @Test
    fun shouldRunLaunchSyncRequiresEnabledNonEmptySourcesAndDisconnectedTunnel() {
        val source = Source("s1", "Sub", "https://example.com/sub", 1L, listOf(node("n1")))
        val enabled = Policy(autoUpdateAndPing = true)
        val disabled = Policy(autoUpdateAndPing = false)

        assertTrue(shouldRunLaunchSync(enabled, listOf(source), Phase.OFF))
        assertFalse(shouldRunLaunchSync(disabled, listOf(source), Phase.OFF))
        assertFalse(shouldRunLaunchSync(enabled, emptyList(), Phase.OFF))
        assertFalse(shouldRunLaunchSync(enabled, listOf(source), Phase.ON))
        assertFalse(shouldRunLaunchSync(enabled, listOf(source), Phase.STARTING))
        assertFalse(shouldRunLaunchSync(enabled, listOf(source), Phase.STOPPING))
    }

    @Test
    fun canManualStopTestingBlocksStopDuringLaunchSyncUnlessForced() {
        assertTrue(canManualStopTesting(launchSyncActive = false, hasLockedTest = false, force = false))
        assertFalse(canManualStopTesting(launchSyncActive = true, hasLockedTest = false, force = false))
        assertFalse(canManualStopTesting(launchSyncActive = false, hasLockedTest = true, force = false))
        assertFalse(canManualStopTesting(launchSyncActive = true, hasLockedTest = true, force = false))
        assertTrue(canManualStopTesting(launchSyncActive = true, hasLockedTest = true, force = true))
    }

    @Test
    fun sortNodesByPingOrdersMeasuredFastestThenUntestedThenUnavailable() {
        val nodes = listOf(
            node("unavail"),
            node("untested1"),
            node("slow"),
            node("pending"),
            node("fast"),
            node("stopped"),
            node("neg"),
            node("untested2"),
            node("mid"),
        )
        val ping = mapOf(
            pingKey("s1", "unavail") to Delay(problem = "Failed"),
            pingKey("s1", "slow") to Delay(median = 650, success = 1),
            pingKey("s1", "pending") to Delay(busy = true, batch = true),
            pingKey("s1", "fast") to Delay(median = 95, success = 1),
            pingKey("s1", "stopped") to Delay(problem = "Stopped"),
            pingKey("s1", "neg") to Delay(median = -1),
            pingKey("s1", "mid") to Delay(median = 220, success = 1),
        )

        val sortedIds = sortNodesByPing("s1", nodes, ping).map { it.id }
        assertEquals(
            listOf(
                "fast",
                "mid",
                "slow",
                "untested1",
                "pending",
                "stopped",
                "untested2",
                "unavail",
                "neg",
            ),
            sortedIds,
        )
    }

    @Test
    fun formatLaunchUpdateSubtitleHandlesSingularAndMultipleSources() {
        assertEquals(
            "Updating profile…",
            formatLaunchUpdateSubtitle(LaunchSyncState(LaunchSyncPhase.UPDATING, completedSources = 0, totalSources = 1)),
        )
        assertEquals(
            "Updating profiles · 1/3",
            formatLaunchUpdateSubtitle(LaunchSyncState(LaunchSyncPhase.UPDATING, completedSources = 0, totalSources = 3)),
        )
        assertEquals(
            "Updating profiles · 3/3",
            formatLaunchUpdateSubtitle(LaunchSyncState(LaunchSyncPhase.UPDATING, completedSources = 2, totalSources = 3)),
        )
    }
}
