/**
 * Unit tests for which settings changes invalidate measured pings.
 */
package com.pira.veloce

import org.junit.Assert.*
import org.junit.Test

class PolicyDelayTest {
    @Test
    fun appearanceAndLanguageKeepMeasuredPings() {
        // Changing theme, accent, motion or language while
        // connected used to wipe the Home ping and leave it on
        // "Testing…" until it was tapped by hand.
        val base = Policy()
        assertTrue(base.delayConfigEquals(base.copy(theme = "light")))
        assertTrue(base.delayConfigEquals(base.copy(accent = 3)))
        assertTrue(base.delayConfigEquals(base.copy(motion = false)))
        assertTrue(base.delayConfigEquals(base.copy(language = "fa")))
        assertTrue(base.delayConfigEquals(base.copy(delayConcurrency = 5)))
    }

    @Test
    fun delaySettingsInvalidateMeasuredPings() {
        val base = Policy()
        assertFalse(
            base.delayConfigEquals(base.copy(probeUrl = "http://example.com/"))
        )
        assertFalse(base.delayConfigEquals(base.copy(warmDelay = false)))
        assertFalse(base.delayConfigEquals(base.copy(probeTimeout = 3)))
        assertFalse(base.delayConfigEquals(base.copy(testType = "tcp")))
    }
}
