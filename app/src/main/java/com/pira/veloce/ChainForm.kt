/**
 * Shared chain picker for the manual, VPN-endpoint and Aether
 * forms: direction select box (Alone is the default) plus the
 * other-config picker. The partner list is every other saved
 * config that runs alone — all protocols and endpoints plus
 * Aether, Psiphon and Tor profiles. Blocked combinations are
 * explained in place instead of failing only at save time.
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
                        "Add another config first, then chain this one with it. The other config must run alone.",
                    ),
                    color = Coral,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            else
                PsiphonPick(
                    "Other config",
                    chain.partnerId,
                    partners.map { it.id to (it.name + " · " + it.displayKind) },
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
