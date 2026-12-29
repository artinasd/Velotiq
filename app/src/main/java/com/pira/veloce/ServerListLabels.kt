package com.pira.veloce

import androidx.compose.runtime.Immutable

internal fun findSeparatorIndices(text: String): List<Int> {
    var idx = text.indexOf('·')
    if (idx < 0) return emptyList()
    val indices = mutableListOf<Int>()
    while (idx >= 0) {
        indices += idx
        idx = text.indexOf('·', idx + 1)
    }
    return indices
}

@Immutable
internal data class ServerRowLabel(
    val name: String,
    val detail: String,
    val canTest: Boolean,
    val nameRuns: List<ServerTextRun> = findServerTextRuns(name),
    val detailSeparators: List<Int> = findSeparatorIndices(detail),
)

/** Display text and capabilities prepared with the profile, off the UI thread. */
class ServerListLabels internal constructor(
    internal val rows: Map<Node, ServerRowLabel> = emptyMap(),
    internal val sourceNames: Map<String, String> = emptyMap(),
    internal val testableSources: Set<String> = emptySet(),
    internal val sourceNameRuns: Map<String, List<ServerTextRun>> = emptyMap(),
) {
    companion object {
        internal fun from(profile: Profile): ServerListLabels {
            val lang = profile.policy.language
            val rows = mutableMapOf<Node, ServerRowLabel>()
            val names = mutableMapOf<String, String>()
            val sourceRuns = mutableMapOf<String, List<ServerTextRun>>()
            val testable = mutableSetOf<String>()
            for (source in profile.sources) {
                val displaySourceName = trMessage(lang, source.name)
                names[source.id] = displaySourceName
                sourceRuns[source.id] = findServerTextRuns(displaySourceName)
                for (node in source.nodes) {
                    val row = rows.getOrPut(node) {
                        val detail = node.displayKind +
                            (if (node.port > 0) " · " + node.port else "") +
                            (if (node.plain && node.kind != "native") tr(lang, " · Plain") else "")
                        val displayName = trMessage(lang, node.name)
                        val displayDetail = trMessage(lang, detail)
                        ServerRowLabel(
                            name = displayName,
                            detail = displayDetail,
                            canTest = !VpnProfiles.hasNoDelayTest(node),
                            nameRuns = findServerTextRuns(displayName),
                            detailSeparators = findSeparatorIndices(displayDetail),
                        )
                    }
                    if (row.canTest) testable += source.id
                }
            }
            return ServerListLabels(rows, names, testable, sourceRuns)
        }
    }
}
