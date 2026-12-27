package com.pira.veloce

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class XhttpImportCompatibilityTest {
    private val cdnLink =
        "vless://00000000-0000-4000-8000-000000000001@edge.example.test:2083?" +
            "type=xhttp&security=tls&fp=chrome&alpn=h3%2Ch2&host=cdn.example.test&" +
            "path=%2F&extra=%7B%22xPaddingMethod%22%3A%22tokenish%22%7D#CDN%20%2B%20NL"
    private val realityLink =
        "vless://00000000-0000-4000-8000-000000000002@edge.example.test:443?" +
            "type=tcp&security=reality&alpn=h3%2Ch2#Reality"

    @Test
    fun shareLinksAndBase64FeedsKeepFingerprintAndUnrelatedRows() {
        val source = "$cdnLink\r\n$realityLink"
        val expected = source.replaceFirst("alpn=h3%2Ch2", "alpn=h2")
        assertEquals(listOf(expected), parserInputs(source))

        val wrapped = Base64.getUrlEncoder().withoutPadding().encodeToString(source.toByteArray())
        val inputs = parserInputs(wrapped)
        assertEquals(expected, String(Base64.getDecoder().decode(inputs.single()), Charsets.UTF_8))
    }

    @Test
    fun xrayJsonKeepsFingerprintAndTransportSettings() {
        val source = """
            [{"remarks":"CDN","outbounds":[{"protocol":"vless","streamSettings":{
              "network":"xhttp","security":"tls",
              "tlsSettings":{"alpn":["h3","h2"],"fingerprint":"chrome"},
              "xhttpSettings":{"mode":"auto","extra":{"xPaddingObfsMode":true}}
            }}]}]
        """.trimIndent()
        val expected = JSONArray(source.replace("[\"h3\",\"h2\"]", "[\"h2\"]")).toString()
        val inputs = parserInputs(source)
        assertEquals(listOf(expected), inputs)
    }

    @Test
    fun nativeJsonAndExplicitHttp3GoStraightToTheCore() {
        val nativeJson = """{"outbounds":[{"type":"vless","tls":{"alpn":["h3","h2"]},"transport":{"type":"xhttp"}}]}"""
        val http3Link = cdnLink.replace("alpn=h3%2Ch2", "alpn=h3")
        val alreadyCompatible = cdnLink.replace("alpn=h3%2Ch2", "alpn=h2%2Ch3")
        for (text in listOf(nativeJson, http3Link, alreadyCompatible, realityLink)) {
            assertEquals(listOf(text), parserInputs(text))
        }
    }

    @Test
    fun parserCanRejectTheRewriteWithoutBreakingImport() {
        val original = JSONObject()
        val parsed = XhttpImportCompatibility.parse(cdnLink) { input ->
            check(input == cdnLink) { "Core rejected the rewritten link" }
            original
        }
        assertEquals(original, parsed)
    }

    private fun parserInputs(source: String): List<String> {
        val inputs = mutableListOf<String>()
        XhttpImportCompatibility.parse(source) { input ->
            inputs += input
            JSONObject().put("Nodes", JSONArray())
        }
        return inputs
    }
}
