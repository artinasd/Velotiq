/**
 * Data models shared across the app: nodes, profiles and settings.
 * Each model serialises to/from the JSON kept in the Vault.
 */
package com.pira.veloce

import java.util.UUID
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

internal const val DEFAULT_THEME = "light"
internal const val DEFAULT_ACCENT = 1 // Blue in the appearance palette.

/**
 * The Hiddify (x-ray, sing-box) core uniquifies duplicate tags as
 * `Name § 2`. That is a core-internal marker, not a name the user
 * chose, so it is stripped and the config shows its own name only
 * — duplicates simply display the identical name, with no number
 * added. Only a trailing `§ N` is stripped; the stored outbound
 * (and every tag reference inside it) and the node id stay
 * untouched, so existing selections survive the rename.
 */
internal fun displayNodeName(name: String): String {
    val match = Regex("""^(.*\S)\s*§\s*\d+\s*$""").matchEntire(name)
        ?: return if (Regex("""^\s*§\s*\d+\s*$""").matches(name)) "" else name
    return displayNodeName(match.groupValues[1])
}

/**
 * Clean the names in one source without numbering duplicates:
 * strip the core's trailing `§ N` marker, and also strip a
 * trailing `(N)` left by 1.0.41's numbering when the base name
 * itself is present in the same source (so `Name` and `Name (2)`
 * both show as `Name`). A config genuinely named `Name (2)` with
 * no `Name` beside it keeps its name. Every id, order and
 * outbound stays exactly as it was.
 */
internal fun cleanNodeNames(nodes: List<Node>): List<Node> {
    val present = nodes.map { displayNodeName(it.name) }.toSet()
    val numbered = Regex("""^(.*\S)\s*\((\d+)\)$""")
    fun ultimateBase(name: String): String {
        var base = name
        while (true) {
            val match = numbered.matchEntire(base) ?: return base
            if ((match.groupValues[2].toIntOrNull() ?: 0) < 2) return base
            base = match.groupValues[1]
        }
    }
    return nodes.map { node ->
        var name = displayNodeName(node.name)
        while (true) {
            val match = numbered.matchEntire(name) ?: break
            if ((match.groupValues[2].toIntOrNull() ?: 0) < 2) break
            val base = match.groupValues[1]
            if (base !in present && ultimateBase(name) !in present) break
            name = base
        }
        if (name == node.name) node else node.copy(name = name)
    }
}

/** One server/config entry inside a subscription. */
data class Node(
    val id: String,
    val name: String,
    val kind: String,
    val server: String,
    val port: Int,
    val outbound: String,
) {
    fun json() =
        JSONObject()
            .put("ID", id)
            .put("Name", name)
            .put("Type", kind)
            .put("Server", server)
            .put("Port", port)
            .put("Out", JSONObject(outbound))

    val displayKind
        get() =
            when (kind) {
                "shadowsocks" -> "Shadowsocks"
                "hysteria2" -> "Hysteria 2"
                "vmess" -> "VMess"
                "trojan" -> "Trojan"
                "aether" -> "Aether"
                "psiphon" -> "Psiphon"
                "tor" -> "Tor"
                "openconnect" -> "OpenConnect"
                "openvpn-client" -> "OpenVPN"
                "ikev2-client" -> "IKEv2"
                "wireguard" -> "WireGuard"
                "sstp-client" -> "SSTP"
                "masque-client" -> "MASQUE"
                "tailscale" -> "Tailscale"
                "awg" -> "AmneziaWG"
                "warp" -> "WARP"
                "tunnel_client" -> "Tunnel"
                "juicity" -> "Juicity"
                "mieru" -> "Mieru"
                "shadowquic" -> "ShadowQUIC"
                "sudoku" -> "Sudoku"
                "trusttunnel" -> "TrustTunnel"
                "dnstt" -> "DNSTT"
                "masterdns" -> "MasterDNS"
                "soar" -> "Soar"
                "gooserelay" -> "GooseRelay"
                "call" -> "Call"
                "bond" -> "Bond"
                "masque" -> "MASQUE (WARP)"
                "wireguard_legacy" -> "WireGuard (legacy)"
                "xray" -> "Xray"
                "ssh" -> "SSH"
                "snell" -> "Snell"
                "shadowtls" -> "ShadowTLS"
                "naive" -> "Naive"
                "socks" -> "SOCKS"
                "http" -> "HTTP"
                "hysteria" -> "Hysteria"
                "anytls" -> "AnyTLS"
                else -> kind.uppercase()
            }

    val plain
        get() =
            kind == "native" ||
                kind in setOf("http", "socks", "vless", "trojan") &&
                    JSONObject(outbound).let {
                        (it.optJSONObject("_out") ?: it)
                            .optJSONObject("tls")
                            ?.optBoolean("enabled") != true
                    }

    companion object {
        fun read(j: JSONObject) =
            Node(
                j.getString("ID"),
                // Stored `Name § 2` (from the core) shows as `Name`.
                displayNodeName(j.getString("Name")),
                j.getString("Type"),
                j.getString("Server"),
                j.getInt("Port"),
                j.getJSONObject("Out").toString(),
            )
    }
}

/** One subscription (or local group) and its nodes. */
data class Source(
    val id: String,
    val name: String,
    val url: String,
    val updated: Long,
    val nodes: List<Node>,
    val manual: Boolean = false,
    /**
     * A local subscription: a named group with no URL that the user
     * fills by hand (paste, file, QR, manual form). Older profiles
     * have no such flag and read as false, so nothing migrates.
     */
    val local: Boolean = false,
    /** A remote title supplied by the feed or inferred from its hostname. */
    val autoName: Boolean = false,
) {
    fun json() =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("url", url)
            .put("manual", manual)
            .put("local", local)
            .put("autoName", autoName)
            .put("updated", updated)
            .put("nodes", JSONArray(nodes.map { it.json() }))

    companion object {
        fun read(j: JSONObject): Source {
            val name = j.getString("name")
            val url = j.getString("url")
            return Source(
                j.getString("id"),
                name,
                url,
                j.getLong("updated"),
                // Names already stored are cleaned on load too,
                // so a list saved with `§ N` markers or 1.0.41's
                // `(N)` numbering repairs itself without changing
                // ids or the selection.
                cleanNodeNames(j.getJSONArray("nodes").objects().map { Node.read(it) }),
                j.optBoolean("manual", false),
                j.optBoolean("local", false),
                // Older unnamed subscriptions were saved with just the hostname.
                j.optBoolean("autoName", name == url.toHttpUrlOrNull()?.host),
            )
        }
    }
}

/** The array elements as a list of JSON objects. */
fun JSONArray.objects() = List(length()) { getJSONObject(it) }

/** User settings: DNS, routing, per-app proxy and preferences. */
data class Policy(
    val dns: String = "tcp://8.8.8.8",
    val bootstrap: String = "1.1.1.1",
    val dnsDirect: Boolean = false,
    val noCache: Boolean = false,
    val strategy: String = "prefer_ipv6",
    val mtu: Int = 1500,
    val stack: String = "mixed",
    val bypassLan: Boolean = false,
    val regionRoutingMode: String = "off",
    val region: String = "ir",
    val geoIp: Boolean = true,
    val geoSite: Boolean = true,
    val mode: String = "all",
    val packages: Set<String> = emptySet(),
    val accent: Int = DEFAULT_ACCENT,
    val motion: Boolean = true,
    val refresh: Boolean = false,
    val fakeDns: Boolean = false,
    val mux: String = "off",
    val muxStreams: Int = 8,
    val muxPadding: Boolean = false,
    val fragment: String = "off",
    val fragmentDelay: Int = 500,
    val logLevel: String = "warn",
    val probeUrl: String = "http://captive.apple.com/hotspot-detect.html",
    /**
     * Unified (warm) real delay by default, like Hiddify: the
     * request runs twice on one connection and only the second
     * is reported. Cold remains selectable in Settings.
     */
    val warmDelay: Boolean = true,
    val probeTimeout: Int = 8,
    /** Bulk delay-test concurrency, selectable from 1 to 32. */
    val delayConcurrency: Int = 32,
    val testType: String = "url",
    val autoUpdate: Boolean = false,
    val shareLan: Boolean = false,
    val lanPort: Int = 2080,
    val lanPassword: String = "",
    val language: String = "en",
    val theme: String = DEFAULT_THEME, // dark | light
    /**
     * Android service mode: "vpn" (VpnService TUN, the default) or
     * "proxy" (no TUN; a local SOCKS/HTTP mixed inbound on
     * proxyPort that other apps point at by hand).
     */
    val serviceMode: String = "vpn",
    val proxyPort: Int = 10808,
    /**
     * User-defined routing rules, evaluated top to bottom before
     * the built-in region rule.
     */
    val customRules: List<CustomRule> = emptyList(),
    /**
     * LAN sharing customization. Protocol: mixed | socks | http.
     * Bind: lan (the Wi-Fi address only) | all (0.0.0.0).
     */
    val lanProtocol: String = "mixed",
    val lanUsername: String = "veloce",
    val lanAuth: Boolean = true,
    val lanBind: String = "all",
    val autoRecoverRevoke: Boolean = true,
    val serverLock: Boolean = true,
    val autoUpdateAndPing: Boolean = true,
    val sortByPing: Boolean = true,
) {
    fun json() =
        JSONObject()
            .put("DNS", dns)
            .put("Bootstrap", bootstrap)
            .put("DNSDirect", dnsDirect)
            .put("NoCache", noCache)
            .put("IPStrategy", strategy)
            .put("MTU", mtu)
            .put("Stack", stack)
            .put("BypassLAN", bypassLan)
            .put("Iran", regionRoutingMode)
            .put("Region", region)
            .put("GeoIP", geoIp)
            .put("GeoSite", geoSite)
            .put("mode", mode)
            .put("packages", JSONArray(packages.toList()))
            .put("accent", accent)
            .put("motion", motion)
            .put("refresh", refresh)
            .put("FakeDNS", fakeDns)
            .put("Mux", mux)
            .put("MuxStreams", muxStreams)
            .put("MuxPadding", muxPadding)
            .put("Fragment", fragment)
            .put("FragmentDelay", fragmentDelay)
            .put("LogLevel", logLevel)
            .put("ProbeURL", probeUrl)
            .put("WarmDelay", warmDelay)
            .put("WarmDelayV2", true)
            .put("ProbeTimeout", probeTimeout)
            .put("DelayConcurrencyV2", delayConcurrency.coerceIn(1, 32))
            .put("TestType", testType)
            .put("autoUpdate", autoUpdate)
            .put("ShareLAN", shareLan)
            .put("LANPort", lanPort)
            .put("LANPassword", lanPassword)
            .put("language", language)
            .put("theme", theme)
            .put("ServiceMode", serviceMode)
            .put("ProxyPort", proxyPort)
            .put("CustomRules", JSONArray(customRules.map { it.json() }))
            .put("LANProtocol", lanProtocol)
            .put("LANUsername", lanUsername)
            .put("LANAuth", lanAuth)
            .put("LANBind", lanBind)
            .put("AutoRecoverRevoke", autoRecoverRevoke)
            .put("ServerLock", serverLock)
            .put("AutoUpdateAndPing", autoUpdateAndPing)
            .put("SortByPing", sortByPing)

    /**
     * True when [other] would build the same running tunnel, so a
     * settings save while connected needs no reconnect. Appearance
     * (theme, accent, motion), language, update checks, delay-test
     * options never touch the tunnel;
     * DNS, routing, per-app mode, transport and LAN sharing do.
     */
    fun tunnelConfigEquals(other: Policy): Boolean =
        dns == other.dns &&
            bootstrap == other.bootstrap &&
            dnsDirect == other.dnsDirect &&
            noCache == other.noCache &&
            strategy == other.strategy &&
            mtu == other.mtu &&
            stack == other.stack &&
            bypassLan == other.bypassLan &&
            regionRoutingMode == other.regionRoutingMode &&
            region == other.region &&
            geoIp == other.geoIp &&
            geoSite == other.geoSite &&
            mode == other.mode &&
            packages == other.packages &&
            fakeDns == other.fakeDns &&
            mux == other.mux &&
            muxStreams == other.muxStreams &&
            muxPadding == other.muxPadding &&
            fragment == other.fragment &&
            fragmentDelay == other.fragmentDelay &&
            logLevel == other.logLevel &&
            shareLan == other.shareLan &&
            lanPort == other.lanPort &&
            lanPassword == other.lanPassword &&
            serviceMode == other.serviceMode &&
            proxyPort == other.proxyPort &&
            customRules == other.customRules &&
            lanProtocol == other.lanProtocol &&
            lanUsername == other.lanUsername &&
            lanAuth == other.lanAuth &&
            lanBind == other.lanBind

    /**
     * True when [other] would measure delay the same way, so the
     * pings already on screen stay valid. Theme, accent, motion
     * and language never invalidate a measured ping; the test
     * URL, warm/cold mode, timeout and test type do.
     */
    fun delayConfigEquals(other: Policy): Boolean =
        probeUrl == other.probeUrl &&
            warmDelay == other.warmDelay &&
            probeTimeout == other.probeTimeout &&
            testType == other.testType

    val appSummary
        get() =
            when (mode) {
                "only" -> "Only " + packages.size + " selected"
                "except" -> packages.size.toString() + " excluded"
                else -> "All apps"
            }

    val regionName
        get() =
            when (region) {
                "cn" -> "China"
                "ru" -> "Russia"
                "af" -> "Afghanistan"
                "id" -> "Indonesia"
                "tr" -> "Turkey"
                "br" -> "Brazil"
                "other" -> "Other"
                else -> "Iran"
            }

    val regionFlag
        get() =
            when (region) {
                "cn" -> "🇨🇳"
                "ru" -> "🇷🇺"
                "af" -> "🇦🇫"
                "id" -> "🇮🇩"
                "tr" -> "🇹🇷"
                "br" -> "🇧🇷"
                "other" -> "🌍"
                else -> "🇮🇷"
            }

    val regionRoutingSummary
        get() =
            when (regionRoutingMode) {
                "auto" -> "Automatic"
                "custom" ->
                    listOfNotNull("GeoIP".takeIf { geoIp }, "GeoSite".takeIf { geoSite })
                        .joinToString(" + ")
                        .ifEmpty { "None selected" }
                else -> "Disabled"
            }

    companion object {
        fun read(j: JSONObject): Policy {
            val a = j.optJSONArray("packages") ?: JSONArray()
            return Policy(
                j.getString("DNS"),
                j.getString("Bootstrap"),
                j.getBoolean("DNSDirect"),
                j.getBoolean("NoCache"),
                j.getString("IPStrategy"),
                j.getInt("MTU"),
                j.getString("Stack"),
                j.getBoolean("BypassLAN"),
                j.getString("Iran"),
                j.optString(
                    "Region",
                    if (j.getString("Iran") == "off") "ir" else "ir",
                ),
                j.getBoolean("GeoIP"),
                j.getBoolean("GeoSite"),
                j.getString("mode"),
                List(a.length()) { a.getString(it) }.toSet(),
                j.optInt("accent", DEFAULT_ACCENT),
                j.optBoolean("motion", true),
                j.optBoolean("refresh", false),
                j.optBoolean("FakeDNS", false),
                j.optString("Mux", "off"),
                j.optInt("MuxStreams", 8),
                j.optBoolean("MuxPadding", false),
                j.optString("Fragment", "off"),
                j.optInt("FragmentDelay", 500),
                j.optString("LogLevel", "warn"),
                j.optString("ProbeURL", "https://www.gstatic.com/generate_204"),
                /*
                 * Settings saved before unified delay defaulted
                 * to cold, which read several times Hiddify's
                 * number for the same server; switch those to
                 * warm once. The choice stays editable after.
                 */
                if (j.has("WarmDelayV2")) j.optBoolean("WarmDelay", true)
                else true,
                j.optInt("ProbeTimeout", 8),
                j.optInt("DelayConcurrencyV2", 32).coerceIn(1, 32),
                j.optString("TestType", "url"),
                j.optBoolean("autoUpdate", false),
                j.optBoolean("ShareLAN", false),
                j.optInt("LANPort", 2080),
                j.optString("LANPassword", ""),
                j.optString("language", "en"),
                j.optString("theme", DEFAULT_THEME),
                j.optString("ServiceMode", "vpn").takeIf { it == "proxy" } ?: "vpn",
                j.optInt("ProxyPort", 10808).takeIf { it in 1024..65535 } ?: 10808,
                (j.optJSONArray("CustomRules")?.let { array ->
                    (0 until array.length()).mapNotNull {
                        array.optJSONObject(it)?.let { CustomRule.read(it) }
                    }
                } ?: emptyList()),
                j.optString("LANProtocol", "mixed")
                    .takeIf { it in setOf("mixed", "socks", "http") } ?: "mixed",
                j.optString("LANUsername", "veloce").ifBlank { "veloce" },
                /*
                 * Profiles from before optional auth kept a
                 * password; keep auth on for them.
                 */
                if (j.has("LANAuth")) j.optBoolean("LANAuth", true)
                else j.optString("LANPassword").isNotBlank(),
                j.optString("LANBind", "all")
                    .takeIf { it in setOf("lan", "all") } ?: "all",
                j.optBoolean("AutoRecoverRevoke", true),
                j.optBoolean("ServerLock", true),
                j.optBoolean("AutoUpdateAndPing", true),
                j.optBoolean("SortByPing", true),
            )
        }
    }
}

/** Identifies one exact server row inside a specific subscription. */
data class ServerRef(
    val sourceId: String,
    val nodeId: String,
) {
    val isValid: Boolean get() = sourceId.isNotBlank() && nodeId.isNotBlank()
}

/** Everything saved on device: sources, selection, policy. */
data class Profile(
    val sources: List<Source> = emptyList(),
    val selected: String = "",
    val policy: Policy = Policy(),
    val selectedSourceId: String = "",
) {
    val nodes by lazy { sources.flatMap { it.nodes }.distinctBy { it.id } }
    val localSubscriptions get() = sources.filter { it.local }

    /**
     * Exact `(source, node)` matching `(selectedSourceId, selected)`.
     * When [selectedSourceId] is set, an identical node id in a different
     * subscription never substitutes for the chosen entry.
     */
    val currentEntry: Pair<Source, Node>?
        get() {
            if (selected.isBlank()) return null
            if (selectedSourceId.isNotBlank()) {
                val src = sources.firstOrNull { it.id == selectedSourceId } ?: return null
                val node = src.nodes.firstOrNull { it.id == selected } ?: return null
                return src to node
            }
            return sources.firstNotNullOfOrNull { s ->
                s.nodes.firstOrNull { it.id == selected }?.let { s to it }
            }
        }

    val current
        get() = currentEntry?.second

    val currentRef: ServerRef?
        get() = currentEntry?.let { (s, n) -> ServerRef(s.id, n.id) }

    /**
     * Look up `(source, node)` strictly by [sourceId] when non-blank.
     * Falls back to the first matching source only for legacy calls
     * where [sourceId] is blank.
     */
    fun findNode(sourceId: String, nodeId: String): Pair<Source, Node>? {
        if (nodeId.isBlank()) return null
        if (sourceId.isNotBlank()) {
            val src = sources.firstOrNull { it.id == sourceId } ?: return null
            val node = src.nodes.firstOrNull { it.id == nodeId } ?: return null
            return src to node
        }
        return sources.firstNotNullOfOrNull { s ->
            s.nodes.firstOrNull { it.id == nodeId }?.let { s to it }
        }
    }

    /** True only for the single selected `(sourceId, nodeId)` row. */
    fun isSelectedRow(sourceId: String, nodeId: String): Boolean {
        if (selected.isBlank() || nodeId != selected) return false
        val effectiveSourceId =
            if (selectedSourceId.isNotBlank()) selectedSourceId
            else initialServerSourceId
        return effectiveSourceId.isNotBlank() && sourceId == effectiveSourceId
    }

    /** Keep `(selected, selectedSourceId)` consistent with [sources]. */
    fun normalizedSelection(): Profile {
        if (selected.isBlank()) {
            return if (selectedSourceId.isEmpty()) this else copy(selectedSourceId = "")
        }
        val entry = currentEntry
        return if (entry != null) {
            if (selectedSourceId == entry.first.id) this
            else copy(selectedSourceId = entry.first.id)
        } else {
            copy(selected = "", selectedSourceId = "")
        }
    }

    /**
     * The source the Servers page opens filtered to: the
     * subscription (remote, local or manual group) that holds the
     * currently selected config, or "" (All) when nothing is
     * selected or the selection is gone. Only the initial filter;
     * the user can switch chips freely afterwards.
     */
    val initialServerSourceId: String
        get() = currentEntry?.first?.id ?: ""

    fun json() =
        JSONObject()
            .put("sources", JSONArray(sources.map { it.json() }))
            .put("selected", selected)
            .put("selectedSourceId", selectedSourceId)
            .put("policy", policy.json())

    companion object {
        fun read(j: JSONObject): Profile {
            val sources = j.getJSONArray("sources").objects().map { Source.read(it) }
            val selected = j.getString("selected")
            val storedSourceId = j.optString("selectedSourceId", "")
            val resolvedSourceId =
                when {
                    selected.isBlank() -> ""
                    storedSourceId.isNotBlank() -> storedSourceId
                    else -> sources.firstOrNull { s -> s.nodes.any { it.id == selected } }?.id ?: ""
                }
            return Profile(
                sources,
                selected,
                Policy.read(j.getJSONObject("policy")),
                resolvedSourceId,
            )
        }
    }
}

/**
 * Put freshly imported local configs into the chosen local
 * subscription, creating it first when the user named a new one.
 * Configs with an id already in the group are replaced in place,
 * so re-importing a list updates it instead of duplicating it.
 */
internal fun Profile.withLocalNodes(
    nodes: List<Node>,
    targetId: String?,
    targetName: String,
): Profile {
    val existing = localSubscriptions.find { it.id == targetId }
    val merged =
        if (existing == null) nodes
        else {
            val fresh = nodes.associateBy { it.id }
            existing.nodes.map { fresh[it.id] ?: it } +
                nodes.filter { node -> existing.nodes.none { it.id == node.id } }
        }
    val source =
        Source(
            existing?.id ?: UUID.randomUUID().toString(),
            existing?.name
                ?: targetName.trim().take(60).ifBlank { "Local subscription" },
            "",
            System.currentTimeMillis(),
            // A config added to a group that already has its name
            // keeps that identical name — no number is added and
            // ids never change.
            cleanNodeNames(merged),
            manual = false,
            local = true,
        )
    val selectFirst = this.nodes.isEmpty() && nodes.isNotEmpty()
    return copy(
        sources = listOf(source) + sources.filterNot { it.id == source.id },
        selected = if (selectFirst) nodes.first().id else selected,
        selectedSourceId = if (selectFirst) source.id else selectedSourceId,
    )
}

/**
 * Replace one node inside its own source (pencil edit), keeping
 * the source, the other configs in it and the selection.
 */
internal fun Profile.replacingNode(
    source: Source,
    previousNode: Node?,
    saved: Node,
): Profile {
    val oldId = previousNode?.id ?: source.nodes.firstOrNull()?.id
    val updateSelection = isSelectedRow(source.id, oldId.orEmpty())
    return copy(
        sources =
            sources.map {
                if (it.id != source.id) it
                else
                    it.copy(
                        name =
                            if (it.local || it.nodes.size > 1) it.name else saved.name,
                        updated = System.currentTimeMillis(),
                        nodes =
                            if (it.nodes.any { node -> node.id == oldId })
                                it.nodes.map { node ->
                                    if (node.id == oldId) saved else node
                                }
                            else it.nodes + saved,
                    )
            },
        selected = if (updateSelection) saved.id else selected,
        selectedSourceId = if (updateSelection) source.id else selectedSourceId,
    )
}


/**
 * Remove one config from its source (delete in the edit dialog).
 * A local subscription group stays even when it becomes empty; a
 * one-config source with no URL goes away with its config. When the
 * deleted config was selected, the first remaining config in the
 * same source (else anywhere) becomes the selection.
 */
internal fun Profile.withoutNode(source: Source, node: Node): Profile {
    val wasSelected = isSelectedRow(source.id, node.id)
    val nextSources =
        sources.mapNotNull { s ->
            if (s.id != source.id) s
            else {
                val remaining = s.nodes.filterNot { it.id == node.id }
                if (remaining.isEmpty() && !s.local && s.url.isBlank()) null
                else
                    s.copy(
                        nodes = remaining,
                        updated = System.currentTimeMillis(),
                    )
            }
        }
    if (!wasSelected) {
        return copy(sources = nextSources)
    }
    if (policy.serverLock) {
        return copy(sources = nextSources, selected = "", selectedSourceId = "")
    }
    val nextEntry =
        nextSources.firstOrNull { it.id == source.id }
            ?.nodes?.firstOrNull()?.let { source.id to it.id }
            ?: nextSources.firstOrNull { it.nodes.isNotEmpty() }
                ?.let { s -> s.id to s.nodes.first().id }
    return copy(
        sources = nextSources,
        selected = nextEntry?.second ?: "",
        selectedSourceId = nextEntry?.first ?: "",
    )
}
