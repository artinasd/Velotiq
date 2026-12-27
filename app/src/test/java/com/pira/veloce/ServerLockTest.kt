package com.pira.veloce

import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ServerLockTest {
    private fun node(
        id: String,
        name: String,
        kind: String = "vless",
        outbound: String = """{"_out":{"tag":"$name","type":"$kind","tls":{"enabled":true}}}""",
    ) = Node(id, name, kind, "example.com", 443, outbound)

    private fun plainNode(id: String, name: String) =
        Node(id, name, "http", "example.com", 80, """{"_out":{"tag":"$name","type":"http"}}""")

    private fun nativeNode(id: String, name: String) =
        Node(id, name, "native", "example.com", 443, """{"_config":{"outbounds":[{"type":"direct","tag":"direct"}]}}""")

    private fun openVpnNeedsCreds(id: String, name: String) =
        Node(
            id,
            name,
            "openvpn-client",
            "example.com",
            1194,
            """{"_endpoint":{"type":"openvpn-client","tag":"$name","server":"example.com","server_port":1194,"username":"","password":""}}""",
        )

    @Test
    fun policyDefaultsToServerLockOnAndPersistsAcrossLegacyAndSavedJson() {
        val defaultPolicy = Policy()
        assertTrue(defaultPolicy.serverLock)

        val legacyJson = defaultPolicy.json().apply { remove("ServerLock") }
        assertTrue(Policy.read(legacyJson).serverLock)

        val unlocked = defaultPolicy.copy(serverLock = false)
        assertFalse(Policy.read(unlocked.json()).serverLock)
        assertTrue(defaultPolicy.tunnelConfigEquals(unlocked))
        assertFalse(policyAffectsPing(defaultPolicy, unlocked))

        assertTrue(policyAffectsPing(defaultPolicy, defaultPolicy.copy(probeUrl = "https://example.org/204")))
        assertTrue(policyAffectsPing(defaultPolicy, defaultPolicy.copy(testType = "tcp")))
        assertTrue(policyAffectsPing(defaultPolicy, defaultPolicy.copy(mtu = 1400)))
    }

    @Test
    fun profileSelectionDistinguishesIdenticalNodeIdsAcrossSubscriptions() {
        val shared = node("dup", "Shared EU")
        val subA = Source("subA", "Sub A", "https://a.example/sub", 1L, listOf(shared))
        val subB = Source("subB", "Sub B", "https://b.example/sub", 1L, listOf(shared))
        val profile = Profile(listOf(subA, subB), selected = "dup", selectedSourceId = "subB")

        assertEquals("subB", profile.currentEntry?.first?.id)
        assertEquals("subB", profile.initialServerSourceId)
        assertEquals(ServerRef("subB", "dup"), profile.currentRef)
        assertFalse(profile.isSelectedRow("subA", "dup"))
        assertTrue(profile.isSelectedRow("subB", "dup"))

        val roundTripped = Profile.read(JSONObject(profile.json().toString()))
        assertEquals("subB", roundTripped.selectedSourceId)
        assertEquals(ServerRef("subB", "dup"), roundTripped.currentRef)

        val legacyJson = profile.json().apply { remove("selectedSourceId") }
        val migrated = Profile.read(legacyJson)
        assertEquals("subA", migrated.selectedSourceId)
        assertEquals(ServerRef("subA", "dup"), migrated.currentRef)

        val missingSubB = Profile(listOf(subA), selected = "dup", selectedSourceId = "subB")
        assertNull(missingSubB.currentEntry)
        assertNull(missingSubB.current)
        assertEquals("", missingSubB.normalizedSelection().selected)
        assertEquals("", missingSubB.normalizedSelection().selectedSourceId)
    }

    @Test
    fun deletingNodeRespectsServerLockAndSubscriptionIdentity() {
        val shared = node("dup", "Shared EU")
        val other = node("other", "Germany")
        val subA = Source("subA", "Sub A", "https://a.example/sub", 1L, listOf(shared, other))
        val subB = Source("subB", "Sub B", "https://b.example/sub", 1L, listOf(shared))

        // Lock ON: deleting the selected copy in subB clears selection even though subA has the same id.
        val lockedProfile = Profile(listOf(subA, subB), selected = "dup", policy = Policy(serverLock = true), selectedSourceId = "subB")
        val afterDeleteSelectedLocked = lockedProfile.withoutNode(subB, shared)
        assertEquals("", afterDeleteSelectedLocked.selected)
        assertEquals("", afterDeleteSelectedLocked.selectedSourceId)
        assertNull(afterDeleteSelectedLocked.current)

        // Lock ON: deleting the unselected copy in subA preserves subB's selection.
        val afterDeleteOtherCopy = lockedProfile.withoutNode(subA, shared)
        assertEquals("dup", afterDeleteOtherCopy.selected)
        assertEquals("subB", afterDeleteOtherCopy.selectedSourceId)
        assertEquals(ServerRef("subB", "dup"), afterDeleteOtherCopy.currentRef)

        // Lock OFF: deleting the selected copy selects the first remaining node in another source.
        val unlockedProfile = lockedProfile.copy(policy = Policy(serverLock = false))
        val afterDeleteUnlocked = unlockedProfile.withoutNode(subB, shared)
        assertEquals("dup", afterDeleteUnlocked.selected)
        assertEquals("subA", afterDeleteUnlocked.selectedSourceId)
    }

    @Test
    fun recoveryTargetRetriesExactProfileAndExplainsMissingLockedProfile() {
        val shared = node("dup", "Shared EU")
        val subA = Source("subA", "Sub A", "https://a.example/sub", 1L, listOf(shared))
        val subB = Source("subB", "Sub B", "https://b.example/sub", 1L, listOf(shared))
        val profile = Profile(listOf(subA, subB), selected = "dup", policy = Policy(serverLock = true), selectedSourceId = "subB")

        val revokeRes = resolveRecoveryTarget(
            profile = profile,
            persisted = PersistedSessionState(),
            trigger = RecoveryTrigger.PHANTOM_REVOKE,
            explicitRef = ServerRef("subB", "dup"),
            explicitName = "Shared EU",
        )
        assertEquals(ServerRef("subB", "dup"), revokeRes.targetRef)
        assertEquals("subB", revokeRes.targetEntry?.first?.id)
        assertNull(revokeRes.missingExplanation)

        val stickyRes = resolveRecoveryTarget(
            profile = profile,
            persisted = PersistedSessionState(serverId = "dup", serverSourceId = "subB", serverName = "Shared EU"),
            trigger = RecoveryTrigger.STICKY_RESTART,
        )
        assertEquals("subB", stickyRes.targetEntry?.first?.id)
        assertNull(stickyRes.missingExplanation)

        val alwaysOnRes = resolveRecoveryTarget(
            profile = profile,
            persisted = PersistedSessionState(),
            trigger = RecoveryTrigger.ALWAYS_ON,
        )
        assertEquals("subB", alwaysOnRes.targetEntry?.first?.id)
        assertNull(alwaysOnRes.missingExplanation)

        // Missing exact subscription must NOT substitute subA's identical node id.
        val withoutSubB = Profile(listOf(subA), selected = "dup", policy = Policy(serverLock = true), selectedSourceId = "subB")
        val missingRes = resolveRecoveryTarget(
            profile = withoutSubB,
            persisted = PersistedSessionState(serverId = "dup", serverSourceId = "subB", serverName = "Shared EU"),
            trigger = RecoveryTrigger.STICKY_RESTART,
        )
        assertNull(missingRes.targetEntry)
        assertTrue(missingRes.missingExplanation.orEmpty().contains("Shared EU"))
        assertTrue(missingRes.missingExplanation.orEmpty().contains("disconnected", ignoreCase = true))
    }

    @Test
    fun nativeSelectorDefaultsAlwaysHonorChosenServer() {
        val lockedSettings = JSONObject(Core.settingsJson(Policy(serverLock = true)))
        val unlockedSettings = JSONObject(Core.settingsJson(Policy(serverLock = false)))
        assertEquals("first", lockedSettings.getString("default-proxy"))
        assertEquals("first", unlockedSettings.getString("default-proxy"))

        val first = node("n1", "First")
        val chosen = node("n2", "Chosen")
        val configJson = Core.configContent(chosen, listOf(first, chosen))
        assertFalse(configJson.contains("\"urltest\""))
        assertFalse(configJson.contains("\"lowest\""))

        val root = JSONObject(configJson)
        val outbounds = root.getJSONArray("outbounds")
        assertEquals("n2", outbounds.getJSONObject(0).getString("tag"))
        val selector = (0 until outbounds.length())
            .map { outbounds.getJSONObject(it) }
            .first { it.getString("type") == "selector" }
        assertEquals("select", selector.getString("tag"))
        assertEquals("n2", selector.getString("default"))
        assertEquals("n2", selector.getJSONArray("outbounds").getString(0))
    }

    @Test
    fun isConfirmedServerFailureExcludesConsentCompetingVpnManualStopsAndLocalErrors() {
        assertFalse(isConfirmedServerFailure(StopReason.ON_REVOKE, "Android revoked VPN access", RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.USER_HOME, null, RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.USER_HOME_CANCEL, null, RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.SERVER_DELETED, null, RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "server err", RecoveryTrigger.CONNECT, otherVpnActive = true))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "server err", RecoveryTrigger.CONNECT, consentMissing = true))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "server err", RecoveryTrigger.ALWAYS_ON, proxyModeAlwaysOn = true))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "server err", RecoveryTrigger.CONNECT, cancelled = true))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "Proxy port 10808 is already in use", RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "LAN sharing port 2080 could not be opened", RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "No selected apps are installed.", RecoveryTrigger.CONNECT))
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, "Core did not establish its local tunnel in time", RecoveryTrigger.CONNECT))

        assertTrue(isConfirmedServerFailure(StopReason.CORE_STOPPED, "EOF", RecoveryTrigger.CORE_STOPPED))
        assertTrue(isConfirmedServerFailure(StopReason.START_FAILED, "Connection refused", RecoveryTrigger.CONNECT))
    }

    @Test
    fun failoverRanksByLatencySkipsIneligibleAndHandlesDuplicateIdsByFailureKind() {
        val failed = node("n1", "Failed")
        val dupCopy = node("n1", "Failed Copy")
        val slow = node("n2", "Slow")
        val fast = node("n3", "Fast")
        val unavail = node("n4", "Down")
        val untested = node("n5", "Untested")
        val plain = plainNode("n6", "Plain HTTP")
        val native = nativeNode("n7", "Native")
        val ovpn = openVpnNeedsCreds("n8", "OpenVPN")

        val subA = Source("subA", "A", "https://a.example/sub", 1L, listOf(failed, slow, unavail, plain, native, ovpn))
        val subB = Source("subB", "B", "https://b.example/sub", 1L, listOf(dupCopy, fast, untested))
        val profile = Profile(listOf(subA, subB), selected = "n1", policy = Policy(serverLock = false), selectedSourceId = "subA")

        val availability = mapOf(
            pingKey("subA", "n2") to ServerAvailability(medianMs = 320),
            pingKey("subB", "n3") to ServerAvailability(medianMs = 110),
            pingKey("subA", "n4") to ServerAvailability(provenUnavailable = true),
        )

        // SERVER_FAILED prefers fastest reachable eligible server and skips identical failed node id in subB.
        val picked = pickFallbackCandidate(
            profile = profile,
            failedRef = ServerRef("subA", "n1"),
            excludedKeys = emptySet(),
            excludedNodeIds = emptySet(),
            availability = availability,
            failureKind = FailoverFailureKind.SERVER_FAILED,
        )
        assertEquals(ServerRef("subB", "n3"), picked?.let { ServerRef(it.source.id, it.node.id) })
        assertEquals(110, picked?.latencyMs)

        // Excluding measured reachable nodes falls back to untested eligible node (never plain/native/ovpn/n4).
        val fallbackUntested = pickFallbackCandidate(
            profile = profile,
            failedRef = ServerRef("subA", "n1"),
            excludedKeys = setOf(pingKey("subA", "n2"), pingKey("subB", "n3")),
            excludedNodeIds = setOf("n2", "n3"),
            availability = availability,
            failureKind = FailoverFailureKind.SERVER_FAILED,
        )
        assertEquals(ServerRef("subB", "n5"), fallbackUntested?.let { ServerRef(it.source.id, it.node.id) })

        // PROFILE_DELETED_OR_MISSING keeps subB's identical live node id eligible.
        val copyEligible = pickFallbackCandidate(
            profile = profile,
            failedRef = ServerRef("subA", "n1"),
            excludedKeys = setOf(pingKey("subA", "n2"), pingKey("subB", "n3"), pingKey("subB", "n5")),
            excludedNodeIds = emptySet(),
            availability = availability,
            failureKind = FailoverFailureKind.PROFILE_DELETED_OR_MISSING,
        )
        assertEquals(ServerRef("subB", "n1"), copyEligible?.let { ServerRef(it.source.id, it.node.id) })

        // Returns null when every eligible alternative is excluded or proven unavailable.
        val noneLeft = pickFallbackCandidate(
            profile = profile,
            failedRef = ServerRef("subA", "n1"),
            excludedKeys = setOf(pingKey("subA", "n2"), pingKey("subB", "n3"), pingKey("subB", "n5")),
            excludedNodeIds = setOf("n1", "n2", "n3", "n5"),
            availability = availability,
            failureKind = FailoverFailureKind.SERVER_FAILED,
        )
        assertNull(noneLeft)
    }

    @Test
    fun healthySessionNeverTriggersFailoverEvenWithLockOff() {
        val healthy = Delay(median = 450, success = 1)
        val dead = Delay(problem = "Timeout")

        assertFalse(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = true, canTest = true, healthy, dead))
        assertFalse(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = true, canTest = true, dead, healthy))
        assertFalse(shouldTriggerPostConnectFailover(serverLock = true, hasNetwork = true, canTest = true, dead, dead))
        assertFalse(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = false, canTest = true, dead, dead))
        assertFalse(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = true, canTest = false, dead, dead))
        assertFalse(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = true, canTest = true, dead, Delay(problem = "Stopped")))

        assertTrue(shouldTriggerPostConnectFailover(serverLock = false, hasNetwork = true, canTest = true, dead, dead))
    }

    @Test
    fun autoSwitchGuardCancelsImmediatelyWhenLockEnabledOrManualCancelRuns() {
        val guard = AutoSwitchGuard(maxFailoversPerEpisode = 2)
        assertTrue(guard.isLocked())
        assertNull(guard.beginAutoSwitch(ServerRef("subA", "n1"), FailoverFailureKind.SERVER_FAILED))

        guard.setServerLock(false)
        val token = guard.beginAutoSwitch(ServerRef("subA", "n1"), FailoverFailureKind.SERVER_FAILED)
        assertNotNull(token)
        assertTrue(guard.isInFlight())
        assertTrue(guard.isStillValid(token!!))
        assertTrue(pingKey("subA", "n1") in guard.excludedKeys())
        assertTrue("n1" in guard.excludedNodeIds())

        // Turning lock back ON cancels in-flight token immediately.
        assertTrue(guard.setServerLock(true))
        assertFalse(guard.isInFlight())
        assertFalse(guard.isStillValid(token))

        // Episode cap respected when unlocked again.
        guard.setServerLock(false)
        val t2 = guard.beginAutoSwitch(ServerRef("subA", "n2"), FailoverFailureKind.SERVER_FAILED)
        assertNotNull(t2)
        assertNull(guard.beginAutoSwitch(ServerRef("subA", "n3"), FailoverFailureKind.SERVER_FAILED))

        // Manual cancel resets episode and invalidates prior token.
        guard.cancelAll()
        assertFalse(guard.isStillValid(t2!!))
        assertTrue(guard.excludedKeys().isEmpty())
        assertNotNull(guard.beginAutoSwitch(ServerRef("subA", "n4"), FailoverFailureKind.SERVER_FAILED))
    }

    @Test
    fun pingCacheStorePersistsAndIgnoresBusyOrStoppedEntries() {
        val dir = Files.createTempDirectory("arq-ping-cache-test").toFile()
        try {
            val store = PingCacheStore(dir.resolve("ping-cache.json"))
            val merged = availabilityFromDelays(
                ping = mapOf(
                    pingKey("subA", "n1") to Delay(median = 120, success = 1),
                    pingKey("subA", "n2") to Delay(problem = "Timeout"),
                    pingKey("subA", "n3") to Delay(busy = true),
                    pingKey("subA", "n4") to Delay(problem = "Stopped"),
                ),
                cached = mapOf(
                    pingKey("subA", "n3") to ServerAvailability(medianMs = 240, updatedAtMs = 10L),
                    pingKey("subA", "n4") to ServerAvailability(medianMs = 180, updatedAtMs = 11L),
                ),
                nowMs = 50L,
            )
            store.write(merged)
            val readBack = store.read()
            assertEquals(120, readBack[pingKey("subA", "n1")]?.medianMs)
            assertEquals(true, readBack[pingKey("subA", "n2")]?.provenUnavailable)
            assertEquals(240, readBack[pingKey("subA", "n3")]?.medianMs)
            assertEquals(180, readBack[pingKey("subA", "n4")]?.medianMs)
        } finally {
            dir.deleteRecursively()
        }
    }
}
