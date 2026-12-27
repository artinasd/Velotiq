/**
 * Universal two-hop chaining (1.0.61, completed in 1.0.62).
 *
 * Every saved config can carry one optional chain hop:
 *   alone  -> this config only (the default; absent = alone)
 *   after  -> partner -> this config (this config is the exit)
 *   before -> this config -> partner (the partner is the exit)
 *
 * Generic/manual nodes store it Android-side in the outbound
 * wrapper as `_chain`; Aether profiles store the same three fields
 * inside their Aether settings. Psiphon and Tor profiles keep their
 * own direction modes (alone / server-after / psiphon-after /
 * tor-after / the explicit Psiphon<->Tor and Aether modes), whose
 * partner picker accepts the other special profiles too.
 * The chain object never reaches the sing-box core JSON: Core
 * materialises the two hops as detours, a selector over the exit,
 * a child-process SOCKS5, or — when Aether is the exit after a
 * server/Tor — an Aether `--upstream` dial through a loopback
 * SOCKS inbound that detours to the first hop.
 *
 * Rules enforced everywhere a chain is saved:
 *  - the partner is a different saved config, never a native full
 *    config, selector, urltest, direct, block or dns entry;
 *  - chains are exactly two hops: a partner that carries its own
 *    saved chain is still listed and selectable, but in this chain
 *    it runs alone as the single other hop — its saved chain is
 *    neither followed nor overwritten (1.0.62; before that such a
 *    partner was silently hidden from every picker, so e.g. a
 *    Psiphon profile set to Psiphon-after-server never appeared
 *    in the Tor or v2ray/Aether chain pickers);
 *  - Aether cannot chain with another Aether profile (its Gool/MIM
 *    protocols already nest WARP hops);
 *  - when Aether is the exit after another hop, its protocol must
 *    be a MASQUE-family one: WireGuard and classic Gool need UDP
 *    to reach WARP and the Aether core refuses them in reverse /
 *    upstream mode.
 */
package com.pira.veloce

import org.json.JSONObject

/** Saved chain choice of one generic or Aether config. */
data class ChainSettings(
    val mode: String = "alone", // alone | after | before
    val partnerId: String = "",
    val partnerName: String = "",
) {
    val chained get() = mode in setOf("after", "before")

    fun json() =
        JSONObject()
            .put("mode", mode)
            .put("partnerId", partnerId)
            .put("partnerName", partnerName)

    companion object {
        fun read(raw: JSONObject?): ChainSettings {
            val a = raw ?: return ChainSettings()
            fun text(key: String, default: String) =
                (a.opt(key) as? String)?.trim() ?: default
            return ChainSettings(
                mode = text("mode", "alone"),
                partnerId = text("partnerId", ""),
                partnerName = text("partnerName", ""),
            )
        }
    }
}

/** Which child process (if any) a resolved two-hop chain needs. */
enum class ChainChild {
    NONE,

    /** Aether profile alone / first hop / upstream exit. */
    AETHER,

    /** Psiphon profile alone as the first hop (psiphon-only). */
    PSIPHON,

    /** Psiphon+Aether inside one Aether child (reverse / chain). */
    PSIPHON_AETHER,
}

/**
 * A resolved chain: the selected config, its partner (null when
 * alone), the child process to run and whether that child dials
 * out through the first hop (`--upstream`, so the core must start
 * before the child).
 */
data class ChainPlan(
    val node: Node,
    val partner: Node?,
    val child: ChainChild = ChainChild.NONE,
    val upstream: Boolean = false,
) {
    val chained get() = partner != null
}

object Chain {
    val MODES = listOf("alone", "after", "before")

    private val EXCLUDED_KINDS =
        setOf("native", "selector", "urltest", "direct", "block", "dns", "")

    /** The chain stored on a generic or Aether node; alone otherwise. */
    fun of(node: Node): ChainSettings =
        when {
            Aether.isAether(node) -> {
                val s = Aether.settingsOf(node)
                ChainSettings(s.chainMode, s.chainPartnerId, s.chainPartnerName)
            }
            Psiphon.isPsiphon(node) || Tor.isTor(node) -> ChainSettings()
            else ->
                ChainSettings.read(
                    runCatching { JSONObject(node.outbound) }
                        .getOrNull()
                        ?.optJSONObject("_chain")
                )
        }

    /** Partner id for every chain flavour, or "" when alone. */
    fun partnerIdOf(node: Node): String =
        when {
            Psiphon.isPsiphon(node) -> Psiphon.settingsOf(node).partnerId
            Tor.isTor(node) -> Tor.settingsOf(node).partnerId
            else -> of(node).partnerId.takeIf { of(node).chained }.orEmpty()
        }

    /** True when the config runs on its own, so it can be a partner. */
    fun isAlone(node: Node): Boolean =
        when {
            Psiphon.isPsiphon(node) -> Psiphon.settingsOf(node).mode == "alone"
            Tor.isTor(node) -> Tor.settingsOf(node).mode == "alone"
            else -> !of(node).chained
        }

    fun isChained(node: Node): Boolean = !isAlone(node)

    /** A native full config can never be one hop of a chain. */
    fun isNative(node: Node): Boolean =
        runCatching { JSONObject(node.outbound).has("_config") }
            .getOrDefault(false)

    /**
     * Every config the partner picker may offer for [selfId]:
     * all protocols and endpoints plus Aether/Psiphon/Tor profiles,
     * except the config itself and native/selector/urltest/direct/
     * block/dns entries. A config that already carries a chain is
     * offered too; used as the partner it runs alone as one hop
     * (see the file header), which the picker labels in place.
     */
    fun candidates(all: List<Node>, selfId: String): List<Node> =
        all.filter {
            it.id != selfId &&
                it.kind !in EXCLUDED_KINDS &&
                !isNative(it)
        }

    /**
     * Psiphon settings for a Psiphon profile used as the partner
     * hop: its own saved chain is not followed, so the child runs
     * Psiphon alone (region/transport kept, partner cleared). The
     * saved profile itself is never rewritten.
     */
    fun psiphonPartnerSettings(node: Node): PsiphonSettings =
        Psiphon.settingsOf(node)
            .copy(mode = "alone", partnerId = "", partnerName = "")

    /** True when this node's own outbound already carries a detour. */
    fun hasImportedDetour(node: Node): Boolean {
        val wrapped =
            runCatching { JSONObject(node.outbound) }.getOrNull() ?: return false
        val own =
            wrapped.optJSONObject("_endpoint")
                ?: wrapped.optJSONObject("_out")
                ?: wrapped
        return own.optString("detour").isNotBlank()
    }

    /**
     * Translated-message key explaining why this chain cannot be
     * saved, or "" when valid. [partner] is the resolved partner
     * node (null when alone or not found), [selfIsAether] /
     * [selfAetherProtocol] describe an Aether config being saved.
     */
    fun error(
        chain: ChainSettings,
        selfId: String,
        partner: Node?,
        selfIsAether: Boolean = false,
        selfAetherProtocol: String = "",
    ): String {
        if (chain.mode !in MODES) return "Invalid chain direction"
        if (!chain.chained) return ""
        if (chain.partnerId.isBlank() || partner == null)
            return "Choose the other config for this chain"
        if (partner.id == selfId)
            return "A config cannot chain with itself"
        if (partner.kind in EXCLUDED_KINDS || isNative(partner))
            return "This config cannot be a chain hop"
        if (selfIsAether && Aether.isAether(partner))
            return "Aether cannot chain with another Aether profile. Use its Gool or MASQUE-in-MASQUE protocol for nested WARP hops."
        if (selfIsAether && chain.mode == "after" &&
            selfAetherProtocol in setOf("wg", "gool-classic")
        )
            return "Aether after another config needs a MASQUE-family protocol (MASQUE, Gool or MASQUE-in-MASQUE); WireGuard and classic Gool cannot dial through the first hop."
        if (chain.mode == "before" && hasImportedDetour(partner))
            return "The other config already has its own detour, so it cannot be the exit hop. Choose another config or remove its detour in JSON first."
        if (!selfIsAether && chain.mode == "before" && Aether.isAether(partner) &&
            Aether.settingsOf(partner).protocol in setOf("wg", "gool-classic")
        )
            return "Aether after another config needs a MASQUE-family protocol (MASQUE, Gool or MASQUE-in-MASQUE); WireGuard and classic Gool cannot dial through the first hop."
        return ""
    }

    /**
     * Attach [chain] to a generic node's stored wrapper (removed
     * when alone, so old profiles stay byte-identical). The chain
     * lives beside `_out`/`_endpoint`/`_deps`, never inside the
     * outbound the core reads.
     */
    fun withChain(node: Node, chain: ChainSettings): Node {
        val wrapped = JSONObject(node.outbound)
        if (chain.chained) wrapped.put("_chain", chain.json())
        else wrapped.remove("_chain")
        return node.copy(outbound = wrapped.toString())
    }

    /** True when either hop is a Tor profile (no delay test). */
    fun involvesTor(node: Node, partner: Node?): Boolean =
        Tor.isTor(node) || (partner != null && Tor.isTor(partner))

    /**
     * Resolve the child process a selected config needs. The
     * partner must already be resolved from the profile; a missing
     * partner for a chained config is the caller's error to raise.
     */
    fun plan(node: Node, partner: Node?): ChainPlan {
        if (Psiphon.isPsiphon(node)) {
            val s = Psiphon.settingsOf(node)
            return when (s.mode) {
                // Psiphon first hop (child SOCKS5), Tor/server exit.
                "alone", "server-after", "tor-after-psiphon" ->
                    ChainPlan(node, partner, ChainChild.PSIPHON)
                "aether-after", "psiphon-aether" ->
                    ChainPlan(node, partner, ChainChild.PSIPHON_AETHER)
                // psiphon-after / psiphon-after-tor: the core's own
                // psiphon outbound detours through the first hop.
                else -> ChainPlan(node, partner)
            }
        }
        if (Tor.isTor(node)) {
            val s = Tor.settingsOf(node)
            return when {
                s.mode == "tor-aether" ->
                    ChainPlan(node, partner, ChainChild.AETHER)
                // Aether exit after Tor (or after a legacy
                // server-after Tor chain): --upstream dial.
                (s.mode == "aether-after-tor" ||
                    s.mode == "server-after") && partner != null &&
                    Aether.isAether(partner) ->
                    ChainPlan(node, partner, ChainChild.AETHER, upstream = true)
                // Psiphon first hop (child SOCKS5), Tor exit.
                s.mode == "tor-after-psiphon" ||
                    (s.mode == "tor-after" && partner != null &&
                        Psiphon.isPsiphon(partner)) ->
                    ChainPlan(node, partner, ChainChild.PSIPHON)
                // psiphon-after-tor: core psiphon outbound detouring
                // through Tor, no child process.
                else -> ChainPlan(node, partner)
            }
        }
        if (Aether.isAether(node)) {
            val chain = of(node)
            if (!chain.chained || partner == null)
                return ChainPlan(node, null, ChainChild.AETHER)
            return when {
                Psiphon.isPsiphon(partner) ->
                    ChainPlan(node, partner, ChainChild.PSIPHON_AETHER)
                chain.mode == "after" ->
                    // Aether is the exit: it dials through the first
                    // hop with --upstream, so the core starts first.
                    ChainPlan(node, partner, ChainChild.AETHER, upstream = true)
                else -> ChainPlan(node, partner, ChainChild.AETHER)
            }
        }
        val chain = of(node)
        if (!chain.chained || partner == null) return ChainPlan(node, null)
        return when {
            chain.mode == "after" && Aether.isAether(partner) ->
                ChainPlan(node, partner, ChainChild.AETHER)
            chain.mode == "after" && Psiphon.isPsiphon(partner) ->
                ChainPlan(node, partner, ChainChild.PSIPHON)
            chain.mode == "before" && Aether.isAether(partner) ->
                ChainPlan(node, partner, ChainChild.AETHER, upstream = true)
            else -> ChainPlan(node, partner)
        }
    }
}
