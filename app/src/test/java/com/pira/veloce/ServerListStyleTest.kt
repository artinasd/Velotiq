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
}
