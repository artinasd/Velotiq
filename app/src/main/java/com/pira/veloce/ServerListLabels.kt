package com.pira.veloce

internal data class ServerRowLabel(val name: String, val detail: String, val canTest: Boolean)

/** Display text and capabilities prepared with the profile, off the UI thread. */
class ServerListLabels internal constructor(
    internal val rows: Map<Node, ServerRowLabel> = emptyMap(),
    internal val sourceNames: Map<String, String> = emptyMap(),
    internal val testableSources: Set<String> = emptySet(),
) {
    companion object {
        internal fun from(profile: Profile): ServerListLabels {
            val lang = profile.policy.language
            val rows = mutableMapOf<Node, ServerRowLabel>()
            val names = mutableMapOf<String, String>()
            val testable = mutableSetOf<String>()
            for (source in profile.sources) {
                names[source.id] = trMessage(lang, source.name)
                for (node in source.nodes) {
                    val row = rows.getOrPut(node) {
                        val detail = node.displayKind +
                            (if (node.port > 0) " · " + node.port else "") +
                            (if (node.plain && node.kind != "native") tr(lang, " · Plain") else "")
                        ServerRowLabel(
                            trMessage(lang, node.name),
                            trMessage(lang, detail),
                            !VpnProfiles.hasNoDelayTest(node),
                        )
                    }
                    if (row.canTest) testable += source.id
                }
            }
            return ServerListLabels(rows, names, testable)
        }
    }
}
