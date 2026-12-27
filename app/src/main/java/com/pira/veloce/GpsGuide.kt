package com.pira.veloce

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

private enum class PhoneFamily(val label: String, val unlock: String, val developerMenu: String) {
    STANDARD("Pixel / Motorola / Nokia / Sony", "standard_unlock", "standard_menu"),
    SAMSUNG("Samsung (One UI)", "samsung_unlock", "samsung_menu"),
    XIAOMI("Xiaomi / Redmi / POCO (MIUI / HyperOS)", "xiaomi_unlock", "xiaomi_menu"),
    HUAWEI("Huawei / Honor (EMUI / MagicOS)", "huawei_unlock", "huawei_menu"),
    OPPO("OPPO / realme / OnePlus (ColorOS / OxygenOS)", "oppo_unlock", "oppo_menu"),
    VIVO("vivo / iQOO (Funtouch OS / OriginOS)", "vivo_unlock", "vivo_menu"),
    OTHER("ASUS / LG / Nothing", "other_unlock", "standard_menu"),
}

private fun phoneFamily(): PhoneFamily {
    val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase(Locale.ROOT)
    return when {
        "samsung" in brand -> PhoneFamily.SAMSUNG
        listOf("xiaomi", "redmi", "poco").any { it in brand } -> PhoneFamily.XIAOMI
        listOf("huawei", "honor").any { it in brand } -> PhoneFamily.HUAWEI
        listOf("oppo", "realme", "oneplus").any { it in brand } -> PhoneFamily.OPPO
        listOf("vivo", "iqoo").any { it in brand } -> PhoneFamily.VIVO
        listOf("asus", "lge", "nothing").any { it in brand } -> PhoneFamily.OTHER
        else -> PhoneFamily.STANDARD
    }
}

@Composable
private fun g(key: String) = gpsText(LocalLang.current, key)

private fun statusKey(status: GpsStatus): String = when (status) {
    GpsStatus.OFF -> "off"
    GpsStatus.NEEDS_PERMISSION -> "permission"
    GpsStatus.LOCATION_OFF -> "location_off"
    GpsStatus.READY -> "ready"
    GpsStatus.PROXY_ONLY -> "proxy"
    GpsStatus.WAITING_EXIT -> "waiting"
    GpsStatus.SYNCING -> "syncing"
    GpsStatus.ACTIVE -> "active"
    GpsStatus.DEGRADED -> "degraded"
    GpsStatus.RESTORING -> "restoring"
    GpsStatus.ERROR -> "error"
    GpsStatus.CLEANUP_REQUIRED -> "cleanup"
}

// Reserve the height of the longest runtime status at the current width,
// language and font scale. Only the displayed status enters accessibility.
@Composable
private fun GpsStatusText(status: GpsStatus, fontSize: TextUnit, lineHeight: TextUnit) {
    val lang = LocalLang.current
    val style = LocalTextStyle.current.copy(fontSize = fontSize, lineHeight = lineHeight)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val runtime = GpsStatus.entries.filter { it.setupComplete }
    val color = when (status) {
        GpsStatus.ACTIVE -> tint
        GpsStatus.DEGRADED, GpsStatus.ERROR, GpsStatus.CLEANUP_REQUIRED -> Coral
        else -> Mist
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val minimum = remember(lang, style, measurer, width, density) {
            runtime.maxOf { item ->
                measurer.measure(
                    text = gpsText(lang, statusKey(item)),
                    style = style,
                    constraints = Constraints(maxWidth = width),
                ).size.height
            }
        }
        Text(
            gpsText(lang, statusKey(status)),
            modifier = Modifier.fillMaxWidth().heightIn(min = with(density) { minimum.toDp() }),
            color = color,
            style = style,
        )
    }
}

private val GpsUiState.showControls: Boolean
    get() = enabled || status == GpsStatus.CLEANUP_REQUIRED || status == GpsStatus.RESTORING

/** The toggle in Settings. Explicit enable opens the full-screen setup page. */
@Composable
internal fun GpsSettingsCard(openGuide: () -> Unit) {
    val context = LocalContext.current
    val state by GpsSpoofing.state.collectAsStateWithLifecycle()
    CardBox {
        Toggle(g("title"), g("summary"), state.enabled) { enabled ->
            GpsSpoofing.setEnabled(context, enabled)
            if (enabled) openGuide()
        }
        if (state.showControls) {
            HorizontalDivider(color = Line)
            GpsStatusText(state.status, 13.sp, 19.sp)
        }
        if (state.showControls) {
            OutlinedButton(onClick = openGuide, modifier = Modifier.fillMaxWidth()) {
                Text(g("guide"))
            }
        }
    }
}

private fun openSettings(context: Context, action: String): Boolean =
    runCatching { context.startActivity(Intent(action)); true }.getOrElse {
        if (action == Settings.ACTION_SETTINGS) false
        else runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)); true }
            .getOrDefault(false)
    }

@Composable
private fun GuideStep(number: Int, title: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$number. $title", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(detail, color = Mist, fontSize = 14.sp, lineHeight = 21.sp)
    }
}

/** Full page; updates itself when the user returns from system Settings. */
@Composable
internal fun GpsGuide(back: () -> Unit) {
    val context = LocalContext.current
    val lang = LocalLang.current
    val state by GpsSpoofing.state.collectAsStateWithLifecycle()
    var familyName by rememberSaveable { mutableStateOf(phoneFamily().name) }
    val family = PhoneFamily.entries.firstOrNull { it.name == familyName } ?: phoneFamily()
    var familyMenu by remember { mutableStateOf(false) }
    var settingsFailed by rememberSaveable { mutableStateOf(false) }
    var showInstructions by rememberSaveable { mutableStateOf(false) }
    val success = state.enabled && state.status.setupComplete

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = back) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr(lang, "Back"))
            }
            Column(Modifier.weight(1f)) {
                Text(g("title"), fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
                Text(g("guide"), color = Mist, fontSize = 13.sp)
            }
        }
        CardBox {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    if (success) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
                    contentDescription = null,
                    tint = if (success) tint else Mist,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    if (!state.enabled && state.status == GpsStatus.OFF) tr(lang, "Disabled")
                    else g(if (success) "success_setup" else "setup"),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            GpsStatusText(state.status, 14.sp, 21.sp)
            // The exit label belongs to the connection, independent of provider retry state.
            state.exitLabel?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Mist, fontWeight = FontWeight.Bold)
            }
            if (success) {
                Button(onClick = back, modifier = Modifier.fillMaxWidth()) {
                    Text(g("done"))
                }
                TextButton(onClick = { showInstructions = !showInstructions },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(g(if (showInstructions) "hide_steps" else "show_steps"))
                }
            }
        }

        if (state.enabled) GpsLocationPermissionCard(state)

        if (!success || showInstructions) {
            if (state.showControls) {
                CardBox {
                    Label(g("phone"))
                    Text(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE,
                        fontSize = 13.sp, color = Mist)
                    Box {
                        OutlinedButton(
                            onClick = { familyMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(family.label + if (family == PhoneFamily.STANDARD || family == PhoneFamily.OTHER) " / " + g("other_phones") else "", Modifier.weight(1f))
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = familyMenu, onDismissRequest = { familyMenu = false }) {
                            PhoneFamily.entries.forEach { phone ->
                                DropdownMenuItem(
                                    text = { Text(phone.label + if (phone == PhoneFamily.STANDARD || phone == PhoneFamily.OTHER) " / " + g("other_phones") else "") },
                                    onClick = {
                                        familyName = phone.name
                                        familyMenu = false
                                    },
                                )
                            }
                        }
                    }
                    GuideStep(1, g("unlock"), g(family.unlock))
                    Text(g("pin"), fontSize = 13.sp, color = Mist, lineHeight = 19.sp)
                    OutlinedButton(
                        onClick = { settingsFailed = !openSettings(context, Settings.ACTION_SETTINGS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(g("open_settings")) }

                    HorizontalDivider(color = Line)
                    GuideStep(2, g("developer"), g(family.developerMenu))
                    Text(g("search"), color = Mist, fontSize = 13.sp, lineHeight = 19.sp)
                    Button(
                        onClick = {
                            settingsFailed = !openSettings(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(g("open_developer")) }

                    HorizontalDivider(color = Line)
                    GuideStep(3, g("select"), g("select_detail"))
                    GuideStep(4, g("location"), g("location_detail"))
                    OutlinedButton(
                        onClick = { settingsFailed = !openSettings(context, Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(g("open_location")) }
                    GuideStep(5, g("return"), g("return_detail"))
                    OutlinedButton(
                        onClick = { GpsSpoofing.refresh() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(g("check")) }
                    if (settingsFailed)
                        Text(g("settings_failed"), color = Coral, fontSize = 13.sp)
                }
                CardBox {
                    Label(g("troubleshoot"))
                    Text(g("troubleshoot_detail"), color = Mist, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
        }
        CardBox {
            Label(g("limitations"))
            Text(g("limitations_detail"), color = Mist, fontSize = 13.sp, lineHeight = 20.sp)
            Text(g("safety"), color = Mist, fontSize = 13.sp, lineHeight = 20.sp)
            Toggle(g("title"), "", state.enabled) { enabled ->
                GpsSpoofing.setEnabled(context, enabled)
                showInstructions = false
            }
            if (state.showControls) {
                Text(g("disable_detail"), color = Mist, fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
