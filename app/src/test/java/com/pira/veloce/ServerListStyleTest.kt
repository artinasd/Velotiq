package com.pira.veloce

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerListStyleTest {
    @Test
    fun findsPersianRunsWithoutCapturingEmojiOrLatin() {
        val text = "اشتراک ویژه 🏅 | کانال آرتیک: @ArtiqVPN"
        val runs = findServerTextRuns(text)
        val persianTexts =
            runs.filter { it.kind == ServerTextRunKind.PERSIAN_ARABIC }
                .map { text.substring(it.start, it.end) }

        assertEquals(listOf("اشتراک ویژه", "کانال آرتیک"), persianTexts)
        assertTrue(runs.none { it.kind == ServerTextRunKind.FLAG })
    }

    @Test
    fun findsFlagPairsBeforeLatinNames() {
        listOf("🇩🇪 Germany" to "🇩🇪", "🇫🇷 France" to "🇫🇷", "🇺🇸 USA" to "🇺🇸").forEach { (text, flag) ->
            val runs = findServerTextRuns(text)
            assertEquals(1, runs.size)
            assertEquals(ServerTextRunKind.FLAG, runs.first().kind)
            assertEquals(flag, text.substring(runs.first().start, runs.first().end))
        }
    }

    @Test
    fun leavesPureLatinCjkAndCyrillicUntouched() {
        assertTrue(findServerTextRuns("CDN - Germany 1").isEmpty())
        assertTrue(findServerTextRuns("東京サーバー · Москва").isEmpty())
        assertTrue(findServerTextRuns("ArtiqVPN | UL").isEmpty())
    }

    @Test
    fun keepsZwnjInsidePersianRun() {
        val text = "می\u200Cشود سریع"
        val runs = findServerTextRuns(text)
        assertEquals(1, runs.size)
        assertEquals(ServerTextRunKind.PERSIAN_ARABIC, runs.first().kind)
        assertEquals(text, text.substring(runs.first().start, runs.first().end))
    }

    @Test
    fun findSeparatorIndicesFindsMiddleDotsAndReturnsEmptyWhenAbsent() {
        assertTrue(findSeparatorIndices("VLESS").isEmpty())
        assertEquals(listOf(6), findSeparatorIndices("VLESS · 443"))
        assertEquals(listOf(6, 12), findSeparatorIndices("VLESS · 443 · Plain"))
    }

    @Test
    fun serverListLabelsPrecomputesNameRunsSeparatorIndicesAndSourceRuns() {
        val persianNode = Node(
            id = "n1",
            name = "اشتراک ویژه 🏅",
            kind = "vless",
            server = "example.com",
            port = 80,
            outbound = """{"_out":{"tag":"n1","type":"vless"}}""",
        )
        val flagNode = Node(
            id = "n2",
            name = "🇩🇪 Germany",
            kind = "vless",
            server = "de.example.com",
            port = 443,
            outbound = """{"_out":{"tag":"n2","type":"vless","tls":{"enabled":true}}}""",
        )
        val latinNode = Node(
            id = "n3",
            name = "CDN - Frankfurt",
            kind = "trojan",
            server = "fr.example.com",
            port = 443,
            outbound = """{"_out":{"tag":"n3","type":"trojan","tls":{"enabled":true}}}""",
        )
        val source = Source(
            id = "s1",
            name = "🇩🇪 ArtiqVPN",
            url = "https://example.com/sub",
            updated = 1L,
            nodes = listOf(persianNode, flagNode, latinNode),
        )
        val labels = ServerListLabels.from(Profile(sources = listOf(source)))

        assertEquals(listOf(ServerTextRunKind.FLAG), labels.sourceNameRuns["s1"]?.map { it.kind })
        assertEquals(
            listOf(ServerTextRunKind.PERSIAN_ARABIC),
            labels.rows.getValue(persianNode).nameRuns.map { it.kind },
        )
        assertEquals(
            listOf(ServerTextRunKind.FLAG),
            labels.rows.getValue(flagNode).nameRuns.map { it.kind },
        )
        assertTrue(labels.rows.getValue(latinNode).nameRuns.isEmpty())
        assertEquals(
            findSeparatorIndices(labels.rows.getValue(persianNode).detail),
            labels.rows.getValue(persianNode).detailSeparators,
        )
        assertTrue(labels.rows.getValue(persianNode).detailSeparators.size >= 2)
        assertEquals(1, labels.rows.getValue(flagNode).detailSeparators.size)
    }
}
