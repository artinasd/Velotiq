/**
 * Shared chain picker for the manual, VPN-endpoint and Aether
 * forms: direction select box (Alone is the default) plus the
 * other-config picker. The partner list is every other saved
 * config — all protocols and endpoints plus Aether, Psiphon and
 * Tor profiles, including ones that carry their own chain (in
 * this chain such a partner runs alone as one hop, labelled in
 * the list; its saved chain is not changed). Blocked
 * combinations are explained in place instead of failing only
 * at save time.
 */
package com.pira.veloce

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val ChainModeLabels =
    listOf(
        "alone" to "Alone (default)",
        "after" to "This config after the other",
        "before" to "This config before the other",
    )

/**
 * Partner-picker label: name and kind, plus a visible note when
 * the partner carries its own saved chain — in this chain it
 * runs alone as one hop and its saved chain stays untouched.
 */
fun chainPartnerLabel(node: Node, lang: String): String =
    node.name + " · " + node.displayKind +
        if (Chain.isChained(node))
            " · " + tr(lang, "runs alone in this chain")
        else ""

/** Note shown under a picker whose chosen partner is chained. */
const val ChainPartnerAloneNote =
    "The other config has its own chain. In this chain it runs alone as one hop; its saved chain is not changed."

fun chainModeDesc(mode: String): String =
    when (mode) {
        "after" ->
            "Traffic goes through the other config first, then exits through this config."
        "before" ->
            "Traffic goes through this config first, then exits through the other config."
        else -> "This config connects on its own, with no second hop."
    }

/**
 * Chain direction + partner picker. [selfId] is the edited
 * config's id ("" when adding), [selfIsAether] /
 * [selfAetherProtocol] enable the Aether-specific blocked-combo
 * explanations.
 */
@Composable
fun ChainPick(
    chain: ChainSettings,
    profile: Profile,
    selfId: String,
    enabled: Boolean,
    selfIsAether: Boolean = false,
    selfAetherProtocol: String = "",
    change: (ChainSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PsiphonPick("Chain", chain.mode, ChainModeLabels, enabled) { mode ->
            change(
                if (mode == "alone") ChainSettings()
                else chain.copy(mode = mode)
            )
        }
        Text(
            tr(LocalLang.current, chainModeDesc(chain.mode)),
            color = Mist,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        if (chain.chained) {
            val partners = Chain.candidates(profile.nodes, selfId)
            if (partners.isEmpty())
                Text(
                    tr(
                        LocalLang.current,
                        "Add another config first, then chain this one with it.",
                    ),
                    color = Coral,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            else
                PsiphonPick(
                    "Other config",
                    chain.partnerId,
                    partners.map {
                        it.id to chainPartnerLabel(it, LocalLang.current)
                    },
                    enabled,
                ) { id ->
                    val partner = partners.find { it.id == id }
                    change(
                        chain.copy(
                            partnerId = id,
                            partnerName = partner?.name.orEmpty(),
                        )
                    )
                }
            val partner = profile.nodes.find { it.id == chain.partnerId }
            if (partner != null && Chain.isChained(partner))
                Text(
                    tr(LocalLang.current, ChainPartnerAloneNote),
                    color = Mist,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            val problem =
                if (chain.partnerId.isNotBlank())
                    Chain.error(
                        chain, selfId, partner,
                        selfIsAether = selfIsAether,
                        selfAetherProtocol = selfAetherProtocol,
                    )
                else ""
            if (problem.isNotEmpty())
                Text(
                    tr(LocalLang.current, problem),
                    color = Coral,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
        }
    }
}
