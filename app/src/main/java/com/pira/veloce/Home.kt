/**
 * Home dashboard: connection control, status, timer and delay.
 */
package com.pira.veloce

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Fonts scoped exclusively to the Home brand lockup ("Arq" / "by ArtiqVPN"). */
private val HomeBrandTitleFont = FontFamily(Font(R.font.exo2_bold, FontWeight.Bold))
private val HomeBrandBylineFont = FontFamily(Font(R.font.rajdhani_semibold, FontWeight.SemiBold))

private val HomeBrandLineHeightStyle =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    )

/** Colors used only by the Home brand byline and toolbar. */
internal data class HomeHeaderPalette(
    val bylineWord: Color,
    val bylineBrand: Color,
    val plusFill: Color,
    val plusBorder: Color,
    val qrFill: Color,
    val qrBorder: Color,
    val importGlyph: Color,
    val mutedGlyph: Color,
)

internal fun homeHeaderPaletteFor(isDark: Boolean, accent: Color): HomeHeaderPalette {
    val isDefaultLightBlue = !isDark && accent == lightAccents[DEFAULT_ACCENT]
    val darkPanel = Color(0xff141826)
    val darkLine = Color(0xff2a3043)
    val lightPanel = Color(0xffffffff)
    val lightLine = Color(0xffd8deeb)
    val panel = if (isDark) darkPanel else lightPanel
    val line = if (isDark) darkLine else lightLine
    val mist = if (isDark) Color(0xffabb2c8) else Color(0xff4f586c)
    return when {
        isDefaultLightBlue ->
            HomeHeaderPalette(
                bylineWord = Color(0xff526179),
                bylineBrand = Color(0xff435578),
                plusFill = Color(0xffe2ebff),
                plusBorder = Color(0xffd3e0fa),
                qrFill = Color(0xffe8efff),
                qrBorder = Color(0xffd9e4fa),
                importGlyph = accent,
                mutedGlyph = mist,
            )
        !isDark ->
            HomeHeaderPalette(
                bylineWord = Color(0xff526179),
                bylineBrand = Color(0xff435578),
                plusFill = accent.copy(alpha = 0.13f).compositeOver(panel),
                plusBorder = accent.copy(alpha = 0.24f).compositeOver(line),
                qrFill = accent.copy(alpha = 0.09f).compositeOver(panel),
                qrBorder = accent.copy(alpha = 0.18f).compositeOver(line),
                importGlyph = accent,
                mutedGlyph = mist,
            )
        else ->
            HomeHeaderPalette(
                bylineWord = Color(0xff929db5),
                bylineBrand = Color(0xffb8c4dc),
                plusFill = accent.copy(alpha = 0.18f).compositeOver(panel),
                plusBorder = accent.copy(alpha = 0.28f).compositeOver(line),
                qrFill = accent.copy(alpha = 0.13f).compositeOver(panel),
                qrBorder = accent.copy(alpha = 0.22f).compositeOver(line),
                importGlyph = accent,
                mutedGlyph = mist,
            )
    }
}

/** Placement computed for the responsive Home header (single-row or wrapped). */
internal data class HomeTopBarPlacement(
    val widthPx: Int,
    val heightPx: Int,
    val wrapped: Boolean,
    val horizontalPadPx: Int,
    val brandX: Int,
    val brandY: Int,
    val actionsX: Int,
    val actionsY: Int,
)

internal fun computeHomeTopBarLayout(
    maxWidthPx: Int,
    compactBreakpointPx: Int,
    normalPadPx: Int,
    compactPadPx: Int,
    normalGapPx: Int,
    compactGapPx: Int,
    verticalGapPx: Int,
    brandWidthPx: Int,
    brandHeightPx: Int,
    actionsWidthPx: Int,
    actionsHeightPx: Int,
): HomeTopBarPlacement {
    val compact = maxWidthPx <= compactBreakpointPx
    val pad = if (compact) compactPadPx else normalPadPx
    val minGap = if (compact) compactGapPx else normalGapPx
    val contentWidth = (maxWidthPx - pad * 2).coerceAtLeast(0)
    val singleRow = brandWidthPx + minGap + actionsWidthPx <= contentWidth
    return if (singleRow) {
        val height = max(brandHeightPx, actionsHeightPx)
        HomeTopBarPlacement(
            widthPx = maxWidthPx,
            heightPx = height,
            wrapped = false,
            horizontalPadPx = pad,
            brandX = pad,
            brandY = (height - brandHeightPx) / 2,
            actionsX = (maxWidthPx - pad - actionsWidthPx).coerceAtLeast(pad),
            actionsY = (height - actionsHeightPx) / 2,
        )
    } else {
        HomeTopBarPlacement(
            widthPx = maxWidthPx,
            heightPx = brandHeightPx + verticalGapPx + actionsHeightPx,
            wrapped = true,
            horizontalPadPx = pad,
            brandX = pad,
            brandY = 0,
            actionsX = (maxWidthPx - pad - actionsWidthPx).coerceAtLeast(pad),
            actionsY = brandHeightPx + verticalGapPx,
        )
    }
}

/** Colors shared by the two compact Home controls. */
internal data class HomeServerLockPalette(
    val onFill: Color,
    val onBorder: Color,
    val onContent: Color,
    val offFill: Color,
    val offBorder: Color,
    val offContent: Color,
)

internal fun homeServerLockPaletteFor(isDark: Boolean, accent: Color): HomeServerLockPalette {
    val panel = if (isDark) Color(0xff141826) else Color(0xffffffff)
    val line = if (isDark) Color(0xff2a3043) else Color(0xffd8deeb)
    val mist = if (isDark) Color(0xffabb2c8) else Color(0xff4f586c)
    val ice = if (isDark) Color(0xfff5f7ff) else Color(0xff141826)
    val isDefaultLightBlue = !isDark && accent == lightAccents[DEFAULT_ACCENT]
    return when {
        isDefaultLightBlue ->
            HomeServerLockPalette(
                onFill = Color(0xffe5edff),
                onBorder = Color(0xffc2d4fa),
                onContent = Color(0xff173c87),
                offFill = panel,
                offBorder = line,
                offContent = mist,
            )
        !isDark ->
            HomeServerLockPalette(
                onFill = accent.copy(alpha = 0.12f).compositeOver(panel),
                onBorder = accent.copy(alpha = 0.28f).compositeOver(line),
                onContent = accent.copy(alpha = 0.78f).compositeOver(ice),
                offFill = panel,
                offBorder = line,
                offContent = mist,
            )
        else ->
            HomeServerLockPalette(
                onFill = accent.copy(alpha = 0.18f).compositeOver(panel),
                onBorder = accent.copy(alpha = 0.36f).compositeOver(line),
                onContent = accent,
                offFill = panel,
                offBorder = line,
                offContent = mist,
            )
    }
}

/** Placement computed for the responsive Home status and controls. */
internal data class HomeStatusBarPlacement(
    val widthPx: Int,
    val heightPx: Int,
    val wrapped: Boolean,
    val horizontalPadPx: Int,
    val statusX: Int,
    val statusY: Int,
    val toggleX: Int,
    val toggleY: Int,
)

internal fun computeHomeStatusBarLayout(
    maxWidthPx: Int,
    compactBreakpointPx: Int,
    normalPadPx: Int,
    compactPadPx: Int,
    normalGapPx: Int,
    compactGapPx: Int,
    verticalGapPx: Int,
    statusWidthPx: Int,
    statusHeightPx: Int,
    toggleWidthPx: Int,
    toggleHeightPx: Int,
): HomeStatusBarPlacement {
    val compact = maxWidthPx <= compactBreakpointPx
    val pad = if (compact) compactPadPx else normalPadPx
    val gap = if (compact) compactGapPx else normalGapPx
    val contentWidth = (maxWidthPx - pad * 2).coerceAtLeast(0)
    val singleRow = statusWidthPx + gap + toggleWidthPx <= contentWidth
    return if (singleRow) {
        val height = max(statusHeightPx, toggleHeightPx)
        val groupWidth = statusWidthPx + gap + toggleWidthPx
        val startX = pad + ((contentWidth - groupWidth) / 2).coerceAtLeast(0)
        HomeStatusBarPlacement(
            widthPx = maxWidthPx,
            heightPx = height,
            wrapped = false,
            horizontalPadPx = pad,
            statusX = startX,
            statusY = (height - statusHeightPx) / 2,
            toggleX = startX + statusWidthPx + gap,
            toggleY = (height - toggleHeightPx) / 2,
        )
    } else {
        val clampedStatusX = pad + ((contentWidth - statusWidthPx) / 2).coerceAtLeast(0)
        val clampedToggleX = pad + ((contentWidth - toggleWidthPx) / 2).coerceAtLeast(0)
        HomeStatusBarPlacement(
            widthPx = maxWidthPx,
            heightPx = statusHeightPx + verticalGapPx + toggleHeightPx,
            wrapped = true,
            horizontalPadPx = pad,
            statusX = clampedStatusX,
            statusY = 0,
            toggleX = clampedToggleX,
            toggleY = statusHeightPx + verticalGapPx,
        )
    }
}

/** Fixed vivid colors for the Home hero (top bar, status, clock and dial). */
private object HomeHero {
    val Deep = Color(0xff110c38)
    val Indigo = Color(0xff2a1d82)
    val Purple = Color(0xff6a2bd0)
    val Electric = Color(0xff3d5bff)
    val Cyan = Color(0xff38e1ff)
    val Magenta = Color(0xffe14bff)
    val Text = Color(0xffffffff)
    val Muted = Color(0xccffffff)
    val GlassFill = Color(0x1fffffff)
    val GlassBorder = Color(0x3dffffff)

    val header =
        HomeHeaderPalette(
            bylineWord = Color(0xb3ffffff),
            bylineBrand = Color(0xe0ffffff),
            plusFill = Color(0x26ffffff),
            plusBorder = Color(0x47ffffff),
            qrFill = Color(0x1fffffff),
            qrBorder = Color(0x3dffffff),
            importGlyph = Text,
            mutedGlyph = Color(0xdbffffff),
        )
    val toggles =
        HomeServerLockPalette(
            onFill = Color(0x2e38e1ff),
            onBorder = Color(0xbf38e1ff),
            onContent = Color(0xffd9f9ff),
            offFill = GlassFill,
            offBorder = GlassBorder,
            offContent = Color(0xdbffffff),
        )
}

/** Theme-specific colors for the Home hero backdrop, pills, status, and toolbar. */
internal data class HomeHeroStyle(
    val backdropTop: Color,
    val backdropMid: Color,
    val backdropLower: Color,
    val backdropTail: Color,
    val purpleBlob: Color,
    val purpleBlobAlpha: Float,
    val blueBlob: Color,
    val blueBlobAlpha: Float,
    val magentaBlob: Color,
    val magentaBlobAlpha: Float,
    val glassFill: Color,
    val glassBorder: Color,
    val statusOffText: Color,
    val statusOnText: Color,
    val dotOff: Color,
    val dotOn: Color,
    val dotStarting: Color,
    val header: HomeHeaderPalette,
    val toggles: HomeServerLockPalette,
)

private val HomeHeroDarkStyle =
    HomeHeroStyle(
        backdropTop = HomeHero.Deep,
        backdropMid = HomeHero.Indigo,
        backdropLower = HomeHero.Indigo,
        backdropTail = HomeHero.Indigo,
        purpleBlob = HomeHero.Purple,
        purpleBlobAlpha = 0.85f,
        blueBlob = HomeHero.Electric,
        blueBlobAlpha = 0.55f,
        magentaBlob = HomeHero.Magenta,
        magentaBlobAlpha = 0.22f,
        glassFill = HomeHero.GlassFill,
        glassBorder = HomeHero.GlassBorder,
        statusOffText = HomeHero.Muted,
        statusOnText = HomeHero.Cyan,
        dotOff = Color(0x99ffffff),
        dotOn = HomeHero.Cyan,
        dotStarting = HomeHero.Magenta,
        header = HomeHero.header,
        toggles = HomeHero.toggles,
    )

private val HomeHeroLightStyle =
    HomeHeroStyle(
        backdropTop = Color(0xff4341a2),
        backdropMid = Color(0xff5c56c2),
        backdropLower = Color(0xff928be2),
        backdropTail = Color(0xffd7d5f7),
        purpleBlob = Color(0xff865fe0),
        purpleBlobAlpha = 0.44f,
        blueBlob = Color(0xff5377f5),
        blueBlobAlpha = 0.30f,
        magentaBlob = Color(0xffcc7ef5),
        magentaBlobAlpha = 0.12f,
        glassFill = Color(0x2817154f),
        glassBorder = Color(0x52ffffff),
        statusOffText = Color(0xf0ffffff),
        statusOnText = Color(0xffc9f8ff),
        dotOff = Color(0xc7ffffff),
        dotOn = Color(0xff5ceeff),
        dotStarting = Color(0xffff8cf6),
        header =
            HomeHeaderPalette(
                bylineWord = Color(0xd4ffffff),
                bylineBrand = Color(0xf0ffffff),
                plusFill = Color(0x3317154f),
                plusBorder = Color(0x59ffffff),
                qrFill = Color(0x2617154f),
                qrBorder = Color(0x4dffffff),
                importGlyph = HomeHero.Text,
                mutedGlyph = Color(0xebffffff),
            ),
        toggles =
            HomeServerLockPalette(
                onFill = Color(0x4a0d5c85),
                onBorder = Color(0xd96eeeff),
                onContent = Color(0xffe6fbff),
                offFill = Color(0x2817154f),
                offBorder = Color(0x52ffffff),
                offContent = Color(0xebffffff),
            ),
    )

internal fun homeHeroStyleFor(isDark: Boolean): HomeHeroStyle =
    if (isDark) HomeHeroDarkStyle else HomeHeroLightStyle

/**
 * Portal-anchored perceptual ease-out alpha stops for the Light-theme hero fade.
 * A raised-cosine^2.2 curve keeps zero slope at both ends and counters sRGB gamma
 * acceleration onto white so the transition dissolves cleanly without Mach bands.
 */
internal fun computeLightHeroFadeStops(
    heightPx: Float,
    portalTailPx: Float,
    steps: Int = 14,
): List<Pair<Float, Float>> {
    if (heightPx <= 0f || steps < 2) return listOf(0f to 1f, 1f to 0f)
    val startFrac = ((heightPx - portalTailPx) / heightPx).coerceIn(0.38f, 0.62f)
    val stops = ArrayList<Pair<Float, Float>>(steps + 2)
    stops.add(0f to 1f)
    stops.add(startFrac to 1f)
    for (i in 1..steps) {
        val u = i.toFloat() / steps
        val pos = if (i == steps) 1f else startFrac + u * (1f - startFrac)
        val alpha = if (i == steps) 0f else (0.5 * (1.0 + cos(PI * u))).pow(2.2).toFloat()
        stops.add(pos to alpha)
    }
    return stops
}

private const val HERO_RING_TURN_SEC = 14.0
private const val HERO_GLOW_BREATH_SEC = 5.4
private const val HERO_WAVE_FORWARD_SEC = 7.2
private const val HERO_WAVE_COUNTER_SEC = 9.4
private const val HERO_FRAME_INTERVAL_NS = 14_000_000L
private const val HERO_WAVE_SAMPLES = 20

internal fun Color.dimmed(factor: Float): Color = copy(alpha = alpha * factor)

internal data class HeroWaveRibbonSpec(
    val direction: Float,
    val periodSec: Double,
    val primaryCycles: Float,
    val harmonicCycles: Float,
    val harmonicSpeedRatio: Float,
    val ampScale: Float,
    val phaseOffset: Float,
    val verticalBiasRatio: Float,
    val harmonicCosine: Boolean,
)

internal val HERO_WAVE_SPECS: List<HeroWaveRibbonSpec> = listOf(
    // Forward-flowing ribbon (left -> right): lead silk crest + 2 braided companions.
    HeroWaveRibbonSpec(1f, HERO_WAVE_FORWARD_SEC, 1.35f, 2.45f, 1.35f, 0.96f, 0.25f, -0.02f, false),
    HeroWaveRibbonSpec(1f, HERO_WAVE_FORWARD_SEC, 1.35f, 2.45f, 1.35f, 0.72f, 0.85f, -0.10f, false),
    HeroWaveRibbonSpec(1f, HERO_WAVE_FORWARD_SEC, 1.35f, 2.45f, 1.35f, 0.50f, 1.48f, 0.11f, false),
    // Counter-flowing ribbon (right -> left): lead silk crest + 2 braided companions.
    HeroWaveRibbonSpec(-1f, HERO_WAVE_COUNTER_SEC, 1.20f, 2.15f, 0.82f, 0.88f, 2.20f, 0.03f, true),
    HeroWaveRibbonSpec(-1f, HERO_WAVE_COUNTER_SEC, 1.20f, 2.15f, 0.82f, 0.66f, 2.85f, 0.12f, true),
    HeroWaveRibbonSpec(-1f, HERO_WAVE_COUNTER_SEC, 1.20f, 2.15f, 0.82f, 0.44f, 3.50f, -0.11f, true),
)

internal fun heroWaveEnvelope(u: Float): Float = 0.28f + 0.72f * sin(u.coerceIn(0f, 1f) * PI).toFloat()

internal fun evaluateHeroWaveY(
    u: Float,
    elapsedSec: Double,
    centerY: Float,
    baseAmp: Float,
    spec: HeroWaveRibbonSpec,
): Float =
    evaluateHeroWaveYWithEnv(
        u = u,
        env = heroWaveEnvelope(u),
        elapsedSec = elapsedSec,
        centerY = centerY,
        baseAmp = baseAmp,
        spec = spec,
    )

private fun evaluateHeroWaveYWithEnv(
    u: Float,
    env: Float,
    elapsedSec: Double,
    centerY: Float,
    baseAmp: Float,
    spec: HeroWaveRibbonSpec,
): Float {
    val twoPi = 2.0 * PI
    val dir = spec.direction.toDouble()
    val primaryPhase = ((elapsedSec / spec.periodSec) * twoPi) % twoPi
    val harmonicPhase = ((elapsedSec / spec.periodSec) * spec.harmonicSpeedRatio * twoPi) % twoPi
    val primaryAngle = u * twoPi * spec.primaryCycles - dir * primaryPhase + spec.phaseOffset
    val harmonicAngle =
        u * twoPi * spec.harmonicCycles -
            dir * harmonicPhase +
            spec.phaseOffset * 1.25 +
            0.85
    val primary = sin(primaryAngle).toFloat()
    val harmonic = (if (spec.harmonicCosine) cos(harmonicAngle) else sin(harmonicAngle)).toFloat()
    val wave = 0.68f * primary + 0.32f * harmonic
    return centerY + env * baseAmp * (spec.verticalBiasRatio + spec.ampScale * wave)
}

private class SingleEntryBitmapCache<K> {
    private var key: K? = null
    private var bitmap: ImageBitmap? = null

    @Synchronized
    fun getOrCreate(cacheKey: K, create: () -> ImageBitmap): ImageBitmap {
        if (key == cacheKey) bitmap?.let { return it }
        val created = create()
        key = cacheKey
        bitmap = created
        return created
    }
}

private data class HeroBackdropKey(
    val widthPx: Int,
    val heightPx: Int,
    val densityBits: Int,
    val isDark: Boolean,
)
private data class HeroDialBitmapKey(
    val widthPx: Int,
    val heightPx: Int,
    val densityBits: Int,
    val flag: Boolean,
    val isDark: Boolean,
)

private val heroBackdropCache = SingleEntryBitmapCache<HeroBackdropKey>()
private val heroGlowCache = SingleEntryBitmapCache<HeroDialBitmapKey>()
private val heroDialBaseCache = SingleEntryBitmapCache<HeroDialBitmapKey>()
private val heroRingCache = SingleEntryBitmapCache<HeroDialBitmapKey>()
private val heroBrandIconCache = SingleEntryBitmapCache<Int>()

/**
 * Static hero backdrop: a deep indigo→violet mesh (Dark) or softened periwinkle-violet
 * mist (Light) faded to transparent at the bottom. Pre-rendered once into a downscaled
 * GPU texture (with the DstIn fade baked in) so scrolling and hero motion never allocate
 * an offscreen FBO or rerun gradient shaders.
 */
@Composable
private fun HomeHeroBackdrop(isDark: Boolean, modifier: Modifier) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
            val bmp = heroBackdropCache.getOrCreate(HeroBackdropKey(w, h, density.toRawBits(), isDark)) {
                val scale = if (w > 420) 420f / w else 1f
                val bw = (w * scale).roundToInt().coerceAtLeast(1)
                val bh = (h * scale).roundToInt().coerceAtLeast(1)
                val bitmap = ImageBitmap(bw, bh)
                val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
                val drawSize = Size(bw.toFloat(), bh.toFloat())
                val style = homeHeroStyleFor(isDark)
                CanvasDrawScope().draw(
                    density = Density(density * scale, fontScale),
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = drawSize,
                ) {
                    if (isDark) {
                        val base = Brush.verticalGradient(
                            0f to style.backdropTop,
                            0.45f to style.backdropMid,
                            1f to style.backdropTail,
                        )
                        val purpleBlob = Brush.radialGradient(
                            listOf(style.purpleBlob.copy(style.purpleBlobAlpha), style.purpleBlob.copy(0f)),
                            Offset(drawSize.width * .92f, drawSize.height * .12f),
                            drawSize.width * .75f,
                        )
                        val blueBlob = Brush.radialGradient(
                            listOf(style.blueBlob.copy(style.blueBlobAlpha), style.blueBlob.copy(0f)),
                            Offset(drawSize.width * .05f, drawSize.height * .55f),
                            drawSize.width * .7f,
                        )
                        val magentaBlob = Brush.radialGradient(
                            listOf(style.magentaBlob.copy(style.magentaBlobAlpha), style.magentaBlob.copy(0f)),
                            Offset(drawSize.width * .75f, drawSize.height * .78f),
                            drawSize.width * .5f,
                        )
                        val fade = Brush.verticalGradient(
                            0f to Color.Black,
                            0.72f to Color.Black,
                            1f to Color.Transparent,
                        )
                        drawRect(base)
                        drawRect(purpleBlob)
                        drawRect(blueBlob)
                        drawRect(magentaBlob)
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    } else {
                        val fadeStops = computeLightHeroFadeStops(
                            heightPx = drawSize.height,
                            portalTailPx = (HomeDialMetrics.PORTAL_DP + 34f).dp.toPx(),
                        )
                        val fadeStart = fadeStops[1].first
                        val midStop = (fadeStart * 0.80f).coerceIn(0.28f, 0.52f)
                        val lowerStop = (fadeStart + (1f - fadeStart) * 0.40f).coerceIn(midStop + 0.08f, 0.88f)
                        val base = Brush.verticalGradient(
                            0f to style.backdropTop,
                            midStop to style.backdropMid,
                            lowerStop to style.backdropLower,
                            1f to style.backdropTail,
                        )
                        val purpleBlob = Brush.radialGradient(
                            listOf(style.purpleBlob.copy(style.purpleBlobAlpha), style.purpleBlob.copy(0f)),
                            Offset(drawSize.width * .92f, drawSize.height * .12f),
                            drawSize.width * .75f,
                        )
                        val blueBlob = Brush.radialGradient(
                            listOf(style.blueBlob.copy(style.blueBlobAlpha), style.blueBlob.copy(0f)),
                            Offset(drawSize.width * .05f, drawSize.height * .48f),
                            drawSize.width * .70f,
                        )
                        val magentaBlob = Brush.radialGradient(
                            listOf(style.magentaBlob.copy(style.magentaBlobAlpha), style.magentaBlob.copy(0f)),
                            Offset(drawSize.width * .75f, drawSize.height * .64f),
                            drawSize.width * .50f,
                        )
                        val fade = Brush.verticalGradient(
                            *fadeStops.map { (pos, a) -> pos to Color.Black.copy(alpha = a) }.toTypedArray()
                        )
                        drawRect(base)
                        drawRect(purpleBlob)
                        drawRect(blueBlob)
                        drawRect(magentaBlob)
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                }
                bitmap.prepareToDraw()
                bitmap
            }
            val dstSize = IntSize(w, h)
            onDrawBehind {
                drawImage(
                    image = bmp,
                    dstSize = dstSize,
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    )
}

/** Shared geometry for the enlarged 104 dp dial face inside the 176 dp portal area. */
internal object HomeDialMetrics {
    const val PORTAL_DP = 176f
    const val FACE_DIAMETER_DP = 104f
    const val FACE_RADIUS_DP = 52f
    const val WAVE_REF_RATIO = 0.265f
    const val INNER_BEVEL_INSET_DP = 3.4f
    const val ARC_RADIUS_DP = 58.6f
    val RING_RADII_DP = floatArrayOf(64f, 72f, 80f)
    const val TICK_INNER_DP = 66f
    const val TICK_MINOR_OUTER_DP = 67.5f
    const val TICK_MAJOR_OUTER_DP = 69.25f
    const val POWER_ICON_DP = 45f
    const val SPINNER_FRACTION = 0.56f
}

/** The Home screen (see the file header). */
@Composable
fun Home(
    p: Profile,
    session: Session,
    busy: Boolean,
    onAdd: () -> Unit,
    onPower: () -> Unit,
    ping: Delay? = null,
    onPing: () -> Unit = {},
    connectingSince: Long? = null,
    onQuickImport: () -> Unit = {},
    onQrImport: () -> Unit = {},
    onSettings: () -> Unit = {},
    onLogs: () -> Unit = {},
    onToggleServerLock: (Boolean) -> Unit = {},
    autoUpdateAndPing: Boolean = true,
    onToggleAutoUpdateAndPing: (Boolean) -> Unit = {},
    launchSync: LaunchSyncPhase = LaunchSyncPhase.IDLE,
    isScrolling: () -> Boolean = { false },
) {
    val lang = LocalLang.current
    val node = p.current
    val phase = session.phase
    val active = phase == Phase.ON
    val duration =
        remember(session) {
            mutableLongStateOf(
                if (active) ((SystemClock.elapsedRealtime() - session.started) / 1000L).coerceAtLeast(0L)
                else 0L
            )
        }
    LaunchedEffect(session) {
        while (active) {
            duration.longValue = (SystemClock.elapsedRealtime() - session.started) / 1000L
            delay(1000)
        }
    }
    val status =
        when (phase) {
            Phase.ON ->
                if (!session.vpn) "Proxy active"
                else "Tunnel active"
            Phase.STARTING ->
                when {
                    session.disconnectNote == "Stabilizing connection…" -> "Stabilizing"
                    node?.kind == "aether" -> "Aether is scanning for a gateway…"
                    else -> "Connecting"
                }
            Phase.STOPPING -> "Disconnecting"
            else -> "Disconnected"
        }
    val launchSyncActive = launchSync != LaunchSyncPhase.IDLE
    val action =
        when (phase) {
            Phase.ON -> "Tap to disconnect"
            Phase.STARTING -> "Tap to cancel"
            Phase.STOPPING -> "Closing tunnel"
            Phase.OFF ->
                when (launchSync) {
                    LaunchSyncPhase.UPDATING -> "Updating servers…"
                    LaunchSyncPhase.PINGING -> "Checking server speeds…"
                    LaunchSyncPhase.IDLE ->
                        if (node != null) "Tap to connect"
                        else if (p.nodes.isEmpty()) "Import a server to begin" else "Choose a server"
                }
        }
    val accent = tint
    val isDark = darkTheme
    val heroStyle = homeHeroStyleFor(isDark)
    val headerPalette = heroStyle.header
    val lockPalette = heroStyle.toggles
    val motion = p.policy.motion
    val dotColor =
        when {
            active -> heroStyle.dotOn
            phase == Phase.STARTING -> heroStyle.dotStarting
            else -> heroStyle.dotOff
        }

    Box(Modifier.fillMaxWidth()) {
        val portalSize = HomeDialMetrics.PORTAL_DP.dp
        val showPing = active && remember(p, session.sourceId, session.id) {
            p.findNode(session.sourceId, session.id)?.second?.let {
                !VpnProfiles.hasNoDelayTest(it)
            } == true
        }
        Column(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth()) {
                if (!isDark) HomeHeroBackdrop(isDark = false, modifier = Modifier.matchParentSize())
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        if (isDark) HomeHeroBackdrop(isDark = true, modifier = Modifier.matchParentSize())
                        Column(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            HomeTopBar(
                                lang = lang,
                                busy = busy || launchSyncActive,
                                palette = headerPalette,
                                onQuickImport = onQuickImport,
                                onQrImport = onQrImport,
                                onAdd = onAdd,
                                onSettings = onSettings,
                                onLogs = onLogs,
                            )
                            HomeStatusBar(
                                statusText = tr(lang, status).uppercase(),
                                dotColor = dotColor,
                                textColor = if (active) heroStyle.statusOnText else heroStyle.statusOffText,
                                pillFill = heroStyle.glassFill,
                                pillBorder = heroStyle.glassBorder,
                                rtl = langOf(lang).rtl,
                                lang = lang,
                                serverLocked = p.policy.serverLock,
                                toggleEnabled = !busy,
                                lockPalette = lockPalette,
                                onToggleServerLock = onToggleServerLock,
                                autoUpdateAndPing = autoUpdateAndPing,
                                onToggleAutoUpdateAndPing = onToggleAutoUpdateAndPing,
                            )
                            ConnectionClock(duration)
                            Box(
                                Modifier.fillMaxWidth().height(portalSize),
                                contentAlignment = Alignment.Center,
                            ) {
                                HeroDial(
                                    active = active,
                                    starting = phase == Phase.STARTING,
                                    motion = motion,
                                    isDark = isDark,
                                    isScrolling = isScrolling,
                                    modifier = Modifier.matchParentSize(),
                                )
                                Box(
                                    Modifier.size(HomeDialMetrics.FACE_DIAMETER_DP.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            enabled = !busy && !(phase == Phase.OFF && launchSyncActive) && phase != Phase.STOPPING,
                                            onClickLabel = tr(lang, action),
                                            role = Role.Button,
                                            onClick = onPower,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (phase == Phase.STARTING || phase == Phase.STOPPING) {
                                        ConnectingSpinner(
                                            if (phase == Phase.STARTING && p.policy.motion) connectingSince else null,
                                            Modifier.fillMaxSize(HomeDialMetrics.SPINNER_FRACTION),
                                        )
                                    } else {
                                        Icon(
                                            Icons.Outlined.PowerSettingsNew,
                                            tr(lang, action),
                                            tint = HomeHero.Text,
                                            modifier = Modifier.size(HomeDialMetrics.POWER_ICON_DP.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Column(
                        Modifier.padding(bottom = if (!isDark) 4.dp else 0.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        /**
                         * Ping of the connected config, measured once
                         * after connecting (see VeloceModel.watchHomePing)
                         * and shown only when this config has a delay
                         * test at all. Tapping it re-tests this config.
                         * While the ping button is shown it replaces the
                         * "Tap to disconnect" text under the power
                         * button; profiles with no delay test keep that
                         * text. The power button itself still
                         * disconnects, with the same accessibility label.
                         */
                        if (!showPing) {
                            if (phase == Phase.OFF && launchSyncActive) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    if (motion) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.8.dp,
                                            color = accent,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Outlined.Sync,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Text(
                                        tr(lang, action),
                                        color = accent,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            } else {
                                Text(
                                    tr(lang, action),
                                    color = if (active) accent else Ice,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        if (showPing) {
                            val label =
                                ping?.label?.let { trMessage(lang, it) }
                                    ?: tr(lang, "Testing…")
                            Row(
                                Modifier.shadow(8.dp, RoundedCornerShape(999.dp), clip = false)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(panelBlend(tint, .12f))
                                    .border(1.dp, tint.copy(.45f), RoundedCornerShape(999.dp))
                                    .clickable(
                                        enabled = !busy && ping?.busy != true,
                                        role = Role.Button,
                                        onClickLabel =
                                            tr(lang, "Tap to test ping again"),
                                        onClick = onPing,
                                    )
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.Speed,
                                    null,
                                    tint = if (ping?.problem != null) Coral else accent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    tr(lang, "Ping") + " · " + label,
                                    color =
                                        when {
                                            ping?.problem != null -> Coral
                                            ping?.median != null && ping.median > 500 ->
                                                Violet
                                            else -> accent
                                        },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
            val notice = session.problem ?: session.disconnectNote
            if (notice != null) {
                val context = LocalContext.current
                if (session.problem != null) {
                    LaunchedEffect(session.problem) {
                        withContext(Dispatchers.IO) { ConnectionLog.markErrorSeen(context) }
                    }
                }
                Text(
                    trMessage(lang, notice),
                    color = if (session.problem != null) Coral else Mist,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeStatusBar(
    statusText: String,
    dotColor: Color,
    textColor: Color,
    pillFill: Color,
    pillBorder: Color,
    rtl: Boolean,
    lang: String,
    serverLocked: Boolean,
    toggleEnabled: Boolean,
    lockPalette: HomeServerLockPalette,
    onToggleServerLock: (Boolean) -> Unit,
    autoUpdateAndPing: Boolean,
    onToggleAutoUpdateAndPing: (Boolean) -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(pillFill)
                    .border(1.dp, pillBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(7.dp).background(dotColor, CircleShape))
                Text(
                    text = statusText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    letterSpacing = if (rtl) 0.sp else 2.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                HomeStatusToggle(
                    label = tr(lang, "Server lock"),
                    icon = if (serverLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                    checked = serverLocked,
                    enabled = toggleEnabled,
                    lang = lang,
                    palette = lockPalette,
                    onToggle = onToggleServerLock,
                )
                HomeStatusToggle(
                    label = tr(lang, "Auto update & ping"),
                    icon = if (autoUpdateAndPing) Icons.Outlined.Sync else Icons.Outlined.SyncDisabled,
                    checked = autoUpdateAndPing,
                    enabled = toggleEnabled,
                    lang = lang,
                    palette = lockPalette,
                    onToggle = onToggleAutoUpdateAndPing,
                )
            }
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val compactBreakpointPx = 350.dp.roundToPx()
        val normalPadPx = 20.dp.roundToPx()
        val compactPadPx = 12.dp.roundToPx()
        val normalGapPx = 12.dp.roundToPx()
        val compactGapPx = 8.dp.roundToPx()
        val verticalGapPx = 2.dp.roundToPx()
        val pad = if (maxWidth <= compactBreakpointPx) compactPadPx else normalPadPx
        val contentWidth = (maxWidth - pad * 2).coerceAtLeast(0)
        val childConstraints =
            Constraints(
                minWidth = 0,
                maxWidth = contentWidth,
                minHeight = 0,
                maxHeight = constraints.maxHeight,
            )
        val statusPlaceable = measurables[0].measure(childConstraints)
        val togglePlaceable = measurables[1].measure(childConstraints)
        val placement =
            computeHomeStatusBarLayout(
                maxWidthPx = maxWidth,
                compactBreakpointPx = compactBreakpointPx,
                normalPadPx = normalPadPx,
                compactPadPx = compactPadPx,
                normalGapPx = normalGapPx,
                compactGapPx = compactGapPx,
                verticalGapPx = verticalGapPx,
                statusWidthPx = statusPlaceable.width,
                statusHeightPx = statusPlaceable.height,
                toggleWidthPx = togglePlaceable.width,
                toggleHeightPx = togglePlaceable.height,
            )
        layout(placement.widthPx, placement.heightPx) {
            statusPlaceable.placeRelative(placement.statusX, placement.statusY)
            togglePlaceable.placeRelative(placement.toggleX, placement.toggleY)
        }
    }
}

@Composable
private fun HomeStatusToggle(
    label: String,
    icon: ImageVector,
    checked: Boolean?,
    enabled: Boolean,
    lang: String,
    palette: HomeServerLockPalette,
    onToggle: (Boolean) -> Unit,
) {
    val stateText = checked?.let { tr(lang, if (it) "On" else "Off") }
    val fill = if (checked == true) palette.onFill else palette.offFill
    val border = if (checked == true) palette.onBorder else palette.offBorder
    val contentColor = if (checked == true) palette.onContent else palette.offContent
    val alpha = if (enabled) 1f else 0.55f
    val interaction =
        if (checked == null) Modifier.clickable(role = Role.Button) { onToggle(true) }
        else Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
    Box(
        modifier =
            Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    if (stateText != null) stateDescription = stateText
                }
                .then(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(fill.copy(alpha = fill.alpha * alpha))
                    .border(1.dp, border.copy(alpha = border.alpha * alpha), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor.copy(alpha = contentColor.alpha * alpha),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (stateText != null) "$label · $stateText" else label,
                modifier = Modifier.clearAndSetSemantics { },
                color = contentColor.copy(alpha = contentColor.alpha * alpha),
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = if (checked == true) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeTopBar(
    lang: String,
    busy: Boolean,
    palette: HomeHeaderPalette,
    onQuickImport: () -> Unit,
    onQrImport: () -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    onLogs: () -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        content = {
            HomeBrandLockup(palette, lang, onLogs)
            HomeToolbarActions(
                lang = lang,
                busy = busy,
                palette = palette,
                onQuickImport = onQuickImport,
                onQrImport = onQrImport,
                onAdd = onAdd,
                onSettings = onSettings,
            )
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val compactBreakpointPx = 350.dp.roundToPx()
        val normalPadPx = 20.dp.roundToPx()
        val compactPadPx = 12.dp.roundToPx()
        val normalGapPx = 5.dp.roundToPx()
        val compactGapPx = 2.dp.roundToPx()
        val verticalGapPx = 2.dp.roundToPx()
        val pad = if (maxWidth <= compactBreakpointPx) compactPadPx else normalPadPx
        val contentWidth = (maxWidth - pad * 2).coerceAtLeast(0)
        val childConstraints =
            Constraints(
                minWidth = 0,
                maxWidth = contentWidth,
                minHeight = 0,
                maxHeight = constraints.maxHeight,
            )
        val brandPlaceable = measurables[0].measure(childConstraints)
        val actionsPlaceable = measurables[1].measure(childConstraints)
        val placement =
            computeHomeTopBarLayout(
                maxWidthPx = maxWidth,
                compactBreakpointPx = compactBreakpointPx,
                normalPadPx = normalPadPx,
                compactPadPx = compactPadPx,
                normalGapPx = normalGapPx,
                compactGapPx = compactGapPx,
                verticalGapPx = verticalGapPx,
                brandWidthPx = brandPlaceable.width,
                brandHeightPx = brandPlaceable.height,
                actionsWidthPx = actionsPlaceable.width,
                actionsHeightPx = actionsPlaceable.height,
            )
        layout(placement.widthPx, placement.heightPx) {
            brandPlaceable.placeRelative(placement.brandX, placement.brandY)
            actionsPlaceable.placeRelative(placement.actionsX, placement.actionsY)
        }
    }
}

@Composable
private fun HomeBrandLockup(palette: HomeHeaderPalette, lang: String, onLogs: () -> Unit) {
    val byline =
        remember(palette.bylineWord, palette.bylineBrand) {
            buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        fontSize = 11.5.sp,
                        color = palette.bylineWord,
                    )
                ) {
                    append("by")
                }
                withStyle(
                    SpanStyle(
                        color = palette.bylineBrand,
                    )
                ) {
                    append(" ArtiqVPN")
                }
            }
        }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.heightIn(min = 48.dp).combinedClickable(
                onClick = {},
                onDoubleClick = onLogs,
                onLongClick = onLogs,
                onLongClickLabel = tr(lang, "Connection logs"),
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val res = LocalContext.current.resources
            val iconBitmap =
                remember(res.configuration.densityDpi) {
                    runCatching {
                        heroBrandIconCache.getOrCreate(res.configuration.densityDpi) {
                            ImageBitmap.imageResource(res, R.drawable.arq_icon).also { it.prepareToDraw() }
                        }
                    }.getOrNull()
                }
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 32.dp, height = 34.dp),
                )
            } else {
                Image(
                    painter = painterResource(R.drawable.arq_icon),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 32.dp, height = 34.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "Arq",
                    fontFamily = HomeBrandTitleFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    lineHeight = 26.sp,
                    letterSpacing = (-0.5).sp,
                    color = HomeHero.Text,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style =
                        LocalTextStyle.current.copy(
                            textDirection = TextDirection.Ltr,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = HomeBrandLineHeightStyle,
                        ),
                )
                Text(
                    text = byline,
                    fontFamily = HomeBrandBylineFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    lineHeight = 14.sp,
                    letterSpacing = 0.22.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style =
                        LocalTextStyle.current.copy(
                            textDirection = TextDirection.Ltr,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = HomeBrandLineHeightStyle,
                        ),
                )
            }
        }
    }
}

@Composable
private fun HomeToolbarActions(
    lang: String,
    busy: Boolean,
    palette: HomeHeaderPalette,
    onQuickImport: () -> Unit,
    onQrImport: () -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Outlined.Settings,
                tr(lang, "Settings"),
                tint = palette.mutedGlyph,
                modifier = Modifier.size(19.dp),
            )
        }
        IconButton(onClick = onAdd, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Outlined.MoreHoriz,
                tr(lang, "More options"),
                tint = if (!busy) palette.mutedGlyph else palette.mutedGlyph.dimmed(0.45f),
                modifier = Modifier.size(19.dp),
            )
        }
        IconButton(onClick = onQrImport, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Box(
                Modifier.size(34.dp)
                    .clip(CircleShape)
                    .background(if (!busy) palette.qrFill else palette.qrFill.dimmed(0.55f))
                    .border(
                        1.dp,
                        if (!busy) palette.qrBorder else palette.qrBorder.dimmed(0.55f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.QrCodeScanner,
                    tr(lang, "Scan QR code"),
                    tint = if (!busy) palette.importGlyph else palette.importGlyph.dimmed(0.45f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        IconButton(onClick = onQuickImport, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Box(
                Modifier.size(34.dp)
                    .clip(CircleShape)
                    .background(if (!busy) palette.plusFill else palette.plusFill.dimmed(0.55f))
                    .border(
                        1.dp,
                        if (!busy) palette.plusBorder else palette.plusBorder.dimmed(0.55f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Add,
                    tr(lang, "Paste from clipboard"),
                    tint = if (!busy) palette.importGlyph else palette.importGlyph.dimmed(0.45f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

private const val CONNECT_MOTION_MS = 1_000

/** Make one turn, then keep the connecting indicator still. */
@Composable
private fun ConnectingSpinner(connectingSince: Long?, modifier: Modifier = Modifier) {
    val progress = remember(connectingSince) { Animatable(0f) }
    LaunchedEffect(connectingSince) {
        if (connectingSince == null) return@LaunchedEffect
        val elapsed = (SystemClock.elapsedRealtime() - connectingSince)
            .coerceIn(0L, CONNECT_MOTION_MS.toLong()).toInt()
        progress.snapTo(elapsed / CONNECT_MOTION_MS.toFloat())
        val remaining = CONNECT_MOTION_MS - elapsed
        if (remaining > 0) progress.animateTo(1f, tween(remaining, easing = LinearEasing))
    }

    val accent = HomeHero.Cyan
    val violet = HomeHero.Magenta
    val trackColor = Color(0x40ffffff)
    val innerColor = Color(0xd9ffffff)
    Spacer(
        modifier.drawWithCache {
            val stroke = size.minDimension * .075f
            val rim = Stroke(stroke, cap = StrokeCap.Round)
            val innerRim = Stroke(stroke * .7f, cap = StrokeCap.Round)
            val topLeft = Offset(stroke / 2f, stroke / 2f)
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val innerInset = size.minDimension * .20f
            val innerTopLeft = Offset(innerInset, innerInset)
            val innerSize = Size(size.width - innerInset * 2f, size.height - innerInset * 2f)
            val brush = Brush.sweepGradient(listOf(accent, violet, accent))

            onDrawBehind {
                val angle = progress.value * 360f + 45f
                drawArc(trackColor, 0f, 360f, false, topLeft, arcSize, style = rim)
                drawArc(brush, angle - 90f, 265f, false, topLeft, arcSize, style = rim)
                drawArc(innerColor, -angle, 110f, false, innerTopLeft, innerSize, style = innerRim)
                drawCircle(accent, size.minDimension * .055f)
            }
        }
    )
}

/**
 * Hero dial: cached bitmap layers (ambient aura, dial base, glow ring) plus
 * continuously flowing counter-harmonic silk aurora waves. A single frame-paced
 * clock drives draw/layer state without recomposing, and pauses seamlessly while
 * the Home LazyColumn is scrolling so scroll frames keep the full GPU budget.
 */
@Composable
private fun HeroDial(
    active: Boolean,
    starting: Boolean,
    motion: Boolean,
    isDark: Boolean,
    isScrolling: () -> Boolean = { false },
    modifier: Modifier = Modifier,
) {
    val elapsedSec = remember { mutableDoubleStateOf(0.0) }
    val currentIsScrolling by rememberUpdatedState(isScrolling)
    LaunchedEffect(motion) {
        if (!motion) {
            elapsedSec.doubleValue = 0.0
            return@LaunchedEffect
        }
        snapshotFlow { currentIsScrolling() }.collectLatest { scrolling ->
            if (scrolling) return@collectLatest
            var lastFrameNanos = 0L
            var lastPublishNanos = 0L
            var accumSec = elapsedSec.doubleValue
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos != 0L) {
                        val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                        accumSec += dtSec
                        if (lastPublishNanos == 0L || frameNanos - lastPublishNanos >= HERO_FRAME_INTERVAL_NS) {
                            lastPublishNanos = frameNanos
                            elapsedSec.doubleValue = accumSec
                        }
                    } else {
                        lastPublishNanos = frameNanos
                    }
                    lastFrameNanos = frameNanos
                }
            }
        }
    }
    Box(modifier.graphicsLayer(), contentAlignment = Alignment.Center) {
        HeroAmbientGlow(
            active = active,
            isDark = isDark,
            modifier =
                Modifier.size(HomeDialMetrics.PORTAL_DP.dp).graphicsLayer {
                    val pulse =
                        if (motion) {
                            ((sin((elapsedSec.doubleValue / HERO_GLOW_BREATH_SEC) * 2.0 * PI) + 1.0) * 0.5).toFloat()
                        } else {
                            0.5f
                        }
                    val scale = 0.96f + 0.08f * pulse
                    scaleX = scale
                    scaleY = scale
                    alpha = 0.86f + 0.14f * pulse
                },
        )
        HeroWaves(
            active = active,
            isDark = isDark,
            elapsedSec = { elapsedSec.doubleValue },
            modifier = Modifier.matchParentSize(),
        )
        ConnectionDial(active, isDark, Modifier.size(HomeDialMetrics.PORTAL_DP.dp))
        HeroGlowRing(
            starting = starting,
            isDark = isDark,
            modifier =
                Modifier.size(HomeDialMetrics.PORTAL_DP.dp).graphicsLayer {
                    rotationZ =
                        if (motion) {
                            (((elapsedSec.doubleValue / HERO_RING_TURN_SEC) * 360.0) % 360.0).toFloat()
                        } else {
                            0f
                        }
                },
        )
    }
}

/** Symmetric circular ambient aura behind the dial; cached as a downscaled GPU bitmap. */
@Composable
private fun HeroAmbientGlow(active: Boolean, isDark: Boolean, modifier: Modifier) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
            val key = HeroDialBitmapKey(w, h, density.toRawBits(), active, isDark)
            val bmp = heroGlowCache.getOrCreate(key) {
                val maxDim = max(w, h)
                val scale = if (maxDim > 220) 220f / maxDim else 1f
                val bw = (w * scale).roundToInt().coerceAtLeast(1)
                val bh = (h * scale).roundToInt().coerceAtLeast(1)
                val bitmap = ImageBitmap(bw, bh)
                val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
                val drawSize = Size(bw.toFloat(), bh.toFloat())
                CanvasDrawScope().draw(
                    density = Density(density * scale, fontScale),
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = drawSize,
                ) {
                    val center = Offset(drawSize.width * 0.5f, drawSize.height * 0.5f)
                    val radius = drawSize.minDimension * 0.5f
                    val glow =
                        when {
                            isDark && active ->
                                Brush.radialGradient(
                                    0f to HomeHero.Cyan.copy(alpha = 0.54f),
                                    0.42f to HomeHero.Electric.copy(alpha = 0.28f),
                                    0.76f to HomeHero.Cyan.copy(alpha = 0.08f),
                                    1f to HomeHero.Cyan.copy(alpha = 0f),
                                    center = center,
                                    radius = radius,
                                )
                            isDark ->
                                Brush.radialGradient(
                                    0f to Color(0xff7d3ff5).copy(alpha = 0.50f),
                                    0.44f to HomeHero.Magenta.copy(alpha = 0.22f),
                                    0.78f to HomeHero.Electric.copy(alpha = 0.08f),
                                    1f to HomeHero.Electric.copy(alpha = 0f),
                                    center = center,
                                    radius = radius,
                                )
                            active ->
                                Brush.radialGradient(
                                    0f to Color(0xff14b8e8).copy(alpha = 0.34f),
                                    0.42f to Color(0xff4d6ef5).copy(alpha = 0.16f),
                                    0.76f to Color(0xff14b8e8).copy(alpha = 0.05f),
                                    1f to Color(0xff14b8e8).copy(alpha = 0f),
                                    center = center,
                                    radius = radius,
                                )
                            else ->
                                Brush.radialGradient(
                                    0f to Color(0xff7854f2).copy(alpha = 0.34f),
                                    0.44f to Color(0xffc45df5).copy(alpha = 0.15f),
                                    0.76f to Color(0xff5c7cff).copy(alpha = 0.05f),
                                    1f to Color(0xff5c7cff).copy(alpha = 0f),
                                    center = center,
                                    radius = radius,
                                )
                        }
                    drawCircle(glow, radius, center)
                }
                bitmap.prepareToDraw()
                bitmap
            }
            val dstSize = IntSize(w, h)
            onDrawBehind {
                drawImage(image = bmp, dstSize = dstSize, filterQuality = FilterQuality.Medium)
            }
        }
    )
}

/**
 * Two counter-flowing luminous silk aurora ribbons that weave continuously behind the dial.
 * Uses pre-allocated Path/Brush/envelope tables so drawing allocates zero objects per frame.
 */
@Composable
private fun HeroWaves(active: Boolean, isDark: Boolean, elapsedSec: () -> Double, modifier: Modifier) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
            val centerY = h * 0.5f
            val baseAmp = h * 0.255f
            val sampleCount = HERO_WAVE_SAMPLES
            val uTable = FloatArray(sampleCount + 1) { it.toFloat() / sampleCount }
            val xTable = FloatArray(sampleCount + 1) { uTable[it] * w }
            val envTable = FloatArray(sampleCount + 1) { heroWaveEnvelope(uTable[it]) }
            val leadForward = Path()
            val companionsForward = Path()
            val leadCounter = Path()
            val companionsCounter = Path()

            val forwardBrush =
                when {
                    isDark && active ->
                        Brush.horizontalGradient(
                            0.00f to HomeHero.Cyan.copy(alpha = 0f),
                            0.12f to HomeHero.Cyan,
                            0.38f to Color(0xffb5faff),
                            0.64f to Color(0xff4e7bff),
                            0.88f to HomeHero.Magenta,
                            1.00f to HomeHero.Magenta.copy(alpha = 0f),
                        )
                    isDark ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xffff4fd8).copy(alpha = 0f),
                            0.13f to Color(0xffff4fd8),
                            0.40f to Color(0xffc45cff),
                            0.66f to HomeHero.Cyan,
                            0.88f to Color(0xff627bff),
                            1.00f to Color(0xff627bff).copy(alpha = 0f),
                        )
                    active ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xff00a6e0).copy(alpha = 0f),
                            0.12f to Color(0xff00a6e0),
                            0.38f to Color(0xff20b8f0),
                            0.64f to Color(0xff3e62f5),
                            0.88f to Color(0xffc83ce8),
                            1.00f to Color(0xffc83ce8).copy(alpha = 0f),
                        )
                    else ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xffd834e8).copy(alpha = 0f),
                            0.13f to Color(0xffd834e8),
                            0.40f to Color(0xff8b48f5),
                            0.66f to Color(0xff00a8e8),
                            0.88f to Color(0xff4660f2),
                            1.00f to Color(0xff4660f2).copy(alpha = 0f),
                        )
                }
            val counterBrush =
                when {
                    isDark && active ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xff6e7bff).copy(alpha = 0f),
                            0.12f to Color(0xff6e7bff),
                            0.38f to HomeHero.Cyan,
                            0.66f to Color(0xffccf9ff),
                            0.88f to HomeHero.Cyan,
                            1.00f to HomeHero.Cyan.copy(alpha = 0f),
                        )
                    isDark ->
                        Brush.horizontalGradient(
                            0.00f to HomeHero.Cyan.copy(alpha = 0f),
                            0.13f to HomeHero.Cyan,
                            0.40f to Color(0xff7ceeff),
                            0.66f to HomeHero.Magenta,
                            0.88f to Color(0xff9b5cff),
                            1.00f to Color(0xff9b5cff).copy(alpha = 0f),
                        )
                    active ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xff4f66f5).copy(alpha = 0f),
                            0.12f to Color(0xff4f66f5),
                            0.38f to Color(0xff00a8e8),
                            0.66f to Color(0xff30c2f5),
                            0.88f to Color(0xff009cd8),
                            1.00f to Color(0xff009cd8).copy(alpha = 0f),
                        )
                    else ->
                        Brush.horizontalGradient(
                            0.00f to Color(0xff00a6e6).copy(alpha = 0f),
                            0.13f to Color(0xff00a6e6),
                            0.40f to Color(0xff4684ff),
                            0.66f to Color(0xffc83ce8),
                            0.88f to Color(0xff7c4cf0),
                            1.00f to Color(0xff7c4cf0).copy(alpha = 0f),
                        )
                }

            val glowWideA = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
            val companionA = Stroke(0.95.dp.toPx(), cap = StrokeCap.Round)
            val coreA = Stroke(1.65.dp.toPx(), cap = StrokeCap.Round)

            val glowWideB = Stroke(6.5.dp.toPx(), cap = StrokeCap.Round)
            val companionB = Stroke(0.95.dp.toPx(), cap = StrokeCap.Round)
            val coreB = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)

            val counterGlowAlpha = if (isDark) (if (active) 0.24f else 0.18f) else (if (active) 0.22f else 0.16f)
            val counterCompanionAlpha = if (isDark) (if (active) 0.54f else 0.44f) else (if (active) 0.54f else 0.46f)
            val counterCoreAlpha = if (isDark) (if (active) 0.94f else 0.86f) else (if (active) 0.92f else 0.86f)
            val forwardGlowAlpha = if (isDark) (if (active) 0.30f else 0.24f) else (if (active) 0.26f else 0.22f)
            val forwardCompanionAlpha = if (isDark) (if (active) 0.58f else 0.48f) else (if (active) 0.58f else 0.50f)
            val forwardCoreAlpha = if (isDark) (if (active) 0.96f else 0.92f) else (if (active) 0.95f else 0.90f)

            fun appendSmoothStrand(path: Path, spec: HeroWaveRibbonSpec, t: Double) {
                var prevX = xTable[0]
                var prevY = evaluateHeroWaveYWithEnv(uTable[0], envTable[0], t, centerY, baseAmp, spec)
                path.moveTo(prevX, prevY)
                for (i in 1 until sampleCount) {
                    val x = xTable[i]
                    val y = evaluateHeroWaveYWithEnv(uTable[i], envTable[i], t, centerY, baseAmp, spec)
                    path.quadraticTo(prevX, prevY, (prevX + x) * 0.5f, (prevY + y) * 0.5f)
                    prevX = x
                    prevY = y
                }
                val lastX = xTable[sampleCount]
                val lastY =
                    evaluateHeroWaveYWithEnv(
                        uTable[sampleCount],
                        envTable[sampleCount],
                        t,
                        centerY,
                        baseAmp,
                        spec,
                    )
                path.quadraticTo(prevX, prevY, lastX, lastY)
            }

            onDrawBehind {
                val t = elapsedSec()
                leadForward.rewind()
                appendSmoothStrand(leadForward, HERO_WAVE_SPECS[0], t)
                companionsForward.rewind()
                appendSmoothStrand(companionsForward, HERO_WAVE_SPECS[1], t)
                appendSmoothStrand(companionsForward, HERO_WAVE_SPECS[2], t)

                leadCounter.rewind()
                appendSmoothStrand(leadCounter, HERO_WAVE_SPECS[3], t)
                companionsCounter.rewind()
                appendSmoothStrand(companionsCounter, HERO_WAVE_SPECS[4], t)
                appendSmoothStrand(companionsCounter, HERO_WAVE_SPECS[5], t)

                // Counter-flowing ribbon (back layer): soft halo + braided filaments + lead crest.
                drawPath(leadCounter, counterBrush, alpha = counterGlowAlpha, style = glowWideB)
                drawPath(companionsCounter, counterBrush, alpha = counterCompanionAlpha, style = companionB)
                drawPath(leadCounter, counterBrush, alpha = counterCoreAlpha, style = coreB)

                // Forward-flowing ribbon (front layer): soft halo + braided filaments + lead crest.
                drawPath(leadForward, forwardBrush, alpha = forwardGlowAlpha, style = glowWideA)
                drawPath(companionsForward, forwardBrush, alpha = forwardCompanionAlpha, style = companionA)
                drawPath(leadForward, forwardBrush, alpha = forwardCoreAlpha, style = coreA)
            }
        }
    )
}

/** Conic cyan→violet→magenta ring with a soft stroked glow; cached as a GPU bitmap and rotated. */
@Composable
private fun HeroGlowRing(starting: Boolean, isDark: Boolean, modifier: Modifier) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
            val key = HeroDialBitmapKey(w, h, density.toRawBits(), starting, isDark)
            val bmp = heroRingCache.getOrCreate(key) {
                val bitmap = ImageBitmap(w, h)
                val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
                val drawSize = Size(w.toFloat(), h.toFloat())
                CanvasDrawScope().draw(
                    density = this,
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = drawSize,
                ) {
                    val unit = drawSize.minDimension / HomeDialMetrics.PORTAL_DP
                    val center = Offset(drawSize.width / 2f, drawSize.height / 2f)
                    val ringColors =
                        if (isDark) listOf(HomeHero.Cyan, HomeHero.Electric, HomeHero.Purple, HomeHero.Magenta, HomeHero.Cyan)
                        else listOf(Color(0xff12bce8), HomeHero.Electric, Color(0xff6f3ce0), Color(0xffd63ce8), Color(0xff12bce8))
                    val ring = Brush.sweepGradient(ringColors, center)
                    val arcRadius = HomeDialMetrics.ARC_RADIUS_DP * unit
                    val arcTopLeft = center - Offset(arcRadius, arcRadius)
                    val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
                    val glowWide = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
                    val glowMid = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
                    val core = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round)
                    val thin = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round)
                    val sweep = if (starting) 100f else 255f
                    drawArc(ring, 45f, sweep, false, arcTopLeft, arcSize, style = glowWide, alpha = .12f)
                    drawArc(ring, 45f, sweep, false, arcTopLeft, arcSize, style = glowMid, alpha = .25f)
                    drawArc(ring, 45f, sweep, false, arcTopLeft, arcSize, style = core)
                    drawArc(ring, 320f, 58f, false, arcTopLeft, arcSize, style = thin, alpha = .85f)
                }
                bitmap.prepareToDraw()
                bitmap
            }
            val dstSize = IntSize(w, h)
            onDrawBehind {
                drawImage(image = bmp, dstSize = dstSize, filterQuality = FilterQuality.Medium)
            }
        }
    )
}

/** Static dial base: rings, ticks and glass face; cached as a crisp GPU bitmap. */
@Composable
private fun ConnectionDial(active: Boolean, isDark: Boolean, modifier: Modifier = Modifier) {
    val color =
        when {
            isDark && active -> HomeHero.Cyan
            isDark -> Color(0xffb9a8ff)
            active -> Color(0xff0c9ed6)
            else -> Color(0xff6258c4)
        }
    val ice = HomeHero.Text
    val fill =
        when {
            isDark && active -> listOf(Color(0xff7af0ff), HomeHero.Electric, HomeHero.Purple)
            isDark -> listOf(Color(0xff4a4f86), Color(0xff2a2d5e), Color(0xff191b3f))
            active -> listOf(Color(0xff5adcf5), HomeHero.Electric, Color(0xff6a39d6))
            else -> listOf(Color(0xff585da8), Color(0xff3a3e80), Color(0xff262a62))
        }

    Spacer(
        modifier.drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
            val key = HeroDialBitmapKey(w, h, density.toRawBits(), active, isDark)
            val bmp = heroDialBaseCache.getOrCreate(key) {
                val bitmap = ImageBitmap(w, h)
                val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
                val drawSize = Size(w.toFloat(), h.toFloat())
                CanvasDrawScope().draw(
                    density = this,
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = drawSize,
                ) {
                    val unit = drawSize.minDimension / HomeDialMetrics.PORTAL_DP
                    val faceRadius = HomeDialMetrics.FACE_RADIUS_DP * unit
                    val center = Offset(drawSize.width / 2f, drawSize.height / 2f)
                    val majorMarks = Path()
                    val minorMarks = Path()
                    val tickInner = HomeDialMetrics.TICK_INNER_DP * unit
                    val tickMinorOuter = HomeDialMetrics.TICK_MINOR_OUTER_DP * unit
                    val tickMajorOuter = HomeDialMetrics.TICK_MAJOR_OUTER_DP * unit
                    for (i in 0 until 36) {
                        val angle = i * PI.toFloat() / 18f
                        val direction = Offset(cos(angle), sin(angle))
                        val major = i % 3 == 0
                        val mark = if (major) majorMarks else minorMarks
                        val start = center + direction * tickInner
                        val end = center + direction * if (major) tickMajorOuter else tickMinorOuter
                        mark.moveTo(start.x, start.y)
                        mark.lineTo(end.x, end.y)
                    }
                    val ringStroke = Stroke(1.dp.toPx())
                    val dialFill =
                        Brush.radialGradient(
                            fill,
                            center - Offset(faceRadius * .32f, faceRadius * .61f),
                            faceRadius * 1.7f,
                        )
                    val dialRim = Brush.sweepGradient(listOf(HomeHero.Cyan, HomeHero.Magenta, HomeHero.Cyan), center)
                    val dialStroke = Stroke(1.4.dp.toPx())
                    val innerBevelRadius = faceRadius - HomeDialMetrics.INNER_BEVEL_INSET_DP * unit
                    val baseRingAlpha = if (isDark) .26f else .28f
                    val minorTickColor = if (isDark) ice.copy(.22f) else color.copy(.32f)
                    HomeDialMetrics.RING_RADII_DP.forEachIndexed { i, radiusDp ->
                        drawCircle(
                            color.copy(baseRingAlpha - .06f * i),
                            radiusDp * unit,
                            style = ringStroke,
                        )
                    }
                    drawPath(majorMarks, color.copy(.7f), style = ringStroke)
                    drawPath(minorMarks, minorTickColor, style = ringStroke)
                    drawCircle(dialFill, faceRadius)
                    drawCircle(dialRim, faceRadius, style = dialStroke, alpha = .7f)
                    drawCircle(ice.copy(.14f), innerBevelRadius, style = ringStroke)
                }
                bitmap.prepareToDraw()
                bitmap
            }
            val dstSize = IntSize(w, h)
            onDrawBehind {
                drawImage(image = bmp, dstSize = dstSize, filterQuality = FilterQuality.None)
            }
        }
    )
}

@Composable
private fun ConnectionClock(duration: LongState) {
    Text(
        clock(duration.longValue),
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Light,
        letterSpacing = 1.sp,
        color = HomeHero.Text,
    )
}

/** Format a duration in seconds as HH:MM:SS. */
fun clock(s: Long) = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)

/** Counter increase since [before], or -1 when unknown. */
fun delta(now: Long, before: Long) = if (now < 0 || before < 0) -1L else max(0L, now - before)

/** Human-readable byte count (B/KB/MB/GB). */
fun bytes(n: Long): String {
    if (n < 0) return "—"
    val i =
        when {
            n >= 1073741824L -> 3
            n >= 1048576L -> 2
            n >= 1024L -> 1
            else -> 0
        }
    return if (i == 0) "$n B"
    else
        String.format(
            Locale.US,
            "%.1f %s",
            n.toDouble() / 1024.0.pow(i),
            listOf("B", "KB", "MB", "GB")[i],
        )
}

@Composable
private fun HomePreviewHost(
    isDark: Boolean,
    session: Session = Session(),
    serverLock: Boolean = true,
    autoUpdateAndPing: Boolean = true,
    launchSync: LaunchSyncPhase = LaunchSyncPhase.IDLE,
) {
    val accent = if (isDark) swatches[DEFAULT_ACCENT] else lightAccents[DEFAULT_ACCENT]
    val bg = if (isDark) Color(0xff080a14) else Color(0xfff4f6fb)
    val fg = if (isDark) Color(0xfff5f7ff) else Color(0xff141826)
    val grad =
        if (isDark) listOf(Color(0xff101426), bg, Color(0xff0a0c17))
        else listOf(Color(0xffe8ecfa), bg, Color(0xffe6ebf5))
    val prevDark = remember { darkTheme }
    SideEffect { darkTheme = isDark }
    DisposableEffect(Unit) { onDispose { darkTheme = prevDark } }
    MaterialTheme(
        colorScheme =
            if (isDark) darkColorScheme(primary = accent, onBackground = fg)
            else lightColorScheme(primary = accent, onBackground = fg)
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(grad))) {
                Home(
                    Profile(policy = Policy(motion = false, serverLock = serverLock, autoUpdateAndPing = autoUpdateAndPing)),
                    session,
                    false,
                    {},
                    {},
                    autoUpdateAndPing = autoUpdateAndPing,
                    launchSync = launchSync,
                )
            }
        }
    }
}

@Preview(name = "393dp Light", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 360)
@Composable
private fun HomePreview() {
    HomePreviewHost(isDark = false)
}

@Preview(name = "393dp Light Lock Off", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 360)
@Composable
private fun HomePreviewLockOff() {
    HomePreviewHost(isDark = false, serverLock = false, autoUpdateAndPing = false)
}

@Preview(name = "393dp Light Disconnect Note", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 400)
@Composable
private fun HomePreviewDisconnectMessage() {
    HomePreviewHost(
        isDark = false,
        serverLock = true,
        session = Session(problem = "Locked server \"Germany\" could not reconnect. VPN disconnected."),
    )
}

@Preview(name = "393dp Light Connected", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 360)
@Composable
private fun HomePreviewConnected() {
    HomePreviewHost(isDark = false, session = Session(phase = Phase.ON), autoUpdateAndPing = true)
}

@Preview(name = "393dp Dark", showBackground = true, backgroundColor = 0xff080a14, widthDp = 393, heightDp = 360)
@Composable
private fun HomePreviewDark() {
    HomePreviewHost(isDark = true)
}

@Preview(name = "393dp Dark Lock Off", showBackground = true, backgroundColor = 0xff080a14, widthDp = 393, heightDp = 400)
@Composable
private fun HomePreviewDarkLockOff() {
    HomePreviewHost(
        isDark = true,
        serverLock = false,
        autoUpdateAndPing = false,
        session = Session(disconnectNote = "Switched to France (Germany unavailable)."),
    )
}

@Preview(name = "350dp Light", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 350, heightDp = 380)
@Composable
private fun HomePreviewBreakpoint350() {
    HomePreviewHost(
        isDark = false,
        session = Session(phase = Phase.STARTING, disconnectNote = "Stabilizing connection…"),
        autoUpdateAndPing = true,
    )
}

@Preview(name = "320dp Light", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 320, heightDp = 390)
@Composable
private fun HomePreviewCompact() {
    HomePreviewHost(isDark = false, launchSync = LaunchSyncPhase.UPDATING)
}

@Preview(name = "320dp Light 1.35x", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 320, heightDp = 440, fontScale = 1.35f)
@Composable
private fun HomePreviewCompactLargeFont() {
    HomePreviewHost(isDark = false, serverLock = false)
}

@Preview(name = "393dp Light 1.5x", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 440, fontScale = 1.5f)
@Composable
private fun HomePreviewLargeFont() {
    HomePreviewHost(isDark = false)
}

@Preview(name = "320dp Dark 1.35x", showBackground = true, backgroundColor = 0xff080a14, widthDp = 320, heightDp = 440, fontScale = 1.35f)
@Composable
private fun HomePreviewCompactDarkLargeFont() {
    HomePreviewHost(
        isDark = true,
        serverLock = true,
        autoUpdateAndPing = true,
        session = Session(problem = "Locked server \"Germany\" was deleted or is unavailable. VPN disconnected."),
    )
}
