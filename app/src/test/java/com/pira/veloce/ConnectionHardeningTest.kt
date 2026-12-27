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
}
