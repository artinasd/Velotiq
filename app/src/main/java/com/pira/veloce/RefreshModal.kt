/**
 * Animated modal dialog for subscription profile refresh progress and outcome.
 */
package com.pira.veloce

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

@Composable
fun ProfileRefreshModal(
    state: RefreshModalState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    val lang = LocalLang.current
    val running = state.phase == RefreshPhase.RUNNING
    val successColor = if (darkTheme) Color(0xff4ade80) else Color(0xff16a34a)
    val warnColor = if (darkTheme) Color(0xfffbbf24) else Color(0xffd97706)
    val badgeOnColor = if (darkTheme) OnAccent else Color.White
    val haloAlpha = if (darkTheme) 0.16f else 0.11f

    val haloColor by animateColorAsState(
        targetValue =
            when (state.phase) {
                RefreshPhase.RUNNING -> tint.copy(alpha = haloAlpha)
                RefreshPhase.SUCCESS -> successColor.copy(alpha = haloAlpha)
                RefreshPhase.PARTIAL -> warnColor.copy(alpha = haloAlpha)
                RefreshPhase.FAILED -> Coral.copy(alpha = haloAlpha)
            },
        animationSpec = tween(280),
        label = "RefreshHaloColor",
    )

    val targetProgress =
        ((state.completed + 0.15f) / state.total.coerceAtLeast(1)).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "RefreshProgress",
    )

    LaunchedEffect(state.phase, state.outcomes) {
        if (state.phase == RefreshPhase.SUCCESS) {
            delay(if (state.total > 1) 2400L else 1800L)
            onDismiss()
        }
    }

    Dialog(
        onDismissRequest = { if (running) onCancel() else onDismiss() },
        properties =
            DialogProperties(
                dismissOnBackPress = true,
                dismissOnClickOutside = !running,
                usePlatformDefaultWidth = false,
            ),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = 24.dp),
            shape = RoundedCornerShape(28.dp),
            color = Panel,
            border = BorderStroke(1.dp, Line),
            shadowElevation = if (darkTheme) 0.dp else 10.dp,
        ) {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                        .padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier.size(72.dp).clip(CircleShape).background(haloColor),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = state.phase,
                        transitionSpec = {
                            (fadeIn(tween(240)) +
                                scaleIn(
                                    initialScale = 0.82f,
                                    animationSpec =
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                )) togetherWith
                                (fadeOut(tween(150)) +
                                    scaleOut(targetScale = 0.88f, animationSpec = tween(150)))
                        },
                        label = "RefreshHero",
                    ) { phase ->
                        when (phase) {
                            RefreshPhase.RUNNING ->
                                Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(56.dp),
                                        strokeWidth = 3.dp,
                                        color = tint,
                                        trackColor = tint.copy(alpha = 0.16f),
                                    )
                                    Icon(
                                        Icons.Outlined.Sync,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            RefreshPhase.SUCCESS ->
                                Box(
                                    modifier =
                                        Modifier.size(44.dp)
                                            .clip(CircleShape)
                                            .background(successColor),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = badgeOnColor,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                            RefreshPhase.PARTIAL ->
                                Box(
                                    modifier =
                                        Modifier.size(44.dp)
                                            .clip(CircleShape)
                                            .background(warnColor),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.PriorityHigh,
                                        contentDescription = null,
                                        tint = badgeOnColor,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            RefreshPhase.FAILED ->
                                Box(
                                    modifier =
                                        Modifier.size(44.dp).clip(CircleShape).background(Coral),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = null,
                                        tint = badgeOnColor,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                        }
                    }
                }

                val titleText =
                    when (state.phase) {
                        RefreshPhase.RUNNING ->
                            if (state.total > 1) "Updating profiles" else "Updating profile"
                        RefreshPhase.SUCCESS ->
                            if (state.total > 1) "Profiles updated" else "Profile updated"
                        RefreshPhase.PARTIAL -> "Partially updated"
                        RefreshPhase.FAILED -> "Update failed"
                    }
                Text(
                    tr(lang, titleText),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ice,
                    textAlign = TextAlign.Center,
                )

                when (state.phase) {
                    RefreshPhase.RUNNING -> {
                        if (state.total == 1) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    state.currentName,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Ice,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    tr(lang, "Fetching latest servers…"),
                                    fontSize = 13.sp,
                                    color = Mist,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            val step = (state.completed + 1).coerceAtMost(state.total)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "$step ${tr(lang, "of")} ${state.total}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = tint,
                                )
                                if (state.currentName.isNotBlank()) {
                                    Text(
                                        state.currentName,
                                        fontSize = 14.sp,
                                        color = Mist,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { animatedProgress },
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .padding(top = 4.dp)
                                            .height(5.dp)
                                            .clip(CircleShape),
                                    color = tint,
                                    trackColor = Line,
                                )
                            }
                        }
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(tr(lang, "Cancel"), color = Mist)
                        }
                    }

                    RefreshPhase.SUCCESS -> {
                        if (state.total == 1 && state.outcomes.size == 1) {
                            val o = state.outcomes.first()
                            Text(
                                o.name,
                                fontSize = 14.sp,
                                color = Mist,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            val diff = o.serverCount - o.previousCount
                            Row(
                                modifier =
                                    Modifier.clip(RoundedCornerShape(999.dp))
                                        .background(Ink.copy(alpha = 0.7f))
                                        .border(1.dp, Line, RoundedCornerShape(999.dp))
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "${o.serverCount} ${tr(lang, "servers")}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Ice,
                                )
                                if (o.previousCount > 0 && diff != 0) {
                                    Text(
                                        if (diff > 0) "+$diff" else "$diff",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (diff > 0) successColor else Mist,
                                    )
                                }
                            }
                        } else {
                            val totalServers = state.outcomes.sumOf { it.serverCount }
                            Text(
                                "${state.outcomes.size} ${tr(lang, "profiles")} · $totalServers ${tr(lang, "servers")}",
                                fontSize = 13.sp,
                                color = Mist,
                                textAlign = TextAlign.Center,
                            )
                            RefreshOutcomeList(state.outcomes, successColor, compactSuccess = true)
                        }
                        FilledTonalButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(tr(lang, "Done"))
                        }
                    }

                    RefreshPhase.PARTIAL -> {
                        val okCount = state.outcomes.count { it.ok }
                        val failCount = state.outcomes.size - okCount
                        Text(
                            "$okCount ${tr(lang, "updated")} · $failCount ${tr(lang, "failed")}",
                            fontSize = 13.sp,
                            color = Mist,
                            textAlign = TextAlign.Center,
                        )
                        RefreshOutcomeList(state.outcomes, successColor, compactSuccess = false)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(tr(lang, "Close"))
                            }
                            Button(
                                onClick = onRetry,
                                modifier = Modifier.weight(1.25f).height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(tr(lang, "Retry failed"), maxLines = 1)
                            }
                        }
                    }

                    RefreshPhase.FAILED -> {
                        if (state.outcomes.size == 1) {
                            val o = state.outcomes.first()
                            Text(
                                o.name,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Ice,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            Box(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Coral.copy(alpha = if (darkTheme) 0.14f else 0.08f))
                                        .border(
                                            1.dp,
                                            Coral.copy(alpha = 0.35f),
                                            RoundedCornerShape(14.dp),
                                        )
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    trMessage(lang, o.error ?: "Could not update profile."),
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    color = Coral,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            Text(
                                "${tr(lang, "All")} ${state.total} ${tr(lang, "profiles failed to update")}",
                                fontSize = 13.sp,
                                color = Mist,
                                textAlign = TextAlign.Center,
                            )
                            RefreshOutcomeList(state.outcomes, successColor, compactSuccess = false)
                        }
                        Text(
                            tr(lang, "Your saved servers were kept."),
                            fontSize = 12.sp,
                            color = Mist,
                            textAlign = TextAlign.Center,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(tr(lang, "Close"))
                            }
                            Button(
                                onClick = onRetry,
                                modifier = Modifier.weight(1.25f).height(46.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(tr(lang, "Retry"), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RefreshOutcomeList(
    outcomes: List<SourceRefreshOutcome>,
    successColor: Color,
    compactSuccess: Boolean,
) {
    val lang = LocalLang.current
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(max = 176.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Ink.copy(alpha = if (darkTheme) 0.55f else 0.7f))
                .border(1.dp, Line, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState()),
    ) {
        outcomes.forEachIndexed { index, o ->
            if (index > 0) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    if (o.ok) Icons.Outlined.Check else Icons.Outlined.Close,
                    contentDescription = null,
                    tint = if (o.ok) successColor else Coral,
                    modifier = Modifier.size(16.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        o.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Ice,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!o.ok && !o.error.isNullOrBlank()) {
                        Text(
                            trMessage(lang, o.error),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = Coral,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (o.ok) {
                    Text(
                        if (compactSuccess) "${o.serverCount}"
                        else "${o.serverCount} ${tr(lang, "servers")}",
                        fontSize = 12.sp,
                        color = Mist,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
