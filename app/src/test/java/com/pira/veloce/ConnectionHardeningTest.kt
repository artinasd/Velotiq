package com.pira.veloce

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ConnectionHardeningTest {
    @Test fun directAndRemoteResolverSettingsAreIndependent() {
        val p = Policy(dns = "https://dns.google/dns-query", bootstrap = "local")
        val off = JSONObject(Core.settingsJson(p))
        assertEquals("https://dns.google/dns-query", off.getString("remote-dns-address"))
        assertEquals("local", off.getString("direct-dns-address"))
        val direct = JSONObject(Core.settingsJson(p.copy(dnsDirect = true)))
        assertEquals(p.dns, direct.getString("direct-dns-address"))
        assertEquals(p.dns, direct.getString("remote-dns-address"))
        assertTrue(direct.getBoolean("independent-dns-cache"))
        assertEquals("udp://[2606:4700:4700::1111]", DnsSettings.address("2606:4700:4700::1111"))
        assertEquals("udp://1.1.1.1", DnsSettings.address(" 1.1.1.1 "))
        assertTrue(runCatching { DnsSettings.address("ftp://example.org") }.isFailure)
    }

    @Test fun fakeDnsOnlyForLiveVpn() {
        val p = Policy(fakeDns = true, noCache = true)
        val vpn = JSONObject(Core.settingsJson(p))
        assertTrue(vpn.getBoolean("enable-fake-dns"))
        assertTrue(vpn.getBoolean("independent-dns-cache"))
        assertFalse(JSONObject(Core.settingsJson(p, tun = false)).getBoolean("enable-fake-dns"))
        assertFalse(JSONObject(Core.settingsJson(p.copy(serviceMode = "proxy"))).getBoolean("enable-fake-dns"))
        assertFalse(JSONObject(Core.settingsJson(Policy())).getBoolean("enable-fake-dns"))
        assertEquals("fatal", JSONObject(Core.settingsJson(Policy(logLevel = "off"))).getString("log-level"))
    }

    @Test fun inspectActualConfigStructureFlagsMissingRules() {
        val effective = JSONObject("""
          {
            "dns": {
              "servers":[{"tag":"dns-direct","type":"udp","server":"1.1.1.1"},
              {"tag":"dns-remote-group","type":"group"},
              {"tag":"dns-direct-group","type":"group"},
              {"tag":"dns-fake","type":"fakeip","inet4_range":"198.18.0.0/15","inet6_range":"fc00::/18"}],
              "rules":[{"server":"dns-fake","action":"route"}]
            },
            "route":{"default_domain_resolver":{"server":"dns-direct-group"},"rules":[{"action":"hijack-dns"}]},
            "experimental":{"cache_file":{"store_fakeip":true}}
          }
        """.trimIndent())
        assertTrue(DnsSettings.inspect(effective, Policy(fakeDns = true)).isEmpty())
        assertTrue(DnsSettings.inspect(effective, Policy(fakeDns = false)).any { it.contains("despite") })
        effective.getJSONObject("dns").getJSONArray("rules").remove(0)
        assertTrue(DnsSettings.inspect(effective, Policy(fakeDns = true)).any { it.contains("routing rule") })
    }

    @Test fun alpnPreservesOrderAndHeadersRoundTrip() {
        val alpn = ManualFields.alpnJson(" h3, h2,http/1.1,h2 ")!!
        assertEquals("h3,h2,http/1.1", ManualFields.alpn(alpn))
        assertNull(ManualFields.alpnJson(""))
        val headers = JSONObject().put("Host", "example.org")
            .put("Accept", JSONArray(listOf("text/html", "application/json")))
        val roundtrip = ManualFields.headerJson(ManualFields.readHeaders(headers))!!
        assertEquals("example.org", roundtrip.getString("Host"))
        assertEquals("application/json", roundtrip.getJSONArray("Accept").getString(1))
        assertTrue(runCatching {
            ManualFields.headerJson(listOf(ManualFields.Header("Host", "a"), ManualFields.Header("host", "b")))
        }.isFailure)
        assertTrue(runCatching {
            ManualFields.headerJson(listOf(ManualFields.Header("Host", "a\r\nInjected: yes")))
        }.isFailure)
    }

    @Test fun loggingIsFilteredAndBounded() {
        TunnelLogs.begin("warn")
        TunnelLogs.event("info", "not shown")
        TunnelLogs.event("error", "shown")
        assertEquals(listOf("shown"), TunnelLogs.snapshot().map { it.text })
        repeat(500) { TunnelLogs.event("warn", "sample $it") }
        val entries = TunnelLogs.snapshot()
        assertEquals(400, entries.size)
        assertEquals("sample 499", entries.last().text)
        TunnelLogs.begin("off")
        TunnelLogs.event("fatal", "not shown")
        assertTrue(TunnelLogs.snapshot().isEmpty())
        TunnelLogs.begin("warn")
    }

    @Test fun coreStopRetryAllowsOneRetryPerStableEpisodeRegardlessOfLock() {
        assertTrue(shouldRetryCoreStop(running = true, coreStopRetried = false, failingOver = false, uptimeMs = 5_000L))
        assertFalse(shouldRetryCoreStop(running = true, coreStopRetried = true, failingOver = false, uptimeMs = 5_000L))
        assertTrue(shouldRetryCoreStop(running = true, coreStopRetried = true, failingOver = false, uptimeMs = 30_000L))
        assertFalse(shouldRetryCoreStop(running = false, coreStopRetried = false, failingOver = false, uptimeMs = 60_000L))
        assertFalse(shouldRetryCoreStop(running = true, coreStopRetried = false, failingOver = true, uptimeMs = 60_000L))
    }

    @Test fun retrySelectOutboundRetriesTransientFailuresAndRespectsCancellation() {
        var sleeps = 0
        var calls = 0
        assertTrue(
            retrySelectOutbound(
                maxAttempts = 5,
                delayMs = 150L,
                shouldContinue = { true },
                sleep = { sleeps++ },
                trySelect = { calls++; true },
            )
        )
        assertEquals(1, calls)
        assertEquals(0, sleeps)

        sleeps = 0
        calls = 0
        assertTrue(
            retrySelectOutbound(
                maxAttempts = 5,
                delayMs = 150L,
                shouldContinue = { true },
                sleep = { sleeps++ },
                trySelect = { ++calls == 3 },
            )
        )
        assertEquals(3, calls)
        assertEquals(2, sleeps)

        var keepGoing = true
        sleeps = 0
        calls = 0
        assertFalse(
            retrySelectOutbound(
                maxAttempts = 5,
                delayMs = 150L,
                shouldContinue = { keepGoing },
                sleep = { sleeps++; keepGoing = false },
                trySelect = { calls++; false },
            )
        )
        assertEquals(1, calls)
        assertEquals(1, sleeps)

        sleeps = 0
        calls = 0
        assertFalse(
            retrySelectOutbound(
                maxAttempts = 3,
                delayMs = 150L,
                shouldContinue = { true },
                sleep = { sleeps++ },
                trySelect = { calls++; false },
            )
        )
        assertEquals(3, calls)
        assertEquals(2, sleeps)
    }

    @Test fun shouldStartLanShareSkipsOnlyLanBoundWithoutWifiAddress() {
        assertFalse(shouldStartLanShare(shareLan = false, lanBind = "all", lanAddress = "192.168.1.2"))
        assertTrue(shouldStartLanShare(shareLan = true, lanBind = "lan", lanAddress = "192.168.1.2"))
        assertFalse(shouldStartLanShare(shareLan = true, lanBind = "lan", lanAddress = null))
        assertFalse(shouldStartLanShare(shareLan = true, lanBind = "lan", lanAddress = "  "))
        assertTrue(shouldStartLanShare(shareLan = true, lanBind = "all", lanAddress = null))
    }

    @Test fun handoverProbeTriggersOnlyAfterReachableRealInterfaceSwitch() {
        assertTrue(shouldTriggerHandoverProbe(true, true, true, false, "wlan0", "rmnet0"))
        assertTrue(shouldTriggerHandoverProbe(true, true, true, false, "none", "wlan0"))
        assertFalse(shouldTriggerHandoverProbe(false, true, true, false, "wlan0", "rmnet0"))
        assertFalse(shouldTriggerHandoverProbe(true, false, true, false, "wlan0", "rmnet0"))
        assertFalse(shouldTriggerHandoverProbe(true, true, false, false, "wlan0", "rmnet0"))
        assertFalse(shouldTriggerHandoverProbe(true, true, true, true, "wlan0", "rmnet0"))
        assertFalse(shouldTriggerHandoverProbe(true, true, true, false, null, "wlan0"))
        assertFalse(shouldTriggerHandoverProbe(true, true, true, false, "wlan0", "wlan0"))
        assertFalse(shouldTriggerHandoverProbe(true, true, true, false, "wlan0", "none"))
        assertFalse(shouldTriggerHandoverProbe(true, true, true, false, "wlan0", null))
    }

    @Test fun consentBlockedByOtherVpnHeuristicOnlyMatchesFastCancellationWithActiveVpn() {
        assertTrue(shouldTreatConsentAsBlockedByOtherVpn(resultOk = false, elapsedMs = 120L, otherVpnActive = true))
        assertFalse(shouldTreatConsentAsBlockedByOtherVpn(resultOk = false, elapsedMs = 800L, otherVpnActive = true))
        assertFalse(shouldTreatConsentAsBlockedByOtherVpn(resultOk = false, elapsedMs = 120L, otherVpnActive = false))
        assertFalse(shouldTreatConsentAsBlockedByOtherVpn(resultOk = true, elapsedMs = 120L, otherVpnActive = true))
    }

    @Test fun classifyConnectFailureAndServerFailureGuardAgree() {
        val offline = classifyConnectFailure(null, otherVpnActive = false, consentMissing = false, hasPhysicalNetwork = false, proxyMode = false)
        assertEquals("No internet connection. Connect to Wi-Fi or mobile data and try again.", offline)
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, offline, RecoveryTrigger.CONNECT))

        val otherVpn = classifyConnectFailure("android: missing vpn permission", otherVpnActive = true, consentMissing = true, hasPhysicalNetwork = true, proxyMode = false)
        assertEquals("Another VPN is active. Disconnect it or check Android VPN settings.", otherVpn)
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, otherVpn, RecoveryTrigger.CONNECT))

        val consent = classifyConnectFailure("android: vpn not prepared or revoked", otherVpnActive = false, consentMissing = false, hasPhysicalNetwork = true, proxyMode = false)
        assertEquals("VPN permission is required. Tap Connect again to allow Arq.", consent)
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, consent, RecoveryTrigger.CONNECT))

        val tunnelTimeout = classifyConnectFailure("Core did not establish its local tunnel in time", otherVpnActive = false, consentMissing = false, hasPhysicalNetwork = true, proxyMode = false)
        assertEquals("Core did not establish its local tunnel in time.", tunnelTimeout)

        val tor = classifyConnectFailure("Tor is not available on this CPU architecture.", otherVpnActive = false, consentMissing = false, hasPhysicalNetwork = true, proxyMode = false)
        assertEquals("Tor is not available on this CPU architecture.", tor)
        assertFalse(isConfirmedServerFailure(StopReason.START_FAILED, tor, RecoveryTrigger.CONNECT))

        assertEquals(
            "Proxy port 10808 is already in use.",
            classifyConnectFailure("Proxy port 10808 is already in use.", false, false, true, true),
        )
        assertEquals(
            "LAN sharing port 2080 could not be opened.",
            classifyConnectFailure("LAN sharing port 2080 could not be opened.", false, false, true, false),
        )
        assertEquals(
            "Could not select the locked server.",
            classifyConnectFailure("Could not select the locked server.", false, false, true, false),
        )
        assertEquals(
            "Could not start. Check the server, VPN permission, selected apps and DNS.",
            classifyConnectFailure("boom", false, false, true, false),
        )
    }
}
