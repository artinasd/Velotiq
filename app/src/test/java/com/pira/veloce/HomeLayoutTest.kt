package com.pira.veloce

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private fun relativeLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun layoutAt(widthDp: Int, brandWidthDp: Int, brandHeightDp: Int = 48): HomeTopBarPlacement =
        computeHomeTopBarLayout(
            maxWidthPx = widthDp,
            compactBreakpointPx = 350,
            normalPadPx = 20,
            compactPadPx = 12,
            normalGapPx = 5,
            compactGapPx = 2,
            verticalGapPx = 2,
            brandWidthPx = brandWidthDp,
            brandHeightPx = brandHeightDp,
            actionsWidthPx = 4 * 48,
            actionsHeightPx = 48,
        )

    @Test
    fun referenceWidthStaysSingleRowAcrossNormalAndLargeFontScales() {
        // Measured brand widths from Exo2-Bold + Rajdhani-SemiBold: 102dp (1.0x), 120dp (1.3x), 133dp (1.5x), 148dp (1.75x)
        listOf(102, 120, 133, 148).forEach { brandW ->
            val p = layoutAt(widthDp = 393, brandWidthDp = brandW)
            assertFalse("expected single row at 393dp for brandW=$brandW", p.wrapped)
            assertEquals(20, p.horizontalPadPx)
            assertEquals(20, p.brandX)
            assertEquals(393 - 20 - 192, p.actionsX)
            assertTrue("brand and actions must not overlap", p.brandX + brandW + 5 <= p.actionsX)
        }
    }

    @Test
    fun referenceWidthWrapsCleanlyAtDoubleFontScale() {
        val brandW = 164 // 2.0x font scale
        val p = layoutAt(widthDp = 393, brandWidthDp = brandW, brandHeightDp = 92)
        assertTrue(p.wrapped)
        assertEquals(20, p.horizontalPadPx)
        assertEquals(20, p.brandX)
        assertEquals(0, p.brandY)
        assertEquals(393 - 20 - 192, p.actionsX)
        assertEquals(94, p.actionsY)
        assertEquals(142, p.heightPx)
    }

    @Test
    fun compactWidthUsesReducedPaddingAndWrapsBeforeClippingByline() {
        val atOneX = layoutAt(widthDp = 320, brandWidthDp = 102)
        assertFalse(atOneX.wrapped)
        assertEquals(12, atOneX.horizontalPadPx)
        assertEquals(12, atOneX.brandX)
        assertEquals(320 - 12 - 192, atOneX.actionsX)
        assertTrue(atOneX.brandX + 102 + 2 <= atOneX.actionsX)

        listOf(103, 120, 133, 164).forEach { brandW ->
            val p = layoutAt(widthDp = 320, brandWidthDp = brandW)
            assertTrue("expected wrap at 320dp for brandW=$brandW", p.wrapped)
            assertEquals(12, p.horizontalPadPx)
            assertEquals(12, p.brandX)
            assertEquals(0, p.brandY)
            assertEquals(320 - 12 - 192, p.actionsX)
            assertEquals(50, p.actionsY)
            assertEquals(98, p.heightPx)
            assertTrue("wrapped brand must fit within compact content width", brandW <= 320 - 24)
        }
    }

    @Test
    fun dialMetricsKeepEnlargedFaceInsidePortalAndRingsOrdered() {
        assertEquals(176f, HomeDialMetrics.PORTAL_DP, 0f)
        assertEquals(104f, HomeDialMetrics.FACE_DIAMETER_DP, 0f)
        assertEquals(52f, HomeDialMetrics.FACE_RADIUS_DP, 0f)
        assertEquals(HomeDialMetrics.FACE_DIAMETER_DP, HomeDialMetrics.FACE_RADIUS_DP * 2f, 0f)

        val innerBevel = HomeDialMetrics.FACE_RADIUS_DP - HomeDialMetrics.INNER_BEVEL_INSET_DP
        val ring0 = HomeDialMetrics.RING_RADII_DP[0]
        val ring1 = HomeDialMetrics.RING_RADII_DP[1]
        val ring2 = HomeDialMetrics.RING_RADII_DP[2]
        assertTrue(innerBevel < HomeDialMetrics.FACE_RADIUS_DP)
        assertTrue(HomeDialMetrics.FACE_RADIUS_DP < HomeDialMetrics.ARC_RADIUS_DP)
        assertTrue(HomeDialMetrics.ARC_RADIUS_DP < ring0)
        assertTrue(ring0 < HomeDialMetrics.TICK_INNER_DP)
        assertTrue(HomeDialMetrics.TICK_INNER_DP < HomeDialMetrics.TICK_MINOR_OUTER_DP)
        assertTrue(HomeDialMetrics.TICK_MINOR_OUTER_DP < HomeDialMetrics.TICK_MAJOR_OUTER_DP)
        assertTrue(HomeDialMetrics.TICK_MAJOR_OUTER_DP < ring1)
        assertTrue(ring1 < ring2)
        assertTrue(ring2 < HomeDialMetrics.PORTAL_DP / 2f)
    }

    @Test
    fun lightDefaultPaletteMatchesMockupAndBothThemesMeetContrast() {
        val light = homeHeaderPaletteFor(isDark = false, accent = lightAccents[DEFAULT_ACCENT])
        assertEquals(Color(0xff526179), light.bylineWord)
        assertEquals(Color(0xff435578), light.bylineBrand)
        assertEquals(Color(0xffe2ebff), light.plusFill)
        assertEquals(Color(0xffd3e0fa), light.plusBorder)
        assertEquals(Color(0xffe8efff), light.qrFill)
        assertEquals(Color(0xffd9e4fa), light.qrBorder)
        assertEquals(Color(0xff1d4ed8), light.importGlyph)
        assertEquals(Color(0xff4f586c), light.mutedGlyph)

        val lightBg = Color(0xffeef2fa)
        assertTrue(contrastRatio(light.bylineWord, lightBg) >= 4.5)
        assertTrue(contrastRatio(light.bylineBrand, lightBg) >= 4.5)
        assertTrue(contrastRatio(light.mutedGlyph, lightBg) >= 4.5)
        assertTrue(contrastRatio(light.importGlyph, light.plusFill) >= 4.5)
        assertTrue(contrastRatio(light.importGlyph, light.qrFill) >= 4.5)

        val dark = homeHeaderPaletteFor(isDark = true, accent = swatches[DEFAULT_ACCENT])
        val darkBg = Color(0xff101426)
        assertTrue(contrastRatio(dark.bylineWord, darkBg) >= 4.5)
        assertTrue(contrastRatio(dark.bylineBrand, darkBg) >= 4.5)
        assertTrue(contrastRatio(dark.mutedGlyph, darkBg) >= 4.5)
        assertTrue(contrastRatio(dark.importGlyph, dark.plusFill) >= 4.5)
        assertTrue(contrastRatio(dark.importGlyph, dark.qrFill) >= 4.5)
    }
}
