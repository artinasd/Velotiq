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

    private fun statusLayoutAt(
        widthDp: Int,
        statusWidthDp: Int,
        toggleWidthDp: Int,
        statusHeightDp: Int = 18,
        toggleHeightDp: Int = 48,
    ): HomeStatusBarPlacement =
        computeHomeStatusBarLayout(
            maxWidthPx = widthDp,
            compactBreakpointPx = 350,
            normalPadPx = 20,
            compactPadPx = 12,
            normalGapPx = 12,
            compactGapPx = 8,
            verticalGapPx = 2,
            statusWidthPx = statusWidthDp,
            statusHeightPx = statusHeightDp,
            toggleWidthPx = toggleWidthDp,
            toggleHeightPx = toggleHeightDp,
        )

    @Test
    fun statusBarPlacesStatusAndBothControlsOnOneRowWhenSpacePermits() {
        val p = statusLayoutAt(widthDp = 393, statusWidthDp = 110, toggleWidthDp = 226)
        assertFalse(p.wrapped)
        assertEquals(20, p.horizontalPadPx)
        assertEquals(48, p.heightPx)
        assertTrue(p.statusX + 110 + 12 <= p.toggleX)
        assertTrue(p.toggleX + 226 <= 393 - 20)
        assertEquals(15, p.statusY)
        assertEquals(0, p.toggleY)
    }

    @Test
    fun statusBarWrapsCleanlyAt350Dp320DpAndLargeTextWithoutOverlap() {
        // 350dp compact breakpoint uses 12dp pad and 8dp gap (contentWidth = 326dp).
        val on350Single = statusLayoutAt(widthDp = 350, statusWidthDp = 96, toggleWidthDp = 220)
        assertFalse(on350Single.wrapped)
        assertEquals(12, on350Single.horizontalPadPx)
        assertTrue(on350Single.statusX + 96 + 8 <= on350Single.toggleX)

        // The wider control group goes below the status on narrow screens.
        val cases = listOf(
            Triple(350, 110, 226),
            Triple(320, 110, 226),
            Triple(320, 210, 242),
            Triple(393, 210, 242),
        )
        cases.forEach { (w, statusW, toggleW) ->
            val p = statusLayoutAt(widthDp = w, statusWidthDp = statusW, toggleWidthDp = toggleW, statusHeightDp = 24, toggleHeightDp = 48)
            assertTrue("expected wrap at ${w}dp for status=$statusW toggle=$toggleW", p.wrapped)
            assertEquals(0, p.statusY)
            assertEquals(26, p.toggleY)
            assertEquals(74, p.heightPx)
            val pad = if (w <= 350) 12 else 20
            assertTrue("status left bound", p.statusX >= pad)
            assertTrue("status right bound", p.statusX + statusW <= w - pad)
            assertTrue("toggle left bound", p.toggleX >= pad)
            assertTrue("toggle right bound", p.toggleX + toggleW <= w - pad)
        }
    }

    @Test
    fun statusBarLeavesRoomForBothRowsOfControlsAtLargeFontSizes() {
        val p = statusLayoutAt(
            widthDp = 320,
            statusWidthDp = 210,
            toggleWidthDp = 296,
            statusHeightDp = 24,
            toggleHeightDp = 96,
        )
        assertTrue(p.wrapped)
        assertEquals(26, p.toggleY)
        assertEquals(122, p.heightPx)
    }

    @Test
    fun serverLockTogglePaletteMeetsContrastInBothStatesAndThemes() {
        lightAccents.forEachIndexed { idx, accent ->
            val p = homeServerLockPaletteFor(isDark = false, accent = accent)
            assertTrue("light accent $idx ON contrast", contrastRatio(p.onContent, p.onFill) >= 4.5)
            assertTrue("light accent $idx OFF contrast", contrastRatio(p.offContent, p.offFill) >= 4.5)
        }
        swatches.forEachIndexed { idx, accent ->
            val p = homeServerLockPaletteFor(isDark = true, accent = accent)
            assertTrue("dark accent $idx ON contrast", contrastRatio(p.onContent, p.onFill) >= 4.5)
            assertTrue("dark accent $idx OFF contrast", contrastRatio(p.offContent, p.offFill) >= 4.5)
        }
    }

    @Test
    fun dimmedMultipliesExistingAlphaInsteadOfBrighteningTranslucentGlass() {
        val glassQrFill = Color(0x1fffffff)
        val glassPlusFill = Color(0x26ffffff)
        val glassBorder = Color(0x3dffffff)
        val opaqueFill = Color(0xffe8efff)

        assertTrue("translucent QR fill must dim, not brighten", glassQrFill.dimmed(0.55f).alpha < glassQrFill.alpha)
        assertTrue("translucent + fill must dim, not brighten", glassPlusFill.dimmed(0.55f).alpha < glassPlusFill.alpha)
        assertTrue("translucent border must dim, not brighten", glassBorder.dimmed(0.55f).alpha < glassBorder.alpha)
        assertEquals(glassQrFill.alpha * 0.55f, glassQrFill.dimmed(0.55f).alpha, 0.001f)
        assertEquals(0.55f, opaqueFill.dimmed(0.55f).alpha, 0.001f)
    }

    @Test
    fun heroWaveRibbonsStayInsidePortalBoundsAndFlowContinuouslyWithoutJumps() {
        assertTrue(HERO_WAVE_SPECS.any { it.direction > 0f })
        assertTrue(HERO_WAVE_SPECS.any { it.direction < 0f })
        assertEquals(0.28f, heroWaveEnvelope(0f), 0.0001f)
        assertEquals(1f, heroWaveEnvelope(0.5f), 0.0001f)
        assertEquals(0.28f, heroWaveEnvelope(1f), 0.0001f)

        val portalH = HomeDialMetrics.PORTAL_DP
        val centerY = portalH * 0.5f
        val baseAmp = portalH * 0.255f
        val sampleUs = listOf(0f, 0.15f, 0.35f, 0.5f, 0.65f, 0.85f, 1f)
        val dt = 0.02

        HERO_WAVE_SPECS.forEachIndexed { idx, spec ->
            var maxFrameJump = 0f
            var moved = false
            for (u in sampleUs) {
                var prevY = evaluateHeroWaveY(u, 0.0, centerY, baseAmp, spec)
                val initialY = prevY
                var step = 1
                while (step <= 1500) { // 30 seconds covers multiple full period wraps of both ribbons
                    val t = step * dt
                    val y = evaluateHeroWaveY(u, t, centerY, baseAmp, spec)
                    assertTrue("strand $idx clipped top at u=$u t=$t: y=$y", y >= 16f)
                    assertTrue("strand $idx clipped bottom at u=$u t=$t: y=$y", y <= portalH - 16f)
                    val delta = kotlin.math.abs(y - prevY)
                    if (delta > maxFrameJump) maxFrameJump = delta
                    if (kotlin.math.abs(y - initialY) > 5f) moved = true
                    prevY = y
                    step++
                }
            }
            assertTrue("strand $idx should animate smoothly over time", moved)
            assertTrue(
                "strand $idx had a discontinuous jump across period wrap: maxFrameJump=$maxFrameJump",
                maxFrameJump < 2.5f,
            )
        }
    }
}
