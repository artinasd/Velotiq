package com.pira.veloce

import java.net.URLDecoder
import java.util.concurrent.CancellationException
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Xray uses HTTP/2 for this ALPN pair. A leading h3 makes Hiddify select QUIC and omit uTLS. */
internal object XhttpImportCompatibility {
    private val vlessLinks = Regex("""^[ \t]*s?vless://[^\r\n]*""", RegexOption.MULTILINE)
    private val xrayAlpn = listOf("h3", "h2")
    private val compatibleAlpn = listOf("h2")

    fun parse(text: String, parseFeed: (String) -> JSONObject): JSONObject {
        val normalized = normalize(text) ?: return parseFeed(text)
        return try {
            parseFeed(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Let the upstream parser handle the original feed if its accepted formats change.
            parseFeed(text)
        }
    }

    private fun normalize(text: String, base64Layers: Int = 3): String? {
        val content = text.removePrefix("\uFEFF")
        val body = content.trim()
        if (body.startsWith('{') || body.startsWith('[')) return normalizeJson(body)

        val links = vlessLinks.replace(content) { normalizeLink(it.value) }
        if (links != content) return links
        if (base64Layers == 0) return null
        val decoded = body.decodeBase64()?.utf8()?.takeUnless { '\uFFFD' in it } ?: return null
        return normalize(decoded, base64Layers - 1)?.encodeUtf8()?.base64()
    }

    private fun normalizeJson(body: String): String? {
        val document = try {
            val reader = JSONTokener(body)
            reader.nextValue().also { if (reader.nextClean() != '\u0000') return null }
        } catch (_: JSONException) {
            return null
        }
        val configs = when (document) {
            is JSONObject -> listOf(document)
            is JSONArray -> (0 until document.length()).mapNotNull(document::optJSONObject)
            else -> return null
        }
        var changed = false
        for (config in configs) {
            val outbounds = config.optJSONArray("outbounds") ?: continue
            for (index in 0 until outbounds.length()) {
                val outbound = outbounds.optJSONObject(index) ?: continue
                if (outbound.optString("protocol") != "vless") continue
                val stream = outbound.optJSONObject("streamSettings") ?: continue
                if (stream.optString("network") != "xhttp" || stream.optString("security") != "tls") continue
                val tls = stream.optJSONObject("tlsSettings") ?: continue
                if (!hasAlpn(tls, xrayAlpn)) continue
                tls.put("alpn", JSONArray(compatibleAlpn))
                changed = true
            }
        }
        return if (changed) document.toString() else null
    }

    private fun normalizeLink(link: String): String {
        val address = link.substringBefore('#')
        val query = address.substringAfter('?', "")
        if (query.isEmpty()) return link
        val fields = query.split('&').toMutableList()
        fun indexOf(key: String) = fields.indices.singleOrNull { fields[it].substringBefore('=') == key }
        val network = indexOf("net") ?: indexOf("type") ?: return link
        val security = indexOf("security") ?: return link
        val alpn = indexOf("alpn") ?: return link
        if (fields[network].substringAfter('=', "") != "xhttp" ||
            fields[security].substringAfter('=', "") != "tls"
        ) return link
        val protocols = try {
            URLDecoder.decode(fields[alpn].substringAfter('=', ""), "UTF-8").split(',')
        } catch (_: IllegalArgumentException) {
            return link
        }
        if (protocols != xrayAlpn) return link
        fields[alpn] = "alpn=h2"
        return address.substringBefore('?') + "?" + fields.joinToString("&") + link.substring(address.length)
    }

    private fun hasAlpn(tls: JSONObject, expected: List<String>): Boolean {
        val values = tls.optJSONArray("alpn") ?: return false
        return values.length() == expected.size && expected.indices.all { values.optString(it) == expected[it] }
    }
}
