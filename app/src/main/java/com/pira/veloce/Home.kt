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
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
                if (p.policy.serviceMode == "proxy") "Proxy active"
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
    Box(Modifier.fillMaxWidth()) {
        val portalSize = 176.dp
        Column(
            Modifier.fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ac = tint
                Canvas(Modifier.size(30.dp)) {
                    val w = size.width
                    drawPath(
                        Path().apply {
                            moveTo(0f, w * .16f)
                            lineTo(w * .27f, w * .22f)
                            lineTo(w * .50f, w * .65f)
                            lineTo(w * .76f, w * .18f)
                            lineTo(w, w * .10f)
                            lineTo(w * .56f, w * .94f)
                            lineTo(w * .44f, w * .94f)
                            close()
                        },
                        Brush.linearGradient(listOf(ac, Violet)),
                    )
                    drawPath(
                        Path().apply {
                            moveTo(.38f * w, .18f * w)
                            lineTo(.63f * w, .13f * w)
                            lineTo(.5f * w, .41f * w)
                            close()
                        },
                        Violet,
                    )
                }
                Text(
                    tr(lang, "Veloce"),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = if (langOf(lang).rtl) 0.sp else (-.8).sp,
                    modifier = Modifier.padding(start = 9.dp).weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoundIcon(Icons.Outlined.Add, "Paste from clipboard", onClick = onQuickImport, enabled = !busy)
                    RoundIcon(Icons.Outlined.QrCodeScanner, "Scan QR code", onClick = onQrImport, enabled = !busy)
                    RoundIcon(Icons.Outlined.MoreHoriz, "More options", onClick = onAdd, enabled = !busy)
                }
            }
            Row(
                Modifier.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            ) {
                Row(
                    Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(7.dp)
                            .background(
                                when {
                                    active -> tint
                                    phase == Phase.STARTING -> Violet
                                    else -> Mist
                                },
                                CircleShape,
                            )
                    )
                    Text(
                        tr(lang, status).uppercase(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) tint else Mist,
                        letterSpacing = if (langOf(lang).rtl) 0.sp else 2.sp,
                    )
                }
                ConnectionClock(duration)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.fillMaxWidth().height(portalSize),
                    contentAlignment = Alignment.Center,
                ) {
                    ConnectionDial(active, phase == Phase.STARTING, Modifier.matchParentSize())
                    Box(
                        Modifier.size(portalSize * .52f)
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
                                Modifier.fillMaxSize(.58f),
                            )
                        } else {
                            Icon(
                                Icons.Outlined.PowerSettingsNew,
                                tr(lang, action),
                                tint = if (active) OnTint else tint,
                                modifier = Modifier.fillMaxSize(.46f),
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
                val showPing =
                    active && node != null && session.id == node.id &&
                        !VpnProfiles.hasNoDelayTest(node)
                if (!showPing)
                    Text(
                        tr(lang, action),
                        color = if (active) tint else Ice,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                if (showPing) {
                    val label =
                        ping?.label?.let { trMessage(lang, it) }
                            ?: tr(lang, "Testing…")
                    Row(
                        Modifier.clip(RoundedCornerShape(999.dp))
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
                            tint = if (ping?.problem != null) Coral else tint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            tr(lang, "Ping") + " · " + label,
                            color =
                                when {
                                    ping?.problem != null -> Coral
                                    ping?.median != null && ping.median > 500 ->
                                        Violet
                                    else -> tint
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
            val r = size.minDimension * .265f
            val center = Offset(size.width / 2f, size.height / 2f)
            val surroundingGlow = Brush.radialGradient(
                listOf(color.copy(.32f), color.copy(.09f), Color.Transparent),
                center, r * 2.25f,
            )
            val waveTint = Brush.horizontalGradient(
                listOf(Color.Transparent, violet.copy(.22f), color.copy(.10f), accent.copy(.24f), Color.Transparent)
            )
            val waves = Path().apply {
                for (strand in 0..11) {
                    val j = strand / 11f
                    for (i in 0..56) {
                        val x = i * size.width / 56f
                        val z = (x - center.x) / r
                        val bend = (.19f + .41f * j) * sin(z * 2.4f + .75f + j * 2.1f)
                        val y = center.y + r * (bend + (j - .5f) * .49f + .14f * cos(z * 4.6f - .75f))
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
            }
            val majorMarks = Path()
            val minorMarks = Path()
            for (i in 0 until 36) {
                val angle = i * PI.toFloat() / 18f
                val direction = Offset(cos(angle), sin(angle))
                val major = i % 3 == 0
                val mark = if (major) majorMarks else minorMarks
                val start = center + direction * (r * 1.35f)
                val end = center + direction * (r * if (major) 1.42f else 1.38f)
                mark.moveTo(start.x, start.y)
                mark.lineTo(end.x, end.y)
            }
            val waveStroke = Stroke(.72.dp.toPx())
            val ringStroke = Stroke(1.dp.toPx())
            val dialFill = Brush.radialGradient(fill, center - Offset(r * .32f, r * .61f), r * 1.7f)
            val dialRim = Brush.sweepGradient(listOf(accent, violet, accent))
            val dialStroke = Stroke(1.8.dp.toPx())
            val arcRadius = r * 1.13f
            val arcTopLeft = center - Offset(arcRadius, arcRadius)
            val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
            val outerArc = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            val innerArc = Stroke(1.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                drawCircle(surroundingGlow, r * 2.25f)
                drawPath(waves, waveTint, style = waveStroke)
                for (i in 0..2) drawCircle(
                    color.copy(.14f - .035f * i), r * (1.22f + .24f * i), style = ringStroke,
                )
                drawPath(majorMarks, color.copy(.7f), style = ringStroke)
                drawPath(minorMarks, mist.copy(.24f), style = ringStroke)
                drawCircle(dialFill, r)
                drawCircle(dialRim, r, style = dialStroke)
                drawCircle(ice.copy(.12f), r * .93f, style = ringStroke)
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

@Preview(showBackground = true, backgroundColor = 0xfff4f6fb, widthDp = 393, heightDp = 760)
@Composable
private fun HomePreview() {
    val accent = accentFor(DEFAULT_ACCENT)
    MaterialTheme(colorScheme = if (darkTheme) darkColorScheme(primary = accent, onBackground = Ice) else lightColorScheme(primary = accent, onBackground = Ice)) {
        CompositionLocalProvider(LocalContentColor provides Ice) {
            Home(Profile(policy = Policy(motion = false)), Session(), false, {}, {})
        }
    }
}
