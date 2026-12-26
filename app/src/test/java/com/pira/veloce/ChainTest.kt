/**
 * Unit tests for universal two-hop chaining (1.0.61): storage,
 * partner rules, blocked combinations, config materialisation
 * and the always-emitted routing rule list.
 */
package com.pira.veloce

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChainTest {
    private fun generic(id: String, kind: String = "vless"): Node =
        Node(
            id, id, kind, "example.com", 443,
            JSONObject()
                .put(
                    "_out",
                    JSONObject()
                        .put("type", kind)
                        .put("tag", id)
                        .put("server", "example.com")
                        .put("server_port", 443),
                )
                .toString(),
        )

    private fun outbounds(config: String): List<JSONObject> {
        val arr = JSONObject(config).getJSONArray("outbounds")
        return List(arr.length()) { arr.getJSONObject(it) }
    }

    @Test
    fun absentChainIsAloneAndAloneStaysUnstored() {
        val node = generic("a")
        assertEquals("alone", Chain.of(node).mode)
        assertTrue(Chain.isAlone(node))
        val chained =
            Chain.withChain(node, ChainSettings("after", "b", "B"))
        assertEquals("after", Chain.of(chained).mode)
        assertEquals("b", Chain.of(chained).partnerId)
        val back = Chain.withChain(chained, ChainSettings())
        assertFalse(JSONObject(back.outbound).has("_chain"))
    }

    @Test
    fun candidatesExcludeSelfNativeAndChained() {
        val self = generic("self")
        val plain = generic("plain")
        val aether = Aether.node("A", AetherSettings(), "aether-1")
        val psiphon = Psiphon.node("P", PsiphonSettings(), "psiphon-1")
        val tor = Tor.node("T", TorSettings(), "tor-1")
        val chained =
            Chain.withChain(generic("chained"), ChainSettings("after", "plain"))
        val native =
            Node(
                "native-1", "N", "native", "", 0,
                JSONObject().put("_config", JSONObject()).toString(),
            )
        val selector = generic("sel", "selector")
        val ids =
            Chain.candidates(
                listOf(self, plain, aether, psiphon, tor, chained, native, selector),
                "self",
            ).map { it.id }
        assertEquals(listOf("plain", "aether-1", "psiphon-1", "tor-1"), ids)
    }

    @Test
    fun blockedCombinationsAreExplained() {
        val plain = generic("plain")
        val aether = Aether.node("A", AetherSettings(), "aether-1")
        val wgAether =
            Aether.node("W", AetherSettings(protocol = "wg"), "aether-wg")
        // Partner must be alone.
        val chainedPartner =
            Chain.withChain(generic("c"), ChainSettings("before", "plain"))
        assertTrue(
            Chain.error(ChainSettings("after", "c"), "x", chainedPartner)
                .isNotEmpty()
        )
        // Aether with Aether is blocked.
        assertTrue(
            Chain.error(
                ChainSettings("after", "aether-1"), "me", aether,
                selfIsAether = true, selfAetherProtocol = "masque",
            ).isNotEmpty()
        )
        // Aether exit with WireGuard protocol is blocked both ways.
        assertTrue(
            Chain.error(
                ChainSettings("after", "plain"), "me", plain,
                selfIsAether = true, selfAetherProtocol = "wg",
            ).isNotEmpty()
        )
        assertTrue(
            Chain.error(ChainSettings("before", "aether-wg"), "x", wgAether)
                .isNotEmpty()
        )
        // MASQUE-family Aether exit and plain chains are fine.
        assertEquals(
            "",
            Chain.error(
                ChainSettings("after", "plain"), "me", plain,
                selfIsAether = true, selfAetherProtocol = "masque",
            ),
        )
        assertEquals("", Chain.error(ChainSettings("after", "plain"), "x", plain))
        assertEquals("", Chain.error(ChainSettings(), "x", null))
    }

    @Test
    fun genericAfterGenericDetoursAndChainStaysOutOfCoreJson() {
        val partner = generic("partner")
        val node =
            Chain.withChain(generic("node"), ChainSettings("after", "partner"))
        val config = Core.configContent(node, listOf(node, partner))
        assertFalse(config.contains("_chain"))
        val byTag = outbounds(config).associateBy { it.getString("tag") }
        assertEquals("partner", byTag.getValue("node").getString("detour"))
        assertEquals(
            "node",
            byTag.getValue("select").getString("default"),
        )
    }

    @Test
    fun genericBeforeGenericSelectorIsTheExit() {
        val partner = generic("partner")
        val node =
            Chain.withChain(generic("node"), ChainSettings("before", "partner"))
        val config = Core.configContent(node, listOf(node, partner))
        val byTag = outbounds(config).associateBy { it.getString("tag") }
        assertEquals("node-hop", byTag.getValue("partner").getString("detour"))
        assertEquals("selector", byTag.getValue("node").getString("type"))
        assertEquals(
            "partner",
            byTag.getValue("node").getJSONArray("outbounds").getString(0),
        )
    }

    @Test
    fun genericAfterTorAndBeforePsiphonMaterialise() {
        val tor = Tor.node("T", TorSettings(), "tor-1")
        val afterTor =
            Chain.withChain(generic("node"), ChainSettings("after", "tor-1"))
        val byTag =
            outbounds(Core.configContent(afterTor, listOf(afterTor, tor)))
                .associateBy { it.getString("tag") }
        assertEquals("tor", byTag.getValue("tor-1").getString("type"))
        assertEquals("tor-1", byTag.getValue("node").getString("detour"))

        val psiphon = Psiphon.node("P", PsiphonSettings(), "psiphon-1")
        val beforePsiphon =
            Chain.withChain(
                generic("node"), ChainSettings("before", "psiphon-1")
            )
        val byTag2 =
            outbounds(
                Core.configContent(beforePsiphon, listOf(beforePsiphon, psiphon))
            ).associateBy { it.getString("tag") }
        assertEquals("psiphon", byTag2.getValue("psiphon-1").getString("type"))
        assertEquals("node-hop", byTag2.getValue("psiphon-1").getString("detour"))
    }

    @Test
    fun aetherExitAfterServerUsesUpstreamInbound() {
        val partner = generic("partner")
        val aether =
            Aether.node(
                "A",
                AetherSettings(
                    chainMode = "after",
                    chainPartnerId = "partner",
                ),
                "aether-1",
            )
        val config =
            Core.configContent(
                aether, listOf(aether, partner),
                aetherPort = 19001, upstreamPort = 19002,
            )
        val root = JSONObject(config)
        val inbound = root.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("socks", inbound.getString("type"))
        assertEquals(19002, inbound.getInt("listen_port"))
        assertEquals("partner", inbound.getString("detour"))
        val byTag = outbounds(config).associateBy { it.getString("tag") }
        assertEquals(19001, byTag.getValue("aether-1").getInt("server_port"))
        // The child dials through the first hop.
        val args = AetherSettings().args(19001, "aether.toml", 19002)
        assertTrue(args.contains("--upstream"))
        assertTrue(args.contains("socks5://127.0.0.1:19002"))
    }

    @Test
    fun aetherBeforeServerSelectorIsTheExit() {
        val partner = generic("partner")
        val aether =
            Aether.node(
                "A",
                AetherSettings(
                    chainMode = "before",
                    chainPartnerId = "partner",
                ),
                "aether-1",
            )
        val config =
            Core.configContent(aether, listOf(aether, partner), aetherPort = 19003)
        val byTag = outbounds(config).associateBy { it.getString("tag") }
        assertEquals(
            "aether-1-hop",
            byTag.getValue("partner").getString("detour"),
        )
        assertEquals("selector", byTag.getValue("aether-1").getString("type"))
    }

    @Test
    fun planChildSelection() {
        val plain = generic("plain")
        val aether = Aether.node("A", AetherSettings(), "aether-1")
        val psiphon = Psiphon.node("P", PsiphonSettings(), "psiphon-1")
        val afterAether =
            Chain.withChain(generic("n"), ChainSettings("after", "aether-1"))
        assertEquals(
            ChainChild.AETHER, Chain.plan(afterAether, aether).child
        )
        val beforeAether =
            Chain.withChain(generic("n"), ChainSettings("before", "aether-1"))
        assertTrue(Chain.plan(beforeAether, aether).upstream)
        val afterPsiphon =
            Chain.withChain(generic("n"), ChainSettings("after", "psiphon-1"))
        assertEquals(
            ChainChild.PSIPHON, Chain.plan(afterPsiphon, psiphon).child
        )
        val plainChain =
            Chain.withChain(generic("n"), ChainSettings("after", "plain"))
        assertEquals(ChainChild.NONE, Chain.plan(plainChain, plain).child)
        assertEquals(
            ChainChild.AETHER, Chain.plan(aether, null).child
        )
    }

    @Test
    fun aetherSettingsChainRoundTrip() {
        val s =
            AetherSettings(
                chainMode = "before",
                chainPartnerId = "p1",
                chainPartnerName = "Partner",
            )
        val read = AetherSettings.read(JSONObject().put("aether", s.json()))
        assertEquals("before", read.chainMode)
        assertEquals("p1", read.chainPartnerId)
        // Old profiles without chain fields read as alone.
        val old =
            AetherSettings.read(
                JSONObject().put("aether", JSONObject().put("protocol", "masque"))
            )
        assertEquals("alone", old.chainMode)
        assertEquals("", Aether.error(old))
    }

    @Test
    fun routeRuleAlwaysEmittedEvenWhenEmpty() {
        for (tun in listOf(true, false)) {
            val settings = JSONObject(Core.settingsJson(Policy(), tun = tun))
            assertTrue("tun=$tun", settings.has("route-rule"))
            assertEquals(
                0,
                settings.getJSONObject("route-rule")
                    .getJSONArray("rules").length(),
            )
        }
        // Region routing still emits its rule in the tunnel settings.
        val region =
            JSONObject(
                Core.settingsJson(
                    Policy(regionRoutingMode = "auto", region = "ir"),
                    tun = true,
                )
            )
        assertEquals(
            1,
            region.getJSONObject("route-rule").getJSONArray("rules").length(),
        )
        // ...but never in the delay-test core settings.
        val test =
            JSONObject(
                Core.settingsJson(
                    Policy(regionRoutingMode = "auto", region = "ir"),
                    tun = false, mixed = true,
                )
            )
        assertEquals(
            0,
            test.getJSONObject("route-rule").getJSONArray("rules").length(),
        )
    }
}
