package com.pira.veloce

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ConnectionLogTest {
    @Test
    fun stopReasonRoundTripAndSummaries() {
        for (reason in StopReason.values()) {
            assertEquals(reason, StopReason.fromCode(reason.code))
        }
        assertEquals(StopReason.UNKNOWN, StopReason.fromCode(null))
        assertEquals(StopReason.UNKNOWN, StopReason.fromCode("does_not_exist"))

        assertFalse(StopReason.USER_HOME.isError)
        assertFalse(StopReason.USER_HOME_CANCEL.isError)
        assertFalse(StopReason.USER_NOTIFICATION.isError)
        assertFalse(StopReason.USER_NOTIFICATION_CANCEL.isError)
        assertFalse(StopReason.SERVER_DELETED.isError)
        assertFalse(StopReason.RECONNECT_SERVER_SWITCH.isError)
        assertFalse(StopReason.RECONNECT_SETTINGS.isError)
        assertFalse(StopReason.RECONNECT_PROFILE_EDIT.isError)

        assertTrue(StopReason.ON_REVOKE.isError)
        assertTrue(StopReason.CORE_STOPPED.isError)
        assertTrue(StopReason.START_FAILED.isError)
        assertTrue(StopReason.SERVICE_DESTROYED.isError)
        assertTrue(StopReason.SYSTEM_NULL_INTENT.isError)
        assertTrue(StopReason.LAUNCH_FAILED.isError)
        assertTrue(StopReason.UNEXPECTED_EXIT.isError)

        assertEquals("Disconnected by user (Home button).", StopReason.USER_HOME.uiSummary())
        assertEquals("Connection cancelled by user (Home button).", StopReason.USER_HOME_CANCEL.uiSummary())
        assertEquals("Disconnected by user (notification).", StopReason.USER_NOTIFICATION.uiSummary())
        assertEquals("Disconnected (active server deleted).", StopReason.SERVER_DELETED.uiSummary())
        assertEquals("Reconnecting (server switched).", StopReason.RECONNECT_SERVER_SWITCH.uiSummary())
        assertEquals("Reconnecting (settings changed).", StopReason.RECONNECT_SETTINGS.uiSummary())
        assertEquals("Core stopped: EOF", StopReason.CORE_STOPPED.uiSummary("EOF"))
        assertEquals("Core stopped unexpectedly.", StopReason.CORE_STOPPED.uiSummary("  "))
        assertEquals("Android stopped the VPN service (onDestroy).", StopReason.SERVICE_DESTROYED.uiSummary())
        assertEquals("Android restarted or cleared the VPN service (null intent).", StopReason.SYSTEM_NULL_INTENT.uiSummary())
    }

    @Test
    fun revokeSummaryCoversConsentAndCompetingVpnCombinations() {
        assertEquals(
            "Android revoked VPN access (another VPN active, VPN consent cleared).",
            ConnectionLog.revokeSummary(consentRevoked = true, otherVpnActive = true),
        )
        assertEquals(
            "Android revoked VPN access (VPN consent cleared).",
            ConnectionLog.revokeSummary(consentRevoked = true, otherVpnActive = false),
        )
        assertEquals(
            "Android revoked VPN access (VPN consent cleared).",
            ConnectionLog.revokeSummary(consentRevoked = true, otherVpnActive = null),
        )
        assertEquals(
            "Android revoked VPN access (another VPN active, VPN consent intact).",
            ConnectionLog.revokeSummary(consentRevoked = false, otherVpnActive = true),
        )
        assertEquals(
            "Android revoked VPN access (VPN consent still intact).",
            ConnectionLog.revokeSummary(consentRevoked = false, otherVpnActive = false),
        )
        assertEquals(
            "Android revoked VPN access (VPN consent still intact).",
            ConnectionLog.revokeSummary(consentRevoked = false, otherVpnActive = null),
        )
    }

    @Test
    fun logStoreAppendsReadsNewestFirstAndClears() {
        val dir = Files.createTempDirectory("velotiq-log-test").toFile()
        try {
            val store = LogStore(dir.resolve("log.txt"), dir.resolve("state.json"))
            assertEquals("", store.readAll())
            assertEquals("", store.readNewestFirst())

            store.append("2026-12-26 10:00:00.000 FIRST")
            store.append("2026-12-26 10:01:00.000 SECOND\nWITH_NEWLINE")
            store.append("2026-12-26 10:02:00.000 THIRD")

            val lines = store.readNewestFirst().lines()
            assertEquals(3, lines.size)
            assertTrue(lines[0].endsWith("THIRD"))
            assertTrue(lines[1].endsWith("SECOND WITH_NEWLINE"))
            assertTrue(lines[2].endsWith("FIRST"))

            store.writeState(
                PersistedSessionState(
                    active = true,
                    pid = 42,
                    phase = "ON",
                    unseenError = "Some old error",
                )
            )
            store.clear()
            assertEquals("", store.readAll())
            val stateAfterClear = store.readState()
            assertTrue(stateAfterClear.active)
            assertNull(stateAfterClear.unseenError)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun logStoreRotatesOnNewlineBoundary() {
        val dir = Files.createTempDirectory("velotiq-rotate-test").toFile()
        try {
            val store = LogStore(
                dir.resolve("log.txt"),
                dir.resolve("state.json"),
                maxBytes = 200,
                keepBytes = 100,
            )
            for (i in 1..20) {
                store.append("EVENT_${i.toString().padStart(2, '0')} payload_data_here")
            }
            val text = store.readAll()
            assertTrue(text.length <= 200)
            assertTrue(text.contains("EVENT_20"))
            assertFalse(text.contains("EVENT_01"))
            for (line in text.lineSequence().filter { it.isNotBlank() }) {
                assertTrue("Rotated line should start cleanly: $line", line.startsWith("EVENT_"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun persistedSessionStateRoundTripAndFormatting() {
        val dir = Files.createTempDirectory("velotiq-state-test").toFile()
        try {
            val store = LogStore(dir.resolve("log.txt"), dir.resolve("state.json"))
            val original = PersistedSessionState(
                active = false,
                pid = 1234,
                phase = "OFF",
                startedWallMs = 1_700_000_000_000L,
                connectedWallMs = 1_700_000_002_000L,
                serverName = "آرتین + EU",
                serverKind = "vless",
                serviceMode = "vpn",
                lastReason = StopReason.ON_REVOKE.code,
                unseenError = "Android revoked VPN access (VPN consent cleared).",
            )
            store.writeState(original)
            assertEquals(original, store.readState())

            val clean = original.copy(unseenError = null)
            store.writeState(clean)
            assertNull(store.readState().unseenError)

            assertEquals("00:00:00", LogStore.formatUptime(-500L))
            assertEquals("01:02:03", LogStore.formatUptime(3_723_000L))
            assertEquals("Low memory kill", LogStore.exitReasonLabel(3))
            assertEquals("Freezer", LogStore.exitReasonLabel(14))
            assertEquals("Unknown (99)", LogStore.exitReasonLabel(99))

            assertEquals(
                "Previous session ended unexpectedly: Low memory kill (148 MB RSS, lmkd kill).",
                LogStore.buildInterruptedSummary("Low memory kill", 148L, "lmkd kill"),
            )
            assertEquals(
                "Previous session ended unexpectedly: Freezer.",
                LogStore.buildInterruptedSummary("Freezer", null, "freezer"),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun revokeRecoveryGuardEnforcesScreenAwareBackoffWindowAndReset() {
        val guard = RevokeRecoveryGuard()
        assertEquals(8, guard.maxAttemptsFor(screenOn = true))
        assertEquals(6, guard.maxAttemptsFor(screenOn = false))
        assertEquals(90_000L, guard.windowDurationMs)

        val expectedScreenOn = listOf(1_200L, 2_000L, 3_000L, 4_000L, 5_000L, 5_000L, 5_000L, 5_000L)
        expectedScreenOn.forEachIndexed { index, expectedDelay ->
            val t = (index + 1) * 2_000L
            assertEquals(expectedDelay, guard.nextSettleMs(t, screenOn = true))
            assertTrue(guard.canAttempt(t, screenOn = true))
            if (index < 6) {
                assertTrue(guard.canAttempt(t, screenOn = false))
            } else {
                // Screen-off stops at 6 attempts while screen-on continues up to 8.
                assertFalse(guard.canAttempt(t, screenOn = false))
                assertNull(guard.nextSettleMs(t, screenOn = false))
            }
            assertEquals(index + 1, guard.recordAttempt(t))
        }

        // 9th attempt inside the 90s rolling window is blocked even with screen on.
        assertNull(guard.nextSettleMs(20_000L, screenOn = true))
        assertFalse(guard.canAttempt(20_000L, screenOn = true))

        // After the oldest attempt (2_000ms) ages past 90s, 1 screen-on slot opens at the 5s ceiling.
        assertEquals(5_000L, guard.nextSettleMs(93_000L, screenOn = true))
        assertTrue(guard.canAttempt(93_000L, screenOn = true))
        assertFalse(guard.canAttempt(93_000L, screenOn = false))
        assertEquals(8, guard.recordAttempt(93_000L))
        assertNull(guard.nextSettleMs(93_500L, screenOn = true))

        // Explicit reset (e.g. after 30s clean uptime or manual connect) restores 1.2s fast settle.
        guard.reset()
        assertEquals(1_200L, guard.nextSettleMs(94_000L, screenOn = true))
        assertTrue(guard.canAttempt(94_000L, screenOn = false))
        assertEquals(1, guard.recordAttempt(94_000L))
    }

    @Test
    fun desiredConnectedAndAutoRecoverPolicyRoundTrip() {
        val legacyStateJson = org.json.JSONObject()
            .put("active", false)
            .put("pid", 9)
            .put("phase", "OFF")
        assertFalse(PersistedSessionState.fromJson(legacyStateJson).desiredConnected)
        val savedState = PersistedSessionState(
            desiredConnected = true,
            serverId = "node-123",
            serverSourceId = "sub-a",
        )
        val roundTripped = PersistedSessionState.fromJson(savedState.toJson())
        assertTrue(roundTripped.desiredConnected)
        assertEquals("node-123", roundTripped.serverId)
        assertEquals("sub-a", roundTripped.serverSourceId)
        assertEquals("", PersistedSessionState.fromJson(legacyStateJson).serverId)
        assertEquals("", PersistedSessionState.fromJson(legacyStateJson).serverSourceId)

        val defaultPolicy = Policy()
        assertTrue(defaultPolicy.autoRecoverRevoke)
        val disabled = defaultPolicy.copy(autoRecoverRevoke = false)
        assertTrue(defaultPolicy.tunnelConfigEquals(disabled))
        assertFalse(Policy.read(disabled.json()).autoRecoverRevoke)

        val legacyPolicyJson = defaultPolicy.json().apply { remove("AutoRecoverRevoke") }
        assertTrue(Policy.read(legacyPolicyJson).autoRecoverRevoke)
    }
}
