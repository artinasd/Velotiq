/**
 * Unit tests for share links, release ordering and settings round-trips.
 */
package com.pira.veloce

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class LinksTest {
    @Test
    fun roundTrips() {
        for (url in
            listOf(
                "https://example.org/a?x=a%2Bb&c=d",
                "http://192.168.1.9:8080/sub",
                "http://[2001:db8::3]:8090/a",
            )) {
            val link = Subscriptions.create(url, "Iran + EU")
            assertTrue(link.startsWith("arq://import?"))
            val got = Subscriptions.read(link)!!
            assertEquals(Subscriptions.checked(url).toString(), got.url)
            assertEquals("Iran + EU", got.name)
        }
        assertEquals(
            "http://127.0.0.1:8080/a",
            Subscriptions.read("veloce://http://127.0.0.1:8080/a")?.url,
        )
    }

    @Test
    fun quickImportAcceptsValidSubscriptionLinksOnly() {
        assertEquals(
            Incoming("https://example.org/sub?a=1"),
            Subscriptions.quickImport("  https://example.org/sub?a=1  "),
        )
        assertEquals(
            Incoming("http://192.168.1.9:8080/sub"),
            Subscriptions.quickImport("http://192.168.1.9:8080/sub"),
        )
        assertEquals(
            Incoming("https://example.org/sub"),
            Subscriptions.quickImport("veloce://https://example.org/sub#label"),
        )
        assertEquals(
            Incoming("https://example.org/sub", "Iran + EU"),
            Subscriptions.quickImport(Subscriptions.create("https://example.org/sub", "Iran + EU")),
        )
        for (bad in
            listOf(
                "",
                "   ",
                "https://example.org/sub\nhttps://example.org/other",
                "vless://uuid@example.org:443#test",
                "file:///etc/hosts",
                "https://u:p@example.org/sub",
            )) {
            assertNull(Subscriptions.quickImport(bad))
        }
    }

    @Test
    fun subscriptionFragmentIsStripped() {
        // Providers append labels after '#'; the fragment is never
        // sent to the server, so the link imports without it.
        assertEquals(
            "https://example.org/sub.txt",
            Subscriptions.checked("https://example.org/sub.txt#(Provider.t.me)").toString(),
        )
        assertEquals(
            "https://example.org/sub.txt",
            Subscriptions.checked("https://example.org/sub.txt#").toString(),
        )
        assertEquals(
            "https://example.org/sub.txt?x=1",
            Subscriptions.checked("https://example.org/sub.txt?x=1#name").toString(),
        )
        assertEquals(
            "https://example.org/sub.txt",
            Subscriptions.read("veloce://https://example.org/sub.txt#(Provider)")?.url,
        )
        assertEquals(
            "https://example.org/sub.txt",
            Subscriptions.read(Subscriptions.create("https://example.org/sub.txt#name", "N"))
                ?.url,
        )
    }

    @Test
    fun rejectOtherSchemes() {
        for (x in
            listOf(
                "veloce://import?url=file:///etc/hosts",
                "veloce://add?url=javascript:x",
                "veloce://import?url=http://a&url=https://b",
                "veloce://https://u:p@a.test/x",
                "other://add?url=http://a",
            )) {
            assertNull(Subscriptions.read(x))
        }
    }

    @Test
    fun subscriptionTitlePrefersHeaderAndRemovesBodyDirective() {
        val metadata = "#profile-update-interval: 12\r\n"
        val payload = "dmxlc3M6Ly9leGFtcGxl"
        val body = "\uFEFF" + metadata + "#Profile-Title: Feed title\r\n" + payload
        val encoded = Base64.getEncoder().encodeToString("آرتین 🛡".toByteArray())
        val feed = Subscriptions.feed(body, "base64:$encoded")

        assertEquals("آرتین 🛡", feed.title)
        assertEquals(metadata + payload, feed.body)
        assertEquals("Feed title", Subscriptions.feed(body, "base64:!!!").title)
        assertEquals(payload, Subscriptions.feed("//profile-title: Weekly\n$payload", null).body)
        assertEquals("Weekly", Subscriptions.feed("//profile-title: Weekly\n$payload", null).title)
    }

    @Test
    fun absentTitleLeavesConfigurationUnchanged() {
        val body = """{"outbounds":[{"tag":"#profile-title: text"}]}"""
        assertEquals(SubscriptionFeed(body, null), Subscriptions.feed(body, null))
        assertEquals(SubscriptionFeed(body, null), Subscriptions.feed(body, "\u202E\u0007"))
    }

    @Test
    fun legacyHostnameCanUpdateButSavedManualTitleIsPreserved() {
        val source = Source("remote", "example.org", "https://example.org/sub", 1, emptyList())
        val legacy = source.json().apply { remove("autoName") }
        assertTrue(Source.read(legacy).autoName)
        assertFalse(Source.read(legacy.put("name", "My subscription")).autoName)
        assertFalse(Source.read(source.json()).autoName)
        assertTrue(Source.read(source.copy(name = "Provider title", autoName = true).json()).autoName)
    }

    @Test
    fun releaseOrder() {
        assertTrue(Releases.compare("v1.10.0", "1.9.9") > 0)
        assertTrue(Releases.compare("v0.9", "1.0.0") < 0)
        assertEquals(0, Releases.compare("v1.0.0+build42", "1.0"))
        assertTrue(Releases.result("{\"tag_name\":\"v1.1.0\"}", "1.0.9").available)
        assertTrue(
            runCatching { Releases.result("{\"tag_name\":\"v1.0.1-beta\"}", "1.0") }.isFailure
        )
    }

    @Test
    fun settingsRoundTrip() {
        assertEquals("warn", Policy().logLevel)
        val p =
            Policy(
                shareLan = true,
                lanPort = 8090,
                lanPassword = "sample-pw-only",
                autoUpdate = true,
                fakeDns = true,
                fragment = "record",
                mux = "smux",
                warmDelay = true,
                mtu = 1420,
            )
        assertEquals(p, Policy.read(JSONObject(p.json().toString())))
    }

    @Test
    fun schemaReferences() {
        val defs = JSONObject().put("Name", JSONObject().put("type", "string"))
        val cat = Catalog(JSONObject().put("\$defs", defs))
        assertEquals("string", cat.primitive(JSONObject().put("\$ref", "#/\$defs/Name"), null))
    }
}
