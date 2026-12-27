/**
 * Share-link and subscription parsing helpers.
 * Also the GitHub release check behind the in-app update note.
 */
package com.pira.veloce

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject

/** A subscription link handed to the app from outside. */
data class Incoming(val url: String, val name: String = "")

/** A downloaded subscription and its optional provider title. */
internal data class SubscriptionFeed(val body: String, val title: String?)

/** Validates subscriptions and parses Arq links and legacy Veloce links. */
object Subscriptions {
    private val titleComment = Regex(
        """^[ \t]*(?:#|//)[ \t]*profile-title[ \t]*:[ \t]*([^\r\n]*)(?:\r\n|\n|\r|$)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
    )

    internal fun feed(body: String, titleHeader: String?): SubscriptionFeed {
        val content = body.removePrefix("\uFEFF")
        val directive = content.lineSequence().take(10)
            .takeWhile { line ->
                val trimmed = line.trimStart()
                trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")
            }
            .firstNotNullOfOrNull { titleComment.matchEntire(it) }
        // Remove the title line before handing the configuration to the core.
        val payload = if (directive == null) body else titleComment.replaceFirst(content, "")
        val title = profileTitle(titleHeader) ?: profileTitle(directive?.groupValues?.get(1))
        return SubscriptionFeed(payload, title)
    }

    private fun profileTitle(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val title = if (value.startsWith("base64:", ignoreCase = true)) {
            val encoded = value.substringAfter(':').trim().takeIf { it.length <= 4096 }
            encoded?.decodeBase64()?.utf8()?.takeUnless { '\uFFFD' in it } ?: return null
        } else value
        return title.filterNot {
            it.isISOControl() ||
                (Character.getType(it) == Character.FORMAT.toInt() && it !in '\u200C'..'\u200D')
        }.trim().take(60).trimEnd { it.isWhitespace() || it.isHighSurrogate() }
            .takeIf { it.isNotEmpty() }
    }

    fun checked(raw: String): HttpUrl {
        val text = raw.trim()
        require(
            text.length in 1..8192 &&
                text.none { it.isISOControl() } &&
                text.substringBefore('#').none { it == '\\' }
        )
        require(text.startsWith("http://", true) || text.startsWith("https://", true))
        val u = requireNotNull(text.toHttpUrlOrNull())
        require(u.username.isEmpty() && u.password.isEmpty())
        require(u.host.isNotBlank() && u.port in 1..65535)
        /*
         * Providers often append a label after '#', as in
         * ".../sub.txt#(Provider.t.me)" or a bare trailing '#'.
         * A fragment is client-side only and is never sent to the
         * server, so accept the link and store and fetch it
         * without the fragment instead of rejecting it.
         */
        return u.newBuilder().fragment(null).build()
    }

    /** Parse a clipboard or QR payload into a validated subscription link, or null. */
    internal fun quickImport(raw: String): Incoming? {
        val text = raw.trim()
        if (text.isEmpty() || text.contains('\n') || text.contains('\r')) return null
        read(text)?.let { return it }
        val url = runCatching { checked(text) }.getOrNull() ?: return null
        return Incoming(url.toString())
    }

    private fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    fun read(text: String): Incoming? =
        runCatching {
                require(text.length <= 25000)
                val prefixLength = when {
                    text.startsWith("arq://", true) -> "arq://".length
                    text.startsWith("veloce://", true) -> "veloce://".length
                    else -> error("Unsupported subscription link")
                }
                val tail = text.substring(prefixLength)
                val decoded =
                    when {
                        tail.startsWith("http://", true) || tail.startsWith("https://", true) ->
                            Incoming(tail)
                        tail.startsWith("https%3A", true) || tail.startsWith("http%3A", true) ->
                            Incoming(decode(tail))
                        else -> {
                            val u = URI(text)
                            require(
                                u.host?.lowercase() in setOf("add", "import", "sub", "subscribe")
                            )
                            require(u.rawFragment == null && u.rawUserInfo == null && u.port == -1)
                            val path = u.rawPath.orEmpty().trim('/')
                            val fields =
                                u.rawQuery
                                    .orEmpty()
                                    .split('&')
                                    .filter { it.isNotBlank() }
                                    .map {
                                        decode(it.substringBefore('=')) to
                                            decode(it.substringAfter('=', ""))
                                    }
                            val links =
                                fields.filter { it.first == "url" || it.first == "subscription" }
                            require(
                                links.size == 1 && path.isEmpty() ||
                                    links.isEmpty() && path.isNotBlank()
                            )
                            val name =
                                fields
                                    .firstOrNull { it.first == "name" }
                                    ?.second
                                    .orEmpty()
                                    .filterNot {
                                        it.isISOControl() ||
                                            Character.getType(it) == Character.FORMAT.toInt()
                                    }
                                    .take(60)
                            Incoming(links.firstOrNull()?.second ?: decode(path), name)
                        }
                    }
                Incoming(checked(decoded.url).toString(), decoded.name)
            }
            .getOrNull()

    fun create(url: String, name: String): String {
        fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "arq://import?url=" +
            encode(checked(url).toString()) +
            "&name=" +
            encode(name.take(60))
    }
}

/** Checks the fork's GitHub Releases for a newer Arq version. */
object Releases {
    const val API = "https://api.github.com/repos/artinasd/Velotiq/releases/latest"
    const val REPO = "https://github.com/artinasd/Velotiq"
    const val URL = "$REPO/releases/latest"
    private val version =
        Regex("""^[vV]?([0-9]{1,9})\.([0-9]{1,9})(?:\.([0-9]{1,9}))?(?:\+[A-Za-z0-9.-]+)?$""")

    fun compare(left: String, right: String): Int {
        fun parts(value: String): List<Int> {
            val m = requireNotNull(version.matchEntire(value.trim()))
            return (1..3).map { m.groupValues[it].toIntOrNull() ?: 0 }
        }
        val l = parts(left)
        val r = parts(right)
        for (i in 0..2) if (l[i] != r[i]) return l[i].compareTo(r[i])
        return 0
    }

    fun result(json: String, installed: String): UpdateState {
        val j = JSONObject(json)
        require(!j.optBoolean("draft") && !j.optBoolean("prerelease"))
        val tag = j.getString("tag_name")
        val abi = android.os.Build.SUPPORTED_ABIS?.firstOrNull() ?: "universal"
        val assets = j.optJSONArray("assets")
        var download = URL
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith("-" + abi + ".apk"))
                    download = a.optString("browser_download_url", URL)
            }
        }
        return if (compare(tag, installed) > 0)
            UpdateState("Version " + tag + " is available", true, download = download)
        else UpdateState("Up to date · Latest release " + tag)
    }
}

/** Result of the update check, shown in Settings. */
data class UpdateState(
    val note: String = "Check GitHub Releases",
    val available: Boolean = false,
    val checking: Boolean = false,
    val download: String = Releases.URL,
)
