/**
 * Unit tests for per-app proxy clipboard export/import.
 */
package com.pira.veloce

import org.junit.Assert.*
import org.junit.Test

class PerAppClipboardTest {
    @Test
    fun exportMatchesV2rayNgFormat() {
        // Bypass (Exclude) exports "true", Only exports "false",
        // one package per line, sorted, never Veloce itself.
        assertEquals(
            "true\ncom.example.bank\norg.example.browser",
            PerAppClipboard.format(
                "except",
                setOf("org.example.browser", "com.example.bank", "com.pira.veloce"),
            ),
        )
        assertEquals(
            "false\ncom.example.bank",
            PerAppClipboard.format("only", setOf("com.example.bank")),
        )
        assertEquals(
            "all\ncom.example.bank",
            PerAppClipboard.format("all", setOf("com.example.bank")),
        )
    }

    @Test
    fun importReadsV2rayNgExport() {
        val bypass = PerAppClipboard.parse("true\ncom.example.bank\norg.example.browser\n")!!
        assertEquals("except", bypass.mode)
        assertEquals(setOf("com.example.bank", "org.example.browser"), bypass.packages)

        val only = PerAppClipboard.parse("false\r\ncom.example.bank")!!
        assertEquals("only", only.mode)
        assertEquals(setOf("com.example.bank"), only.packages)
    }

    @Test
    fun roundTripsEveryMode() {
        for (mode in listOf("all", "except", "only")) {
            val packages = setOf("com.example.bank", "org.example.browser")
            val back = PerAppClipboard.parse(PerAppClipboard.format(mode, packages))!!
            assertEquals(mode, back.mode)
            assertEquals(packages, back.packages)
        }
    }

    @Test
    fun importIsForgiving() {
        // No header, mixed separators, duplicates, junk and
        // Veloce itself are all handled.
        val plain =
            PerAppClipboard.parse(
                "com.example.bank, org.example.browser; com.example.bank\n" +
                    "not a package!! com.pira.veloce"
            )!!
        assertNull(plain.mode)
        assertEquals(setOf("com.example.bank", "org.example.browser"), plain.packages)

        val json = PerAppClipboard.parse("""["com.example.bank", "org.example.browser"]""")!!
        assertNull(json.mode)
        assertEquals(setOf("com.example.bank", "org.example.browser"), json.packages)
    }

    @Test
    fun importRejectsEmptyClipboard() {
        assertNull(PerAppClipboard.parse(""))
        assertNull(PerAppClipboard.parse("  \n hello world "))
    }
}
