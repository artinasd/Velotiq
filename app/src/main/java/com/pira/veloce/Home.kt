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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    killSwitchOn: Boolean? = false,
    onKillSwitch: () -> Unit = {},
) {
    val lang = LocalLang.current
    val node = p.current
    val phase = session.phase
    val active = phase == Phase.ON
    val duration = remember(session) { mutableLongStateOf(0L) }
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
    val action =
        when (phase) {
            Phase.ON -> "Tap to disconnect"
            Phase.STARTING -> "Tap to cancel"
            Phase.STOPPING -> "Closing tunnel"
            Phase.OFF ->
                if (node != null) "Tap to connect"
                else if (p.nodes.isEmpty()) "Import a server to begin" else "Choose a server"
        }
    val accent = tint
    val isDark = darkTheme
    val headerPalette = remember(isDark, accent) { homeHeaderPaletteFor(isDark, accent) }
    val lockPalette = remember(isDark, accent) { homeServerLockPaletteFor(isDark, accent) }
    val dotColor =
        when {
            active -> accent
            phase == Phase.STARTING -> Violet
            else -> Mist
        }

    Box(Modifier.fillMaxWidth()) {
        val portalSize = HomeDialMetrics.PORTAL_DP.dp
        Column(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            HomeTopBar(
                lang = lang,
                busy = busy,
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
                textColor = if (active) accent else Mist,
                rtl = langOf(lang).rtl,
                lang = lang,
                serverLocked = p.policy.serverLock,
                toggleEnabled = !busy,
                lockPalette = lockPalette,
                onToggleServerLock = onToggleServerLock,
                killSwitchOn = killSwitchOn,
                onKillSwitch = onKillSwitch,
            )
            ConnectionClock(duration)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.fillMaxWidth().height(portalSize),
                    contentAlignment = Alignment.Center,
                ) {
                    ConnectionDial(active, phase == Phase.STARTING, Modifier.matchParentSize())
                    Box(
                        Modifier.size(HomeDialMetrics.FACE_DIAMETER_DP.dp)
                            .clip(CircleShape)
                            .clickable(
                                enabled = !busy && phase != Phase.STOPPING,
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
                                tint = if (active) OnTint else accent,
                                modifier = Modifier.size(HomeDialMetrics.POWER_ICON_DP.dp),
                            )
                        }
                    }
                }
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
                val showPing = active && remember(p, session.sourceId, session.id) {
                    p.findNode(session.sourceId, session.id)?.second?.let {
                        !VpnProfiles.hasNoDelayTest(it)
                    } == true
                }
                if (!showPing)
                    Text(
                        tr(lang, action),
                        color = if (active) accent else Ice,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeStatusBar(
    statusText: String,
    dotColor: Color,
    textColor: Color,
    rtl: Boolean,
    lang: String,
    serverLocked: Boolean,
    toggleEnabled: Boolean,
    lockPalette: HomeServerLockPalette,
    onToggleServerLock: (Boolean) -> Unit,
    killSwitchOn: Boolean?,
    onKillSwitch: () -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Row(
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
                    label = tr(lang, "Kill switch"),
                    icon = if (killSwitchOn == true) Icons.Outlined.GppGood else Icons.Outlined.Shield,
                    checked = killSwitchOn,
                    enabled = true,
                    lang = lang,
                    palette = lockPalette,
                    onToggle = { onKillSwitch() },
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
            Image(
                painter = painterResource(R.drawable.arq_icon),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 32.dp, height = 34.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "Arq",
                    fontFamily = HomeBrandTitleFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    lineHeight = 26.sp,
                    letterSpacing = (-0.5).sp,
                    color = Ice,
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
                tint = if (!busy) palette.mutedGlyph else palette.mutedGlyph.copy(alpha = 0.45f),
                modifier = Modifier.size(19.dp),
            )
        }
        IconButton(onClick = onQrImport, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Box(
                Modifier.size(34.dp)
                    .clip(CircleShape)
                    .background(if (!busy) palette.qrFill else palette.qrFill.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        if (!busy) palette.qrBorder else palette.qrBorder.copy(alpha = 0.55f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.QrCodeScanner,
                    tr(lang, "Scan QR code"),
                    tint = if (!busy) palette.importGlyph else palette.importGlyph.copy(alpha = 0.45f),
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        IconButton(onClick = onQuickImport, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Box(
                Modifier.size(34.dp)
                    .clip(CircleShape)
                    .background(if (!busy) palette.plusFill else palette.plusFill.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        if (!busy) palette.plusBorder else palette.plusBorder.copy(alpha = 0.55f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Add,
                    tr(lang, "Paste from clipboard"),
                    tint = if (!busy) palette.importGlyph else palette.importGlyph.copy(alpha = 0.45f),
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

    val accent = tint
    val violet = Violet
    val trackColor = Mist.copy(.28f)
    val innerColor = Ice.copy(.85f)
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

/** Static dial artwork. Paths and brushes change only with size or appearance. */
@Composable
private fun ConnectionDial(active: Boolean, starting: Boolean, modifier: Modifier = Modifier) {
    val accent = tint
    val violet = Violet
    val color = if (active) accent else violet
    val ice = Ice
    val mist = Mist
    val fill = when {
        active -> listOf(ice, accent, accent.copy(.86f))
        darkTheme -> listOf(Color(0xff313550), Color(0xff191e35), Color(0xff0f1221))
        else -> listOf(Color(0xffdfe6f5), Color(0xffcdd8ee), Color(0xffb9c8e4))
    }

    Spacer(
        modifier.graphicsLayer().drawWithCache {
            val unit = size.minDimension / HomeDialMetrics.PORTAL_DP
            val waveRef = size.minDimension * HomeDialMetrics.WAVE_REF_RATIO
            val faceRadius = HomeDialMetrics.FACE_RADIUS_DP * unit
            val center = Offset(size.width / 2f, size.height / 2f)
            val surroundingGlow = Brush.radialGradient(
                listOf(color.copy(.32f), color.copy(.09f), Color.Transparent),
                center, waveRef * 2.25f,
            )
            val waveTint = Brush.horizontalGradient(
                listOf(Color.Transparent, violet.copy(.22f), color.copy(.10f), accent.copy(.24f), Color.Transparent)
            )
            val waves = Path().apply {
                for (strand in 0..11) {
                    val j = strand / 11f
                    for (i in 0..56) {
                        val x = i * size.width / 56f
                        val z = (x - center.x) / waveRef
                        val bend = (.19f + .41f * j) * sin(z * 2.4f + .75f + j * 2.1f)
                        val y = center.y + waveRef * (bend + (j - .5f) * .49f + .14f * cos(z * 4.6f - .75f))
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
            }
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
            val waveStroke = Stroke(.72.dp.toPx())
            val ringStroke = Stroke(1.dp.toPx())
            val dialFill =
                Brush.radialGradient(fill, center - Offset(faceRadius * .32f, faceRadius * .61f), faceRadius * 1.7f)
            val dialRim = Brush.sweepGradient(listOf(accent, violet, accent))
            val dialStroke = Stroke(1.8.dp.toPx())
            val innerBevelRadius = faceRadius - HomeDialMetrics.INNER_BEVEL_INSET_DP * unit
            val arcRadius = HomeDialMetrics.ARC_RADIUS_DP * unit
            val arcTopLeft = center - Offset(arcRadius, arcRadius)
            val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
            val outerArc = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            val innerArc = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                drawCircle(surroundingGlow, waveRef * 2.25f)
                drawPath(waves, waveTint, style = waveStroke)
                HomeDialMetrics.RING_RADII_DP.forEachIndexed { i, radiusDp ->
                    drawCircle(
                        color.copy(.14f - .035f * i),
                        radiusDp * unit,
                        style = ringStroke,
                    )
                }
                drawPath(majorMarks, color.copy(.7f), style = ringStroke)
                drawPath(minorMarks, mist.copy(.24f), style = ringStroke)
                drawCircle(dialFill, faceRadius)
                drawCircle(dialRim, faceRadius, style = dialStroke)
                drawCircle(ice.copy(.12f), innerBevelRadius, style = ringStroke)
                drawArc(dialRim, 45f, if (starting) 100f else 255f, false, arcTopLeft, arcSize, style = outerArc)
                drawArc(dialRim, 320f, 58f, false, arcTopLeft, arcSize, style = innerArc)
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
    killSwitchOn: Boolean = false,
) {
    val accent = if (isDark) swatches[DEFAULT_ACCENT] else lightAccents[DEFAULT_ACCENT]
    val bg = if (isDark) Color(0xff080a14) else Color(0xfff4f6fb)
    val fg = if (isDark) Color(0xfff5f7ff) else Color(0xff141826)
    val grad =
        if (isDark) listOf(Color(0xff101426), bg, Color(0xff0a0c17))
        else listOf(Color(0xffeef2fa), bg, Color(0xffe6ebf5))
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
                    Profile(policy = Policy(motion = false, serverLock = serverLock)),
                    session,
                    false,
                    {},
                    {},
                    killSwitchOn = killSwitchOn,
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
    HomePreviewHost(isDark = false, serverLock = false)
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
    HomePreviewHost(isDark = false, session = Session(phase = Phase.ON), killSwitchOn = true)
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
        session = Session(disconnectNote = "Switched to France (Germany unavailable)."),
    )
}

@Preview(name = "350dp Light", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 350, heightDp = 380)
@Composable
private fun HomePreviewBreakpoint350() {
    HomePreviewHost(
        isDark = false,
        session = Session(phase = Phase.STARTING, disconnectNote = "Stabilizing connection…"),
        killSwitchOn = true,
    )
}

@Preview(name = "320dp Light", showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 320, heightDp = 390)
@Composable
private fun HomePreviewCompact() {
    HomePreviewHost(isDark = false)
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
        killSwitchOn = true,
        session = Session(problem = "Locked server \"Germany\" was deleted or is unavailable. VPN disconnected."),
    )
}
