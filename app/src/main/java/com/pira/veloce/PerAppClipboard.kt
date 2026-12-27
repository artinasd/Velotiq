/**
 * Clipboard export/import for the per-app proxy selection.
 *
 * The wire format matches v2rayNG and the other V2Ray clients, so a
 * list copied there imports here and the other way round:
 *
 *     true                  <- bypass flag ("true" = the listed apps
 *     com.example.bank         bypass the VPN, "false" = only the
 *     org.example.browser      listed apps use the VPN)
 *
 * followed by one package name per line. Veloce's own "All" mode has
 * no v2rayNG equivalent (their enable switch is separate), so it
 * exports the word "all" as the first line instead; other clients
 * simply skip that unknown line and still read the packages.
 *
 * Import is forgiving about what people actually paste: the header
 * may be missing, packages may be separated by new lines, commas,
 * semicolons or spaces, a JSON array of package names works, and
 * duplicates, blank lines, comments and anything that is not a
 * package name are dropped. Veloce's own package is never imported:
 * it always stays outside the tunnel so it can reach the provider.
 */
package com.pira.veloce

/** A per-app selection read from clipboard text. */
data class PerAppList(val mode: String?, val packages: Set<String>)

object PerAppClipboard {

    /** Veloce itself never enters its own tunnel. */
    private const val SELF = "com.pira.veloce"

    /** A plausible Android package name, e.g. com.example.app. */
    private val PACKAGE =
        Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")

    /**
     * Serialise [mode] ("all" / "except" / "only") and [packages]
     * in the shared clipboard format, sorted for a stable copy.
     */
    fun format(mode: String, packages: Set<String>): String {
        val header =
            when (mode) {
                "except" -> "true"
                "only" -> "false"
                else -> "all"
            }
        val lines = packages.filter { it != SELF }.sorted()
        return (listOf(header) + lines).joinToString("\n")
    }

    /**
     * Parse clipboard [text] into a selection, or null when it
     * holds no package names at all. [PerAppList.mode] is null when
     * the text carried no header, so the caller keeps its mode.
     */
    fun parse(text: String): PerAppList? {
        var mode: String? = null
        val packages = linkedSetOf<String>()
        val tokens =
            text.replace('[', ' ')
                .replace(']', ' ')
                .replace('"', ' ')
                .replace('\'', ' ')
                .split(Regex("""[\s,;]+"""))
        for (raw in tokens) {
            val token = raw.trim().trim('#')
            if (token.isEmpty()) continue
            when (token.lowercase()) {
                "true" -> if (mode == null && packages.isEmpty()) mode = "except"
                "false" -> if (mode == null && packages.isEmpty()) mode = "only"
                "all", "except", "only" ->
                    if (mode == null && packages.isEmpty()) mode = token.lowercase()
                else ->
                    if (token != SELF && PACKAGE.matches(token)) packages += token
            }
        }
        if (packages.isEmpty() && mode == null) return null
        return PerAppList(mode, packages)
    }
}
