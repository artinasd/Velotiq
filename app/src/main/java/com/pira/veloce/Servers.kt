/**
 * Server list screen with groups and delay results.
 * Adding servers (subscription, file/text, QR, manual and the
 * profile forms) starts from here.
 */
package com.pira.veloce

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * Which local subscription a new local config goes into: an existing
 * one, or a new one the user names here. Remote subscriptions never
 * show this; they are their own source.
 */
@Composable
fun LocalSubscriptionPicker(
    profile: Profile,
    selectedId: String?,
    newName: String,
    enabled: Boolean = true,
    onSelect: (String?) -> Unit,
    onNewName: (String) -> Unit,
) {
    val locals = profile.localSubscriptions
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tr(LocalLang.current, "Local subscription"),
            fontSize = 15.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        )
        Text(
            tr(
                LocalLang.current,
                "Local configs live in a named group with no URL. Pick one, or create a new local subscription.",
            ),
            color = Mist,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Box {
            OutlinedButton(
                onClick = { open = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(15.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        locals.find { it.id == selectedId }?.name
                            ?: tr(LocalLang.current, "New local subscription"),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        fontSize = 14.sp,
                    )
                    Icon(Icons.Outlined.ArrowDropDown, null)
                }
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier.heightIn(max = 360.dp),
            ) {
                locals.forEach { local ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                local.name + " · " + local.nodes.size,
                                color = if (local.id == selectedId) tint else Ice,
                            )
                        },
                        onClick = {
                            open = false
                            onSelect(local.id)
                        },
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            tr(LocalLang.current, "New local subscription"),
                            color = if (selectedId == null) tint else Ice,
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(null)
                    },
                )
            }
        }
        if (selectedId == null)
            Input(newName, { onNewName(it.take(60)) }, "New local subscription name")
    }
}

@Composable
private fun AddTypePick(mode: Int?, enabled: Boolean, select: (Int) -> Unit) {
    val options = listOf("URL", "Text", "File", "Aether", "VPN", "Psiphon", "Tor")
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            tr(LocalLang.current, "Type"),
            fontSize = 15.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        )
        Box {
            OutlinedButton(
                onClick = { open = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(15.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr(
                            LocalLang.current,
                            mode?.let { options[it] } ?: "Select type",
                        ),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        fontSize = 14.sp,
                        color = if (mode == null) Mist else Ice,
                    )
                    Icon(Icons.Outlined.ArrowDropDown, null)
                }
            }
            DropdownMenu(
                expanded = open,
                onDismissRequest = { open = false },
                modifier = Modifier.heightIn(max = 380.dp),
            ) {
                options.forEachIndexed { index, label ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                tr(LocalLang.current, label),
                                color = if (index == mode) tint else Ice,
                            )
                        },
                        onClick = {
                            open = false
                            select(index)
                        },
                    )
                }
            }
        }
    }
}

/** Paste/file/QR import dialog for adding servers. */
@Composable
fun ImportDialog(
    busy: Boolean,
    vm: VeloceModel,
    link: Incoming?,
    profile: Profile,
    presetLocalId: String? = null,
    /*
     * Preset add type (0 = URL, from Sources -> New subscription ->
     * External link); null keeps the empty select box.
     */
    presetMode: Int? = null,
    onManual: (String?) -> Unit,
    dismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(link?.name.orEmpty()) }
    /**
     * No type is preselected: the user first picks one from the
     * select box, and only then does the rest of the form appear.
     * The one exception is a preset from the caller (External link
     * presets the URL type); the select box can still change it.
     */
    var mode by remember { mutableStateOf(presetMode) }
    var value by remember { mutableStateOf(link?.url.orEmpty()) }
    var consent by remember(value) { mutableStateOf(false) }
    val remote =
        remember(value, mode) {
            if (mode == 0) runCatching { Subscriptions.checked(value) }.getOrNull() else null
        }
    var uri by remember { mutableStateOf<Uri?>(null) }
    var uriName by remember { mutableStateOf("") }
    var aether by remember { mutableStateOf(AetherSettings()) }
    var aetherError by remember { mutableStateOf("") }
    var vpn by remember { mutableStateOf(VpnSettings()) }
    var vpnChain by remember { mutableStateOf(ChainSettings()) }
    var vpnError by remember { mutableStateOf("") }
    var psiphon by remember { mutableStateOf(PsiphonSettings()) }
    var psiphonError by remember { mutableStateOf("") }
    var tor by remember { mutableStateOf(TorSettings()) }
    var torError by remember { mutableStateOf("") }
    /**
     * Local imports ask which local subscription they belong to; the
     * preset (adding from inside a local subscription) wins, then the
     * first existing one, otherwise a new one is named in the picker.
     */
    var localId by remember {
        mutableStateOf(presetLocalId ?: profile.localSubscriptions.firstOrNull()?.id)
    }
    var newLocalName by remember { mutableStateOf("") }
    val localReady = localId != null || newLocalName.isNotBlank()
    val ctx = LocalContext.current
    val chooser =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked != null) {
                uri = picked
                // Show exactly which file was picked, not just that one was.
                uriName =
                    runCatching {
                        ctx.contentResolver
                            .query(
                                picked,
                                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                                null,
                                null,
                                null,
                            )
                            ?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(0) else null
                            }
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: picked.lastPathSegment.orEmpty()
                Toast.makeText(
                        ctx,
                        tr(vm.ui.value.profile.policy.language, "File selected") +
                            if (uriName.isBlank()) "" else ": " + uriName,
                        Toast.LENGTH_SHORT,
                    )
                    .show()
            }
        }
    var scanning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Clipboard and QR share this: fill the form for review, never auto-import.
    fun applyText(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        val deep = Subscriptions.read(text)
        if (deep != null) {
            name = deep.name
            value = deep.url
            mode = 0
        } else {
            value = text
            mode =
                if (
                    (text.startsWith("http://", true) ||
                        text.startsWith("https://", true)) &&
                        !text.contains('\n')
                )
                    0
                else 1
        }
    }
    val qrImage =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked != null) {
                scope.launch {
                    val text =
                        withContext(Dispatchers.Default) { decodeQrImage(ctx, picked) }
                    if (text.isNullOrBlank())
                        vm.message("No QR code found in this image.")
                    else applyText(text)
                }
            }
        }
    Dialog(
        onDismissRequest = { if (!busy) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier.widthIn(max = 510.dp)
                .fillMaxWidth()
                .padding(16.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Panel)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(LocalLang.current, "Add servers"), fontSize = 24.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = dismiss, enabled = !busy) {
                    Icon(Icons.Outlined.Close, tr(LocalLang.current, "Close"))
                }
            }
            AddTypePick(mode, enabled = !busy) {
                if (mode != null && mode != it) value = ""
                mode = it
            }
            if (mode != null) {
            if (link != null)
                Text(
                    tr(
                        LocalLang.current,
                        "Review the link before importing. Nothing is downloaded until you confirm.",
                    ),
                    color = tint,
                )
            if (link == null && mode != 3 && mode != 4 && mode != 5 && mode != 6) {
                OutlinedButton(
                    onClick = { onManual(localId) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                ) {
                    Icon(Icons.Outlined.Edit, null)
                    Spacer(Modifier.width(8.dp))
                    Text(tr(LocalLang.current, "Add manually"))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { scanning = true },
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Outlined.QrCodeScanner, null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            tr(LocalLang.current, "Scan QR code"),
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(
                        onClick = { qrImage.launch(arrayOf("image/*")) },
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            tr(LocalLang.current, "QR from image"),
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
            Input(name, { name = it.take(60) }, "Name (optional)")
            if (mode != 0)
                LocalSubscriptionPicker(
                    profile,
                    localId,
                    newLocalName,
                    enabled = !busy,
                    onSelect = { localId = it },
                    onNewName = { newLocalName = it },
                )
            if (mode == 3) {
                AetherForm(
                    aether, { aether = it; aetherError = "" },
                    enabled = !busy, profile = profile,
                )
                if (aetherError.isNotEmpty())
                    Text(trMessage(LocalLang.current, aetherError), color = Coral)
            }
            if (mode == 4) {
                VpnForm(
                    vpn, { vpn = it; vpnError = "" }, enabled = !busy,
                    profile = profile, chain = vpnChain,
                    setChain = { vpnChain = it; vpnError = "" },
                )
                if (vpnError.isNotEmpty())
                    Text(trMessage(LocalLang.current, vpnError), color = Coral)
            }
            if (mode == 5) {
                PsiphonForm(
                    psiphon, profile,
                    { psiphon = it; psiphonError = "" },
                    enabled = !busy,
                )
                if (psiphonError.isNotEmpty())
                    Text(trMessage(LocalLang.current, psiphonError), color = Coral)
            }
            if (mode == 6) {
                TorForm(
                    tor, profile,
                    { tor = it; torError = "" },
                    enabled = !busy,
                )
                if (torError.isNotEmpty())
                    Text(trMessage(LocalLang.current, torError), color = Coral)
            }
            if (mode == 1)
                VpnProfiles.detectedLabel(value)?.let { label ->
                    Text(
                        tr(LocalLang.current, label),
                        color = tint,
                        fontSize = 13.sp,
                    )
                }
            if (mode == 3 || mode == 4 || mode == 5 || mode == 6) {
                // The form above is the whole tab.
            } else if (mode == 2) {
                OutlinedButton(
                    onClick = { chooser.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.FolderOpen, null)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        tr(
                            LocalLang.current,
                            if (uri == null) "Choose file" else "File selected · Change",
                        )
                    )
                }
                if (uri != null && uriName.isNotBlank())
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            null,
                            tint = tint,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            uriName,
                            fontSize = 13.sp,
                            color = tint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
            } else {
                OutlinedTextField(
                    value,
                    { value = it },
                    label = {
                        Text(
                            tr(
                                LocalLang.current,
                                if (mode == 0) "HTTP or HTTPS · hostname or IP"
                                else "Paste configuration",
                            )
                        )
                    },
                    singleLine = mode == 0,
                    /*
                     * The paste box follows its content: it grows
                     * as lines are pasted and shrinks back to one
                     * line when the text is deleted. A fixed
                     * minLines = 4 kept the empty box four lines
                     * tall forever after a multiline paste.
                     */
                    minLines =
                        if (mode == 1)
                            (value.count { it == '\n' } + 1).coerceIn(1, 4)
                        else 1,
                    maxLines = if (mode == 1) 7 else 1,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = if (mode == 0) KeyboardType.Uri else KeyboardType.Text,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    textStyle =
                        LocalTextStyle.current.copy(
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Left,
                        ),
                )
                TextButton(
                    onClick = {
                        val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                        val text =
                            if (clip != null && clip.itemCount > 0)
                                clip.getItemAt(0).text?.toString()?.trim().orEmpty()
                            else ""
                        if (text.isBlank()) vm.message("No text on clipboard.")
                        else if (text.length > 4194304) vm.message("Clipboard text exceeds 4 MiB.")
                        else applyText(text)
                    }
                ) {
                    Icon(Icons.Outlined.ContentPaste, null)
                    Spacer(Modifier.width(7.dp))
                    Text(tr(LocalLang.current, "Paste from clipboard"))
                }
            }
            if (mode == 0 && remote != null) {
                Text(tr(LocalLang.current, "Provider  ·  ") + remote.host + "  ·  " + remote.port, color = tint)
                if (!remote.isHttps) {
                    Text(
                        tr(
                            LocalLang.current,
                            "HTTP exposes your subscription token and lets others change this list in transit. Refreshes will also use HTTP.",
                        ),
                        color = Coral,
                        fontSize = 13.sp,
                    )
                    Row(
                        Modifier.clickable { consent = !consent },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(consent, { consent = it })
                        Text(tr(LocalLang.current, "Allow HTTP for this subscription"))
                    }
                }
            }
            if (mode != 3 && mode != 4 && mode != 5 && mode != 6)
            Text(
                tr(
                    LocalLang.current,
                    "Share links, Base64, JSON, SIP008, Clash YAML, WireGuard .conf, OpenVPN .ovpn and OpenConnect/IKEv2 profile files are detected automatically by content. Use Add manually for a full native configuration.",
                ),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = Mist,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                enabled =
                    !busy &&
                        when (mode) {
                            0 -> remote != null && (remote.isHttps || consent)
                            2 -> uri != null && localReady
                            3 -> Aether.unavailableReason(ctx).isEmpty() && localReady
                            4 -> localReady
                            5 -> localReady
                            6 -> localReady
                            else -> value.isNotBlank() && localReady
                        },
                onClick = {
                    when (mode) {
                        3 -> {
                            val problem = Aether.error(aether)
                            if (problem.isNotEmpty()) aetherError = problem
                            else vm.saveAether(name, aether, null, null, localId, newLocalName)
                        }
                        4 -> {
                            val problem = VpnProfiles.error(vpn)
                            if (problem.isNotEmpty()) vpnError = problem
                            else vm.saveVpn(name, vpn, null, null, localId, newLocalName, vpnChain)
                        }
                        5 -> {
                            val problem = Psiphon.error(psiphon)
                            if (problem.isNotEmpty()) psiphonError = problem
                            else vm.savePsiphon(name, psiphon, null, null, localId, newLocalName)
                        }
                        6 -> {
                            val problem = Tor.error(tor)
                            if (problem.isNotEmpty()) torError = problem
                            else vm.saveTor(name, tor, null, null, localId, newLocalName)
                        }
                        else ->
                            vm.add(
                                name,
                                value,
                                if (mode == 2) uri else null,
                                mode == 0,
                                consent,
                                localId,
                                newLocalName,
                            )
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(
                    tr(LocalLang.current, if (busy) "Importing…" else "Import servers")
                )
            }
            }
        }
    }
    if (scanning)
        QrScannerDialog(
            onResult = {
                scanning = false
                applyText(it)
            },
            onDismiss = { scanning = false },
            onError = {
                scanning = false
                vm.message("Camera is not available on this device.")
            },
        )
}

/** Home dashboard followed by the subscription and server list in one scroll. */
@Composable
fun Servers(
    ui: ScreenState,
    vm: VeloceModel,
    listState: LazyListState,
    onImport: (String?) -> Unit,
    onImportUrl: () -> Unit,
    onChosen: () -> Unit,
    onEdit: (Source?) -> Unit,
    onEditNode: (Source, Node) -> Unit,
    dashboard: @Composable () -> Unit,
) {
    val p = ui.profile
    var collapsed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val sortByPing = p.policy.sortByPing
    val launchUpdating = ui.launchSync.phase == LaunchSyncPhase.UPDATING
    val launchSyncActive = ui.launchSync.active
    var copying by remember { mutableStateOf<Source?>(null) }
    var creatingLocal by remember { mutableStateOf(false) }
    var choosingSubscription by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var deleting by remember { mutableStateOf<Source?>(null) }
    var editing by remember { mutableStateOf<Source?>(null) }
    val nodes = remember(p.sources) { p.nodes }
    val remote = remember(p.sources) { p.sources.filter { it.url.isNotEmpty() } }
    val labels = ui.serverLabels
    val canTestAll = labels.testableSources.isNotEmpty()
    val palette = serverListPalette()
    val contextForFonts = LocalContext.current
    val persianBoldFont = remember(contextForFonts) { serverListVazirmatnBold(contextForFonts) }
    val emojiFlagFont = remember(contextForFonts) { serverListFlagFont(contextForFonts) }
    val baseTextStyle = LocalTextStyle.current
    val tnumStyle = remember(baseTextStyle) { baseTextStyle.copy(fontFeatureSettings = "tnum") }
    val textCache =
        remember(labels, persianBoldFont, emojiFlagFont, palette.separator) {
            ServerTextStyleCache(persianBoldFont, emojiFlagFont, palette.separator)
        }
    val sourceAges =
        remember(p.sources) {
            val now = System.currentTimeMillis()
            p.sources.associate { s ->
                s.id to DateUtils.getRelativeTimeSpanString(
                    s.updated,
                    now,
                    DateUtils.MINUTE_IN_MILLIS,
                ).toString()
            }
        }
    val sortedNodes =
        if (sortByPing) {
            remember(p.sources, ui.ping, collapsed) {
                p.sources.filter { it.id !in collapsed }.associate { source ->
                    source.id to sortNodesByPing(source.id, source.nodes, ui.ping)
                }
            }
        } else {
            emptyMap()
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "dashboard", contentType = "dashboard") { dashboard() }
        item(key = "servers", contentType = "serverControls") {
            val lang = LocalLang.current
            val allProgress = ui.allPingProgress
            val allRunning = allProgress?.status == PingBatchStatus.RUNNING
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            trMessage(lang, "Servers"),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (launchUpdating) {
                            Text(
                                formatLaunchUpdateSubtitle(ui.launchSync, lang),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = palette.testingText,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = tnumStyle,
                            )
                        } else if (allProgress != null) {
                            val subText = formatPingBatchSubtitle(allProgress)
                            val styledSub = remember(subText, allRunning, palette.separator) {
                                if (allRunning) AnnotatedString(subText)
                                else buildStyledMeta(subText, palette.separator)
                            }
                            Text(
                                styledSub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = if (allRunning) palette.testingText else Mist,
                                fontWeight = if (allRunning) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = tnumStyle,
                            )
                        } else {
                            Text(
                                trMessage(lang, "${nodes.size} servers in ${p.sources.size} sources"),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = Mist,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (canTestAll) {
                        val sortStrokeColor = tint.copy(alpha = 0.35f)
                        IconButton(
                            onClick = { vm.setSortByPing(!sortByPing) },
                            modifier = Modifier
                                .semantics {
                                    role = Role.Switch
                                    stateDescription = tr(lang, if (sortByPing) "On" else "Off")
                                }
                                .then(
                                    if (sortByPing) {
                                        Modifier.drawBehind {
                                            val inset = 6.dp.toPx()
                                            val strokePx = 1.dp.toPx()
                                            val half = strokePx / 2f
                                            val w = (size.width - inset * 2f).coerceAtLeast(0f)
                                            val h = (size.height - inset * 2f).coerceAtLeast(0f)
                                            val r = 10.dp.toPx()
                                            drawRoundRect(
                                                color = palette.stopActiveBg,
                                                topLeft = Offset(inset, inset),
                                                size = Size(w, h),
                                                cornerRadius = CornerRadius(r),
                                            )
                                            drawRoundRect(
                                                color = sortStrokeColor,
                                                topLeft = Offset(inset + half, inset + half),
                                                size = Size((w - strokePx).coerceAtLeast(0f), (h - strokePx).coerceAtLeast(0f)),
                                                cornerRadius = CornerRadius((r - half).coerceAtLeast(0f)),
                                                style = Stroke(strokePx),
                                            )
                                        }
                                    } else Modifier
                                ),
                        ) {
                            Icon(
                                Icons.Outlined.Sort,
                                tr(lang, "Sort by Real Delay"),
                                tint = if (sortByPing) tint else Mist,
                            )
                        }
                        val canManualStopAll = ui.testingAll && !launchSyncActive
                        IconButton(
                            onClick = {
                                if (canManualStopAll) vm.stopTesting() else vm.measureAll(p.sources)
                            },
                            enabled = !launchSyncActive && !ui.busy,
                            modifier =
                                if (canManualStopAll) {
                                    Modifier.drawBehind {
                                        val inset = 6.dp.toPx()
                                        drawRoundRect(
                                            color = palette.stopActiveBg,
                                            topLeft = Offset(inset, inset),
                                            size = Size(
                                                (size.width - inset * 2f).coerceAtLeast(0f),
                                                (size.height - inset * 2f).coerceAtLeast(0f),
                                            ),
                                            cornerRadius = CornerRadius(10.dp.toPx()),
                                        )
                                    }
                                } else Modifier,
                        ) {
                            Icon(
                                if (canManualStopAll) Icons.Rounded.Stop else Icons.Outlined.Speed,
                                tr(lang, if (canManualStopAll) "Stop" else "Real Delay"),
                                tint = if (!launchSyncActive && !ui.busy) tint else palette.detail.copy(alpha = 0.45f),
                            )
                        }
                    }
                    ServerActions { dismiss ->
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Add servers")) },
                            onClick = {
                                dismiss()
                                onImport(null)
                            },
                            enabled = !ui.busy && !launchSyncActive,
                        )
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Add manually")) },
                            onClick = {
                                dismiss()
                                onEdit(null)
                            },
                            enabled = !ui.busy && !launchSyncActive,
                        )
                        DropdownMenuItem(
                            text = { Text(tr(lang, "New subscription")) },
                            onClick = {
                                dismiss()
                                choosingSubscription = true
                            },
                            enabled = !ui.busy && !launchSyncActive,
                        )
                        if (remote.isNotEmpty())
                            DropdownMenuItem(
                                text = { Text(tr(lang, "Refresh all subscriptions")) },
                                onClick = {
                                    dismiss()
                                    vm.refresh(remote)
                                },
                                enabled = !ui.busy && !launchSyncActive,
                            )
                    }
                }
                if (launchUpdating) {
                    if (ui.launchSync.totalSources <= 1 && p.policy.motion) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(2.dp).clip(RoundedCornerShape(1.dp)),
                            color = palette.progressFill,
                            trackColor = palette.progressTrack,
                        )
                    } else {
                        PingProgressBar(
                            fraction = if (ui.launchSync.totalSources <= 1) 0.35f else ui.launchSync.updateFraction,
                            motion = p.policy.motion,
                            trackColor = palette.progressTrack,
                            fillColor = palette.progressFill,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(1.dp)),
                        )
                    }
                } else if (allRunning && allProgress != null) {
                    PingProgressBar(
                        fraction = allProgress.fraction,
                        motion = p.policy.motion,
                        trackColor = palette.progressTrack,
                        fillColor = palette.progressFill,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(1.dp)),
                    )
                }
                if (p.sources.isEmpty()) {
                    CardBox {
                        Icon(
                            Icons.Outlined.CloudDownload,
                            null,
                            tint = tint,
                            modifier = Modifier.size(34.dp),
                        )
                        Text(tr(LocalLang.current, "Bring your own server"), fontSize = 20.sp)
                        Text(tr(LocalLang.current, "Add a subscription or a configuration file from your provider."), color = Mist)
                        Button(onClick = { choosingSubscription = true }) {
                            Text(tr(LocalLang.current, "New subscription"))
                        }
                    }
                }
            }
        }
        p.sources.forEach { s ->
            val expanded = s.id !in collapsed
            val displayedNodes = sortedNodes[s.id] ?: s.nodes
            val hasBody = expanded && (s.local || displayedNodes.isNotEmpty())
            item(key = "source:${s.id}", contentType = "subscription") {
                val lang = LocalLang.current
                val canTest = s.id in labels.testableSources
                val type = when {
                    s.local -> "Local subscription"
                    s.manual -> "Manual"
                    s.url.isEmpty() -> "Local"
                    s.url.startsWith("http:") -> "HTTP"
                    else -> null
                }
                val age = sourceAges[s.id].orEmpty()
                val countAndAge = s.nodes.size.toString() + tr(lang, " servers · ") + age
                val meta = if (type != null) tr(lang, type) + " · " + countAndAge else countAndAge
                val sourceTesting = s.id in ui.testingSources
                SubscriptionHeader(
                    title = labels.sourceNames.getValue(s.id),
                    titleRuns = labels.sourceNameRuns[s.id].orEmpty(),
                    meta = meta,
                    expanded = expanded,
                    hasBody = hasBody,
                    canTest = canTest,
                    sourceTesting = sourceTesting,
                    pingProgress = ui.sourcePingProgress[s.id],
                    motion = p.policy.motion,
                    hasUrl = s.url.isNotEmpty(),
                    busy = ui.busy,
                    launchSyncActive = launchSyncActive,
                    palette = palette,
                    persianBoldFont = persianBoldFont,
                    emojiFlagFont = emojiFlagFont,
                    textCache = textCache,
                    tnumStyle = tnumStyle,
                    onToggle = { open ->
                        collapsed = ArrayList(if (open) collapsed - s.id else collapsed + s.id)
                    },
                    onTest = {
                        if (sourceTesting && !launchSyncActive) vm.stopTesting() else vm.measureSource(s)
                    },
                    onRefresh = { vm.refresh(listOf(s)) },
                    refreshLabel = tr(lang, "Refresh ") + s.name,
                ) { dismiss ->
                    if (s.local)
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Add configs")) },
                            onClick = {
                                dismiss()
                                onImport(s.id)
                            },
                            enabled = !ui.busy && !launchSyncActive,
                        )
                    DropdownMenuItem(
                        text = { Text(tr(lang, if (s.manual) "Edit server" else "Edit subscription")) },
                        onClick = {
                            dismiss()
                            if (s.manual) onEdit(s) else editing = s
                        },
                        enabled = !ui.busy && !launchSyncActive,
                    )
                    if (s.url.isNotEmpty())
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Copy deep link")) },
                            onClick = {
                                dismiss()
                                copying = s
                            },
                        )
                    DropdownMenuItem(
                        text = { Text(tr(lang, "Remove source"), color = Coral) },
                        onClick = {
                            dismiss()
                            deleting = s
                        },
                        enabled = !ui.busy && !launchSyncActive,
                    )
                }
            }
            if (expanded) {
                if (s.local && s.nodes.isEmpty())
                    item(key = "empty:${s.id}", contentType = "emptySubscription") {
                        Text(
                            tr(LocalLang.current, "This local subscription is empty. Add configs one by one or as a list."),
                            color = palette.detail,
                            fontSize = 12.5.sp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                                .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                                .background(Panel)
                                .subscriptionCardBorder(CardBorderPart.BOTTOM, palette.cardOutline)
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        )
                    }
                itemsIndexed(
                    displayedNodes,
                    key = { _, node -> "node:${s.id}:${node.id}" },
                    contentType = { index, _ ->
                        if (index == displayedNodes.lastIndex) "server_last" else "server"
                    },
                ) { index, node ->
                    val isSelected = p.isSelectedRow(s.id, node.id)
                    val last = index == displayedNodes.lastIndex
                    val nextNode = displayedNodes.getOrNull(index + 1)
                    val showDivider =
                        !last && !isSelected && (nextNode == null || !p.isSelectedRow(s.id, nextNode.id))
                    ServerRow(
                        node,
                        labels.rows.getValue(node),
                        isSelected = isSelected,
                        last = last,
                        showDivider = showDivider,
                        delay = ui.ping[pingKey(s.id, node.id)],
                        busy = ui.busy,
                        launchSyncActive = launchSyncActive,
                        motion = p.policy.motion,
                        palette = palette,
                        persianBoldFont = persianBoldFont,
                        emojiFlagFont = emojiFlagFont,
                        textCache = textCache,
                        tnumStyle = tnumStyle,
                        onSelect = { vm.select(s.id, node.id, onChosen) },
                        onEdit = { onEditNode(s, node) },
                        onTest = { vm.measureNode(s.id, node) },
                    )
                }
            }
        }
    }
    copying?.let { s ->
        AlertDialog(
            onDismissRequest = { copying = null },
            title = { Text(tr(LocalLang.current, "Copy private link?")) },
            text = {
                Text(
                    tr(
                        LocalLang.current,
                        "The link includes the subscription URL and any token it contains. Other apps may read the clipboard.",
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val data =
                            android.content.ClipData.newPlainText(
                                "Veloce",
                                Subscriptions.create(s.url, s.name),
                            )
                        if (android.os.Build.VERSION.SDK_INT >= 33)
                            data.description.extras =
                                android.os.PersistableBundle().apply {
                                    putBoolean(
                                        android.content.ClipDescription.EXTRA_IS_SENSITIVE,
                                        true,
                                    )
                                }
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(data)
                        copying = null
                    }
                ) {
                    Text(tr(LocalLang.current, "Copy link"))
                }
            },
            dismissButton = { TextButton(onClick = { copying = null }) { Text(tr(LocalLang.current, "Cancel")) } },
        )
    }
    if (choosingSubscription) {
        /*
         * New subscription asks first: a local group, or an external
         * subscription link (the Add servers modal preset to URL).
         */
        AlertDialog(
            onDismissRequest = { choosingSubscription = false },
            title = { Text(tr(LocalLang.current, "New subscription")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            choosingSubscription = false
                            creatingLocal = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(LocalLang.current, "Local"))
                    }
                    Text(
                        tr(
                            LocalLang.current,
                            "A named group with no URL. Add configs into it one by one or as a list.",
                        ),
                        color = Mist,
                        fontSize = 13.sp,
                    )
                    OutlinedButton(
                        onClick = {
                            choosingSubscription = false
                            onImportUrl()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.Link, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(LocalLang.current, "External link"))
                    }
                    Text(
                        tr(
                            LocalLang.current,
                            "Add a subscription from an HTTP or HTTPS link.",
                        ),
                        color = Mist,
                        fontSize = 13.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingSubscription = false }) {
                    Text(tr(LocalLang.current, "Cancel"))
                }
            },
        )
    }
    if (creatingLocal) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creatingLocal = false },
            title = { Text(tr(LocalLang.current, "New local subscription")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        tr(
                            LocalLang.current,
                            "A named group with no URL. Add configs into it one by one or as a list.",
                        ),
                        color = Mist,
                        fontSize = 13.sp,
                    )
                    Input(name, { name = it.take(60) }, "Name")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.createLocalSubscription(name)
                        creatingLocal = false
                    },
                    enabled = name.isNotBlank(),
                ) {
                    Text(tr(LocalLang.current, "Create"))
                }
            },
            dismissButton = {
                TextButton(onClick = { creatingLocal = false }) {
                    Text(tr(LocalLang.current, "Cancel"))
                }
            },
        )
    }
    editing?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.name) }
        var url by remember(s.id) { mutableStateOf(s.url) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = {
                Text(
                    tr(
                        LocalLang.current,
                        if (s.local) "Edit local subscription" else "Edit subscription",
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Input(name, { name = it }, tr(LocalLang.current, "Name"))
                    if (!s.local) {
                        Input(url, { url = it }, tr(LocalLang.current, "Subscription URL"))
                        Text(
                            tr(
                                LocalLang.current,
                                "Changing the URL keeps saved servers until the next refresh.",
                            ),
                            color = Mist,
                            fontSize = 13.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.editSource(s, name, url)
                        editing = null
                    },
                    enabled = if (s.local) name.isNotBlank() else url.isNotBlank(),
                ) {
                    Text(tr(LocalLang.current, "Save"))
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(tr(LocalLang.current, "Cancel")) }
            },
        )
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr(LocalLang.current, "Remove ") + s.name + "?") },
            text = { Text(tr(LocalLang.current, "This removes the source and its saved servers from this device.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.remove(s)
                        deleting = null
                        collapsed = ArrayList(collapsed - s.id)
                    }
                ) {
                    Text(tr(LocalLang.current, "Remove"), color = Coral)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(LocalLang.current, "Cancel")) } },
        )
    }
}

private val serverFontLock = Any()
@Volatile private var serverVazirmatnBoldLoaded = false
@Volatile private var serverVazirmatnBoldCache: FontFamily? = null
@Volatile private var serverFlagFontLoaded = false
@Volatile private var serverFlagFontCache: FontFamily? = null

private fun serverListVazirmatnBold(context: Context): FontFamily? {
    if (serverVazirmatnBoldLoaded) return serverVazirmatnBoldCache
    return synchronized(serverFontLock) {
        if (!serverVazirmatnBoldLoaded) {
            serverVazirmatnBoldCache =
                runCatching {
                    val assets = (context.applicationContext ?: context).assets
                    FontFamily(Typeface.createFromAsset(assets, "Vazirmatn-Bold.ttf"))
                }.getOrNull()
            serverVazirmatnBoldLoaded = true
        }
        serverVazirmatnBoldCache
    }
}

private fun serverListFlagFont(context: Context): FontFamily? {
    if (serverFlagFontLoaded) return serverFlagFontCache
    return synchronized(serverFontLock) {
        if (!serverFlagFontLoaded) {
            serverFlagFontCache =
                runCatching {
                    val assets = (context.applicationContext ?: context).assets
                    FontFamily(Typeface.createFromAsset(assets, "flags/Emoji.ttf"))
                }.getOrNull()
            serverFlagFontLoaded = true
        }
        serverFlagFontCache
    }
}

internal enum class ServerTextRunKind { PERSIAN_ARABIC, FLAG }

internal data class ServerTextRun(val start: Int, val end: Int, val kind: ServerTextRunKind)

private fun isPersianArabicCodePoint(cp: Int): Boolean =
    cp in 0x0600..0x06FF ||
        cp in 0x0750..0x077F ||
        cp in 0x08A0..0x08FF ||
        cp in 0xFB50..0xFDFF ||
        cp in 0xFE70..0xFEFF

private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

internal fun findServerTextRuns(text: String): List<ServerTextRun> {
    if (text.isEmpty()) return emptyList()
    val runs = mutableListOf<ServerTextRun>()
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val charCount = Character.charCount(cp)
        if (isRegionalIndicator(cp) && i + charCount < text.length) {
            val nextCp = text.codePointAt(i + charCount)
            if (isRegionalIndicator(nextCp)) {
                val end = i + charCount + Character.charCount(nextCp)
                runs += ServerTextRun(i, end, ServerTextRunKind.FLAG)
                i = end
                continue
            }
        }
        if (isPersianArabicCodePoint(cp)) {
            val start = i
            var lastScriptEnd = i + charCount
            var j = lastScriptEnd
            while (j < text.length) {
                val nextCp = text.codePointAt(j)
                val nextCount = Character.charCount(nextCp)
                when {
                    isPersianArabicCodePoint(nextCp) -> {
                        j += nextCount
                        lastScriptEnd = j
                    }
                    nextCp == ' '.code || nextCp == '\u200C'.code -> {
                        j += nextCount
                    }
                    else -> break
                }
            }
            runs += ServerTextRun(start, lastScriptEnd, ServerTextRunKind.PERSIAN_ARABIC)
            i = lastScriptEnd
            continue
        }
        i += charCount
    }
    return runs
}

@Stable
private class ServerTextStyleCache(
    private val persianBoldFont: FontFamily?,
    private val emojiFlagFont: FontFamily?,
    private val separatorColor: Color,
) {
    private val titles = HashMap<String, AnnotatedString>()
    private val metas = HashMap<String, AnnotatedString>()

    fun title(text: String, runs: List<ServerTextRun>): AnnotatedString =
        titles.getOrPut(text) {
            buildStyledServerTitle(text, runs, persianBoldFont, emojiFlagFont)
        }

    fun meta(text: String, separatorIndices: List<Int>): AnnotatedString =
        metas.getOrPut(text) {
            buildStyledMeta(text, separatorIndices, separatorColor)
        }
}

private fun buildStyledServerTitle(
    text: String,
    persianBoldFont: FontFamily?,
    emojiFlagFont: FontFamily?,
): AnnotatedString = buildStyledServerTitle(text, findServerTextRuns(text), persianBoldFont, emojiFlagFont)

private fun buildStyledServerTitle(
    text: String,
    runs: List<ServerTextRun>,
    persianBoldFont: FontFamily?,
    emojiFlagFont: FontFamily?,
): AnnotatedString = buildAnnotatedString {
    append(text)
    if (persianBoldFont == null && emojiFlagFont == null) return@buildAnnotatedString
    for (run in runs) {
        when (run.kind) {
            ServerTextRunKind.PERSIAN_ARABIC ->
                if (persianBoldFont != null)
                    addStyle(
                        SpanStyle(
                            fontFamily = persianBoldFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp,
                        ),
                        run.start,
                        run.end,
                    )
            ServerTextRunKind.FLAG ->
                if (emojiFlagFont != null)
                    addStyle(
                        SpanStyle(fontFamily = emojiFlagFont),
                        run.start,
                        run.end,
                    )
        }
    }
}

private fun buildStyledMeta(text: String, separatorColor: Color): AnnotatedString =
    buildStyledMeta(text, findSeparatorIndices(text), separatorColor)

private fun buildStyledMeta(
    text: String,
    separatorIndices: List<Int>,
    separatorColor: Color,
): AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (idx in separatorIndices) {
            addStyle(SpanStyle(color = separatorColor), idx, idx + 1)
        }
    }

internal fun formatPingBatchSubtitle(progress: PingBatchProgress): String =
    when (progress.status) {
        PingBatchStatus.RUNNING -> "Testing · ${progress.completed}/${progress.total} checked"
        PingBatchStatus.COMPLETED -> "${progress.completed} checked · ${progress.unavailable} unavailable"
        PingBatchStatus.STOPPED -> "Stopped · ${progress.completed}/${progress.total} checked"
    }

@Composable
private fun PingActivityRing(
    motion: Boolean,
    trackColor: Color,
    arcColor: Color,
    modifier: Modifier = Modifier,
) {
    val rotationState: State<Float>? =
        if (motion) {
            val transition = rememberInfiniteTransition(label = "pingPendingRing")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1350, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "pingPendingRotation",
            )
        } else {
            null
        }
    Spacer(
        modifier
            .size(9.dp)
            .graphicsLayer { rotationZ = rotationState?.value ?: 0f }
            .drawWithCache {
                val strokePx = 1.5.dp.toPx()
                val inset = strokePx / 2f
                val diameter = (size.minDimension - strokePx).coerceAtLeast(0f)
                val topLeft = Offset(inset, inset)
                val arcSize = Size(diameter, diameter)
                val trackStroke = Stroke(width = strokePx)
                val arcStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                onDrawBehind {
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = trackStroke,
                    )
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = arcStroke,
                    )
                }
            }
    )
}

@Composable
private fun PingProgressBar(
    fraction: Float,
    motion: Boolean,
    trackColor: Color,
    fillColor: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val displayed =
        if (motion) {
            animateFloatAsState(
                targetValue = clamped,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                label = "pingProgress",
            ).value
        } else {
            clamped
        }
    val layoutDirection = LocalLayoutDirection.current
    Canvas(
        modifier
            .height(2.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f) }
    ) {
        drawRect(color = trackColor, size = size)
        val fillW = size.width * displayed
        if (fillW > 0f) {
            val startX = if (layoutDirection == LayoutDirection.Rtl) size.width - fillW else 0f
            drawRect(
                color = fillColor,
                topLeft = Offset(startX, 0f),
                size = Size(fillW, size.height),
            )
        }
    }
}

@Immutable
private data class ServerListPalette(
    val cardOutline: Color,
    val headerDivider: Color,
    val rowDivider: Color,
    val detail: Color,
    val secondary: Color,
    val separator: Color,
    val headerStops: List<Pair<Float, Color>>,
    val toolbarPillBorder: Color,
    val toolbarPillDivider: Color,
    val toolbarPillTop: Color,
    val toolbarPillBottom: Color,
    val toolbarPillHighlight: Color,
    val selectedEdge: Color,
    val selectedStops: List<Pair<Float, Color>>,
    val selectedLabel: Color,
    val fast: Color,
    val moderate: Color,
    val slow: Color,
    val testingText: Color,
    val stopActiveBg: Color,
    val progressTrack: Color,
    val progressFill: Color,
    val ringTrack: Color,
    val ringArc: Color,
)

@Composable
private fun serverListPalette(): ServerListPalette {
    val accent = tint
    val isDark = darkTheme
    val isDefaultLightBlue = !isDark && accent == lightAccents[DEFAULT_ACCENT]
    return remember(isDark, accent) {
        ServerListPalette(
            cardOutline = if (!isDark) Color(0xffd9e1ef) else Line,
            headerDivider = if (!isDark) Color(0xffe0e7f2) else Line,
            rowDivider = if (!isDark) Color(0xffe7ecf5) else Line.copy(alpha = 0.7f),
            detail = if (!isDark) Color(0xff525f75) else Mist,
            secondary = if (!isDark) Color(0xff5e6b82) else Mist,
            separator = if (!isDark) Color(0xff8b97ab) else Mist.copy(alpha = 0.65f),
            headerStops =
                if (isDefaultLightBlue)
                    listOf(
                        0.08f to Color(0xfffcfdff),
                        0.54f to Color(0xfff8faff),
                        1f to Color(0xfff0f4fd),
                    )
                else
                    listOf(
                        0.08f to Panel,
                        0.54f to accent.copy(alpha = if (isDark) 0.035f else 0.025f).compositeOver(Panel),
                        1f to accent.copy(alpha = if (isDark) 0.08f else 0.06f).compositeOver(Panel),
                    ),
            toolbarPillBorder =
                when {
                    isDefaultLightBlue -> Color(0xffdfe6f5)
                    !isDark -> accent.copy(alpha = 0.14f).compositeOver(Line)
                    else -> Line
                },
            toolbarPillDivider =
                when {
                    isDefaultLightBlue -> Color(0xffdce4f4)
                    !isDark -> accent.copy(alpha = 0.12f).compositeOver(Line)
                    else -> Line
                },
            toolbarPillTop =
                when {
                    isDefaultLightBlue -> Color(0xfffbfcff)
                    !isDark -> Panel
                    else -> accent.copy(alpha = 0.06f).compositeOver(Panel)
                },
            toolbarPillBottom =
                when {
                    isDefaultLightBlue -> Color(0xfff1f5fe)
                    !isDark -> accent.copy(alpha = 0.055f).compositeOver(Panel)
                    else -> accent.copy(alpha = 0.02f).compositeOver(Panel)
                },
            toolbarPillHighlight = if (!isDark) Color.White else Color.White.copy(alpha = 0.06f),
            selectedEdge =
                when {
                    isDefaultLightBlue -> Color(0xffdce6fa)
                    !isDark -> accent.copy(alpha = 0.22f).compositeOver(Panel)
                    else -> accent.copy(alpha = 0.34f).compositeOver(Panel)
                },
            selectedStops =
                if (isDefaultLightBlue)
                    listOf(
                        0f to Color(0xffebf1ff),
                        0.64f to Color(0xfff1f5ff),
                        1f to Color(0xfff6f8fe),
                    )
                else
                    listOf(
                        0f to accent.copy(alpha = if (isDark) 0.16f else 0.10f).compositeOver(Panel),
                        0.64f to accent.copy(alpha = if (isDark) 0.10f else 0.06f).compositeOver(Panel),
                        1f to accent.copy(alpha = if (isDark) 0.05f else 0.03f).compositeOver(Panel),
                    ),
            selectedLabel =
                when {
                    isDefaultLightBlue -> Color(0xff173c87)
                    !isDark -> accent.copy(alpha = 0.80f).compositeOver(Ice)
                    else -> accent
                },
            fast = if (!isDark) Color(0xff206847) else Color(0xff86efac),
            moderate = if (!isDark) Color(0xff825818) else Color(0xfffde047),
            slow = if (!isDark) Color(0xffa2374a) else Color(0xffff8585),
            testingText =
                when {
                    isDefaultLightBlue -> Color(0xff234da8)
                    !isDark -> accent.copy(alpha = 0.85f).compositeOver(Ice)
                    else -> accent
                },
            stopActiveBg =
                when {
                    isDefaultLightBlue -> Color(0xffe3ebfe)
                    !isDark -> accent.copy(alpha = 0.14f).compositeOver(Panel)
                    else -> accent.copy(alpha = 0.20f).compositeOver(Panel)
                },
            progressTrack =
                when {
                    isDefaultLightBlue -> Color(0xffdce5f8)
                    !isDark -> accent.copy(alpha = 0.16f).compositeOver(Line)
                    else -> accent.copy(alpha = 0.18f).compositeOver(Line)
                },
            progressFill = if (isDefaultLightBlue) Color(0xff3764df) else accent,
            ringTrack =
                when {
                    isDefaultLightBlue -> Color(0xffd5e0fa)
                    !isDark -> accent.copy(alpha = 0.24f).compositeOver(Panel)
                    else -> accent.copy(alpha = 0.26f).compositeOver(Panel)
                },
            ringArc = if (isDefaultLightBlue) Color(0xff3764df) else accent,
        )
    }
}

private fun cssLinearGradient(
    angleDeg: Float,
    size: Size,
    colorStops: List<Pair<Float, Color>>,
): Brush {
    val rad = Math.toRadians(angleDeg.toDouble())
    val dx = sin(rad).toFloat()
    val dy = -cos(rad).toFloat()
    val halfLength = (abs(dx) * size.width + abs(dy) * size.height) / 2f
    val center = Offset(size.width / 2f, size.height / 2f)
    val delta = Offset(dx * halfLength, dy * halfLength)
    return Brush.linearGradient(
        colorStops = colorStops.toTypedArray(),
        start = center - delta,
        end = center + delta,
    )
}

private enum class CardBorderPart { FULL, TOP, MIDDLE, BOTTOM }

private fun Modifier.subscriptionCardBorder(
    part: CardBorderPart,
    outline: Color,
    radius: Dp = 18.dp,
    bottomDivider: Color? = null,
    bottomDividerInset: Dp = 0.dp,
): Modifier = drawWithCache {
    val strokePx = 1.dp.toPx()
    val half = strokePx / 2f
    val r = radius.toPx()
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = strokePx, cap = StrokeCap.Butt)
    val cr = (r - half).coerceAtLeast(0f)
    val insetPx = bottomDividerInset.toPx()
    val cachedPath =
        when (part) {
            CardBorderPart.TOP ->
                Path().apply {
                    moveTo(half, h)
                    lineTo(half, half + cr)
                    arcTo(Rect(half, half, half + cr * 2f, half + cr * 2f), 180f, 90f, false)
                    lineTo(w - half - cr, half)
                    arcTo(Rect(w - half - cr * 2f, half, w - half, half + cr * 2f), 270f, 90f, false)
                    lineTo(w - half, h)
                }
            CardBorderPart.BOTTOM ->
                Path().apply {
                    moveTo(half, 0f)
                    lineTo(half, h - half - cr)
                    arcTo(Rect(half, h - half - cr * 2f, half + cr * 2f, h - half), 180f, -90f, false)
                    lineTo(w - half - cr, h - half)
                    arcTo(Rect(w - half - cr * 2f, h - half - cr * 2f, w - half, h - half), 90f, -90f, false)
                    lineTo(w - half, 0f)
                }
            else -> null
        }
    val fullTopLeft = Offset(half, half)
    val fullSize = Size((w - strokePx).coerceAtLeast(0f), (h - strokePx).coerceAtLeast(0f))
    val fullCorner = CornerRadius(cr, cr)
    onDrawWithContent {
        drawContent()
        when (part) {
            CardBorderPart.FULL ->
                drawRoundRect(
                    color = outline,
                    topLeft = fullTopLeft,
                    size = fullSize,
                    cornerRadius = fullCorner,
                    style = stroke,
                )
            CardBorderPart.TOP -> {
                if (cachedPath != null) drawPath(cachedPath, outline, style = stroke)
                if (bottomDivider != null) {
                    drawLine(
                        color = bottomDivider,
                        start = Offset(strokePx, h - half),
                        end = Offset(w - strokePx, h - half),
                        strokeWidth = strokePx,
                    )
                }
            }
            CardBorderPart.MIDDLE -> {
                drawLine(outline, Offset(half, 0f), Offset(half, h), strokeWidth = strokePx)
                drawLine(outline, Offset(w - half, 0f), Offset(w - half, h), strokeWidth = strokePx)
                if (bottomDivider != null) {
                    drawLine(
                        color = bottomDivider,
                        start = Offset(insetPx, h - half),
                        end = Offset(w - insetPx, h - half),
                        strokeWidth = strokePx,
                    )
                }
            }
            CardBorderPart.BOTTOM -> {
                if (cachedPath != null) drawPath(cachedPath, outline, style = stroke)
            }
        }
    }
}

@Composable
private fun SubscriptionHeader(
    title: String,
    titleRuns: List<ServerTextRun> = remember(title) { findServerTextRuns(title) },
    meta: String,
    expanded: Boolean,
    hasBody: Boolean,
    canTest: Boolean,
    sourceTesting: Boolean,
    pingProgress: PingBatchProgress?,
    motion: Boolean,
    hasUrl: Boolean,
    busy: Boolean,
    launchSyncActive: Boolean = false,
    palette: ServerListPalette,
    persianBoldFont: FontFamily?,
    emojiFlagFont: FontFamily?,
    textCache: ServerTextStyleCache? = null,
    tnumStyle: TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onRefresh: () -> Unit,
    refreshLabel: String,
    menuContent: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    val lang = LocalLang.current
    val layoutDirection = LocalLayoutDirection.current
    val canManualStop = sourceTesting && !launchSyncActive
    val isBatchRunning = pingProgress?.status == PingBatchStatus.RUNNING
    val shape =
        if (hasBody) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
        else RoundedCornerShape(18.dp)
    val useStyledTitle = titleRuns.isNotEmpty() && (persianBoldFont != null || emojiFlagFont != null)
    val styledTitle =
        if (useStyledTitle) {
            textCache?.title(title, titleRuns)
                ?: remember(title, titleRuns, persianBoldFont, emojiFlagFont) {
                    buildStyledServerTitle(title, titleRuns, persianBoldFont, emojiFlagFont)
                }
        } else null
    val subtitleText = pingProgress?.let(::formatPingBatchSubtitle) ?: meta
    val styledMeta = remember(subtitleText, isBatchRunning, palette.separator) {
        if (isBatchRunning) AnnotatedString(subtitleText)
        else buildStyledMeta(subtitleText, palette.separator)
    }
    Box(
        Modifier.fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 8.dp)
            .clip(shape)
            .drawWithCache {
                val bg = cssLinearGradient(120f, size, palette.headerStops)
                onDrawBehind { drawRect(bg) }
            }
            .subscriptionCardBorder(
                part = if (hasBody) CardBorderPart.TOP else CardBorderPart.FULL,
                outline = palette.cardOutline,
                bottomDivider = if (hasBody && !isBatchRunning) palette.headerDivider else null,
            ),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(start = 8.dp, end = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .toggleable(value = expanded, onValueChange = onToggle)
                    .heightIn(min = 48.dp)
                    .padding(start = 1.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (styledTitle != null) {
                        Text(
                            styledTitle,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 20.sp,
                            color = Ice,
                        )
                    } else {
                        Text(
                            title,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 20.sp,
                            color = Ice,
                        )
                    }
                    Text(
                        styledMeta,
                        fontSize = 11.5.sp,
                        fontWeight = if (isBatchRunning) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = 15.sp,
                        color = if (isBatchRunning) palette.testingText else palette.detail,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = tnumStyle,
                    )
                }
            }
            Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canTest || hasUrl) {
                    Row(
                        Modifier.drawWithCache {
                            val insetX = 5.dp.toPx()
                            val insetY = 9.dp.toPx()
                            val strokePx = 1.dp.toPx()
                            val half = strokePx / 2f
                            val pillLeft = insetX
                            val pillTop = insetY
                            val pillW = (size.width - insetX * 2f).coerceAtLeast(0f)
                            val pillH = (size.height - insetY * 2f).coerceAtLeast(0f)
                            val radiusPx = 10.dp.toPx()
                            val cr = CornerRadius(radiusPx)
                            val borderCr = CornerRadius((radiusPx - half).coerceAtLeast(0f))
                            val cx = size.width / 2f
                            val pillFill =
                                Brush.verticalGradient(
                                    colors = listOf(palette.toolbarPillTop, palette.toolbarPillBottom),
                                    startY = pillTop,
                                    endY = pillTop + pillH,
                                )
                            val pillPath =
                                if (canManualStop && canTest) {
                                    Path().apply {
                                        addRoundRect(
                                            androidx.compose.ui.geometry.RoundRect(
                                                left = pillLeft,
                                                top = pillTop,
                                                right = pillLeft + pillW,
                                                bottom = pillTop + pillH,
                                                cornerRadius = cr,
                                            )
                                        )
                                    }
                                } else null
                            val borderStroke = Stroke(strokePx)
                            val highlightStart = Offset(pillLeft + radiusPx, pillTop + strokePx)
                            val highlightEnd = Offset(pillLeft + pillW - radiusPx, pillTop + strokePx)
                            val divInsetY = 17.dp.toPx()
                            onDrawBehind {
                                drawRoundRect(
                                    brush = pillFill,
                                    topLeft = Offset(pillLeft, pillTop),
                                    size = Size(pillW, pillH),
                                    cornerRadius = cr,
                                )
                                if (pillPath != null) {
                                    clipPath(pillPath) {
                                        if (hasUrl) {
                                            val isRtl = layoutDirection == LayoutDirection.Rtl
                                            val activeLeft = if (isRtl) cx else pillLeft
                                            val activeW =
                                                (if (isRtl) pillLeft + pillW - cx else cx - pillLeft)
                                                    .coerceAtLeast(0f)
                                            drawRect(
                                                color = palette.stopActiveBg,
                                                topLeft = Offset(activeLeft, pillTop),
                                                size = Size(activeW, pillH),
                                            )
                                        } else {
                                            drawRect(
                                                color = palette.stopActiveBg,
                                                topLeft = Offset(pillLeft, pillTop),
                                                size = Size(pillW, pillH),
                                            )
                                        }
                                    }
                                }
                                drawLine(
                                    color = palette.toolbarPillHighlight,
                                    start = highlightStart,
                                    end = highlightEnd,
                                    strokeWidth = strokePx,
                                )
                                drawRoundRect(
                                    color = palette.toolbarPillBorder,
                                    topLeft = Offset(pillLeft + half, pillTop + half),
                                    size = Size((pillW - strokePx).coerceAtLeast(0f), (pillH - strokePx).coerceAtLeast(0f)),
                                    cornerRadius = borderCr,
                                    style = borderStroke,
                                )
                                if (canTest && hasUrl) {
                                    drawLine(
                                        color = palette.toolbarPillDivider,
                                        start = Offset(cx, divInsetY),
                                        end = Offset(cx, size.height - divInsetY),
                                        strokeWidth = strokePx,
                                    )
                                }
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canTest) {
                            IconButton(
                                onClick = onTest,
                                enabled = !launchSyncActive && !busy,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    if (canManualStop) Icons.Rounded.Stop else Icons.Outlined.Speed,
                                    tr(lang, if (canManualStop) "Stop" else "Real Delay"),
                                    tint = if (!launchSyncActive && !busy) tint else palette.detail.copy(alpha = 0.45f),
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                        if (hasUrl) {
                            IconButton(
                                onClick = onRefresh,
                                enabled = !busy && !launchSyncActive,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    refreshLabel,
                                    tint = if (!busy && !launchSyncActive) tint else palette.detail.copy(alpha = 0.45f),
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
                ServerActions(iconTint = palette.detail, iconSize = 19.dp, content = menuContent)
            }
        }
        if (isBatchRunning && pingProgress != null) {
            PingProgressBar(
                fraction = pingProgress.fraction,
                motion = motion,
                trackColor = palette.progressTrack,
                fillColor = palette.progressFill,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 1.dp),
            )
        }
    }
}

@Composable
private fun ServerActions(
    iconTint: Color = Mist,
    iconSize: Dp = 24.dp,
    content: @Composable ColumnScope.(() -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Outlined.MoreVert,
                tr(LocalLang.current, "More options"),
                tint = iconTint,
                modifier = Modifier.size(iconSize),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { open = false }
        }
    }
}

internal fun isProvenUnavailablePing(canTest: Boolean, delay: Delay?): Boolean =
    canTest &&
        delay != null &&
        !delay.busy &&
        (delay.median == null || delay.median < 0) &&
        delay.problem != "Stopped"

@Composable
private fun ServerRow(
    n: Node,
    label: ServerRowLabel,
    isSelected: Boolean,
    last: Boolean,
    showDivider: Boolean,
    delay: Delay?,
    busy: Boolean,
    launchSyncActive: Boolean = false,
    motion: Boolean,
    palette: ServerListPalette,
    persianBoldFont: FontFamily?,
    emojiFlagFont: FontFamily?,
    textCache: ServerTextStyleCache? = null,
    tnumStyle: TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
) {
    val lang = LocalLang.current
    val layoutDirection = LocalLayoutDirection.current
    val canTest = label.canTest
    val ping = if (canTest) delay?.median?.takeIf { it >= 0 } else null
    var menuOpen by remember { mutableStateOf(false) }
    val useStyledName = label.nameRuns.isNotEmpty() && (persianBoldFont != null || emojiFlagFont != null)
    val styledName =
        if (useStyledName) {
            textCache?.title(label.name, label.nameRuns)
                ?: remember(label.name, label.nameRuns, persianBoldFont, emojiFlagFont) {
                    buildStyledServerTitle(label.name, label.nameRuns, persianBoldFont, emojiFlagFont)
                }
        } else null
    val styledDetail =
        if (label.detailSeparators.isNotEmpty()) {
            textCache?.meta(label.detail, label.detailSeparators)
                ?: remember(label.detail, label.detailSeparators, palette.separator) {
                    buildStyledMeta(label.detail, label.detailSeparators, palette.separator)
                }
        } else null
    val inset = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
    val edge =
        if (last) inset.clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
        else inset
    Column(
        edge.background(Panel).subscriptionCardBorder(
            part = if (last) CardBorderPart.BOTTOM else CardBorderPart.MIDDLE,
            outline = palette.cardOutline,
            bottomDivider = if (!last && showDivider) palette.rowDivider else null,
            bottomDividerInset = 12.dp,
        )
    ) {
        Box(
            Modifier.fillMaxWidth()
                .padding(bottom = if (!last) 1.dp else 0.dp)
                .then(
                    if (isSelected) {
                        Modifier.drawWithCache {
                            val insetX = 4.dp.toPx()
                            val insetY = 3.dp.toPx()
                            val strokePx = 1.dp.toPx()
                            val half = strokePx / 2f
                            val cardW = (size.width - insetX * 2f).coerceAtLeast(0f)
                            val cardH = (size.height - insetY * 2f).coerceAtLeast(0f)
                            val radiusPx = 9.dp.toPx()
                            val cr = CornerRadius(radiusPx)
                            val borderCr = CornerRadius((radiusPx - half).coerceAtLeast(0f))
                            val fill = cssLinearGradient(100f, Size(cardW, cardH), palette.selectedStops)
                            val borderStroke = Stroke(strokePx)
                            val barW = 2.dp.toPx()
                            val barH = 16.dp.toPx()
                            val barX =
                                if (layoutDirection == LayoutDirection.Rtl) size.width - 5.dp.toPx() - barW
                                else 5.dp.toPx()
                            val barCr = CornerRadius(2.dp.toPx())
                            onDrawBehind {
                                drawRoundRect(
                                    brush = fill,
                                    topLeft = Offset(insetX, insetY),
                                    size = Size(cardW, cardH),
                                    cornerRadius = cr,
                                )
                                drawRoundRect(
                                    color = palette.selectedEdge,
                                    topLeft = Offset(insetX + half, insetY + half),
                                    size = Size((cardW - strokePx).coerceAtLeast(0f), (cardH - strokePx).coerceAtLeast(0f)),
                                    cornerRadius = borderCr,
                                    style = borderStroke,
                                )
                                drawRoundRect(
                                    color = palette.selectedLabel,
                                    topLeft = Offset(barX, (size.height - barH) / 2f),
                                    size = Size(barW, barH),
                                    cornerRadius = barCr,
                                )
                            }
                        }
                    } else Modifier
                )
                .semantics { selected = isSelected }
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = { menuOpen = true },
                    onLongClickLabel = tr(lang, "More options"),
                )
                .heightIn(min = 50.dp)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (styledName != null) {
                        Text(
                            styledName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 19.sp,
                            color = if (isSelected) palette.selectedLabel else Ice,
                        )
                    } else {
                        Text(
                            label.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 19.sp,
                            color = if (isSelected) palette.selectedLabel else Ice,
                        )
                    }
                    if (styledDetail != null) {
                        Text(
                            styledDetail,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = palette.detail,
                            style = tnumStyle,
                        )
                    } else {
                        Text(
                            label.detail,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = palette.detail,
                            style = tnumStyle,
                        )
                    }
                }
                val isBusy = canTest && delay?.busy == true
                if (isBusy && delay.batch) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        PingActivityRing(
                            motion = motion,
                            trackColor = palette.ringTrack,
                            arcColor = palette.ringArc,
                        )
                        Text(
                            text = tr(lang, "Pending"),
                            color = palette.testingText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else if (isBusy) {
                    Text(
                        text = tr(lang, "Testing…"),
                        color = palette.testingText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                } else if (ping != null) {
                    val pingText = remember(ping) {
                        buildAnnotatedString {
                            pushStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                            append(ping.toString())
                            pop()
                            pushStyle(SpanStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium))
                            append(" ms")
                            pop()
                        }
                    }
                    val pingColor = when {
                        ping < 400 -> palette.fast
                        ping <= 800 -> palette.moderate
                        else -> palette.slow
                    }
                    Text(
                        text = pingText,
                        color = pingColor,
                        modifier = Modifier
                            .drawWithCache {
                                val strokePx = 1.dp.toPx()
                                val half = strokePx / 2f
                                val pillRadius = size.height / 2f
                                val fillColor = pingColor.copy(alpha = 0.12f)
                                val borderColor = pingColor.copy(alpha = 0.38f)
                                val borderStroke = Stroke(strokePx)
                                val fillCorner = CornerRadius(pillRadius, pillRadius)
                                val borderCorner = CornerRadius((pillRadius - half).coerceAtLeast(0f))
                                val borderTopLeft = Offset(half, half)
                                val borderSize = Size(
                                    (size.width - strokePx).coerceAtLeast(0f),
                                    (size.height - strokePx).coerceAtLeast(0f),
                                )
                                onDrawBehind {
                                    drawRoundRect(
                                        color = fillColor,
                                        cornerRadius = fillCorner,
                                    )
                                    drawRoundRect(
                                        color = borderColor,
                                        topLeft = borderTopLeft,
                                        size = borderSize,
                                        cornerRadius = borderCorner,
                                        style = borderStroke,
                                    )
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 2.dp),
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                        style = tnumStyle,
                    )
                } else if (isProvenUnavailablePing(canTest, delay)) {
                    Text(
                        text = "n/a",
                        color = palette.secondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Normal,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (menuOpen) {
                val editLabel = when {
                    n.kind == "aether" -> "Edit Aether settings"
                    VpnProfiles.editableInVpnForm(n) -> "Edit VPN profile"
                    else -> "Edit server"
                }
                DropdownMenu(expanded = true, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(tr(lang, editLabel)) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                        enabled = !busy && !launchSyncActive,
                    )
                    if (canTest)
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Test")) },
                            onClick = {
                                menuOpen = false
                                onTest()
                            },
                            enabled = !busy && !launchSyncActive && delay?.busy != true,
                        )
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xffe9edf6, widthDp = 366, heightDp = 640)
@Composable
private fun SubscriptionListPreview() {
    val accent = lightAccents[DEFAULT_ACCENT]
    val sampleRows = listOf(
        Triple(Node("1", "اشتراک ویژه 🏅 | کانال آرتیک: @ArtiqVPN", "vless", "", 80, "{}"), "VLESS · 80 · Plain", null),
        Triple(Node("2", "🇩🇪 Germany", "vless", "", 65409, "{}"), "VLESS · 65409", 128),
        Triple(Node("3", "🇩🇪 Germany2", "vless", "", 52366, "{}"), "VLESS · 52366", 426),
        Triple(Node("4", "🇩🇪 Germany3", "vless", "", 57766, "{}"), "VLESS · 57766", null),
        Triple(Node("5", "🇫🇷 France", "vless", "", 9742, "{}"), "VLESS · 9742", 172),
        Triple(Node("6", "🇺🇸 USA", "vless", "", 12747, "{}"), "VLESS · 12747", 812),
        Triple(Node("7", "🇩🇪 CDN - Germany 1", "vless", "", 2083, "{}"), "VLESS · 2083", 208),
        Triple(Node("8", "🇩🇪 CDN - Germany 2", "vless", "", 2083, "{}"), "VLESS · 2083", 263),
    )
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xffe9edf6),
            surface = Color.White,
            onBackground = Color(0xff141826),
            onSurface = Color(0xff141826),
        )
    ) {
        CompositionLocalProvider(LocalContentColor provides Color(0xff141826)) {
            val palette = serverListPalette()
            val ctx = LocalContext.current
            val persianFont = serverListVazirmatnBold(ctx)
            val flagFont = serverListFlagFont(ctx)
            Column(Modifier.fillMaxSize().background(Color(0xffe9edf6)).padding(vertical = 8.dp)) {
                SubscriptionHeader(
                    title = "ArtiqVPN | UL",
                    meta = "8 servers · 4 hours ago",
                    expanded = true,
                    hasBody = true,
                    canTest = true,
                    sourceTesting = false,
                    pingProgress = null,
                    motion = true,
                    hasUrl = true,
                    busy = false,
                    palette = palette,
                    persianBoldFont = persianFont,
                    emojiFlagFont = flagFont,
                    onToggle = {},
                    onTest = {},
                    onRefresh = {},
                    refreshLabel = "Refresh",
                ) {}
                sampleRows.forEachIndexed { index, (node, detail, ping) ->
                    val isSelected = node.id == "2"
                    val last = index == sampleRows.lastIndex
                    val showDivider = !last && !isSelected && sampleRows[index + 1].first.id != "2"
                    ServerRow(
                        n = node,
                        label = ServerRowLabel(node.name, detail, canTest = true),
                        isSelected = isSelected,
                        last = last,
                        showDivider = showDivider,
                        delay = ping?.let { Delay(median = it, success = 1) },
                        busy = false,
                        motion = true,
                        palette = palette,
                        persianBoldFont = persianFont,
                        emojiFlagFont = flagFont,
                        onSelect = {},
                        onEdit = {},
                        onTest = {},
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xffe9edf6, widthDp = 366, heightDp = 640)
@Composable
private fun SubscriptionBatchPingPreview() {
    val accent = lightAccents[DEFAULT_ACCENT]
    val sampleRows = listOf(
        Triple(Node("1", "اشتراک ویژه 🏅 | کانال آرتیک: @ArtiqVPN", "vless", "", 80, "{}"), "VLESS · 80 · Plain", Delay(problem = "Failed")),
        Triple(Node("2", "🇩🇪 Germany", "vless", "", 65409, "{}"), "VLESS · 65409", Delay(median = 128, success = 1)),
        Triple(Node("3", "🇩🇪 Germany2", "vless", "", 52366, "{}"), "VLESS · 52366", Delay(median = 426, success = 1)),
        Triple(Node("4", "🇩🇪 Germany3", "vless", "", 57766, "{}"), "VLESS · 57766", Delay(busy = true, batch = true)),
        Triple(Node("5", "🇫🇷 France", "vless", "", 9742, "{}"), "VLESS · 9742", Delay(median = 172, success = 1)),
        Triple(Node("6", "🇺🇸 USA", "vless", "", 12747, "{}"), "VLESS · 12747", Delay(busy = true, batch = true)),
        Triple(Node("7", "🇩🇪 CDN - Germany 1", "vless", "", 2083, "{}"), "VLESS · 2083", Delay(busy = true, batch = true)),
        Triple(Node("8", "🇩🇪 CDN - Germany 2", "vless", "", 2083, "{}"), "VLESS · 2083", Delay(busy = true)),
    )
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xffe9edf6),
            surface = Color.White,
            onBackground = Color(0xff141826),
            onSurface = Color(0xff141826),
        )
    ) {
        CompositionLocalProvider(LocalContentColor provides Color(0xff141826)) {
            val palette = serverListPalette()
            val ctx = LocalContext.current
            val persianFont = serverListVazirmatnBold(ctx)
            val flagFont = serverListFlagFont(ctx)
            Column(Modifier.fillMaxSize().background(Color(0xffe9edf6)).padding(vertical = 8.dp)) {
                SubscriptionHeader(
                    title = "ArtiqVPN | UL",
                    meta = "8 servers · 4 hours ago",
                    expanded = true,
                    hasBody = true,
                    canTest = true,
                    sourceTesting = true,
                    pingProgress = PingBatchProgress(
                        status = PingBatchStatus.RUNNING,
                        completed = 4,
                        total = 8,
                        unavailable = 1,
                        serial = 1L,
                    ),
                    motion = false,
                    hasUrl = true,
                    busy = false,
                    palette = palette,
                    persianBoldFont = persianFont,
                    emojiFlagFont = flagFont,
                    onToggle = {},
                    onTest = {},
                    onRefresh = {},
                    refreshLabel = "Refresh",
                ) {}
                sampleRows.forEachIndexed { index, (node, detail, delay) ->
                    val isSelected = node.id == "2"
                    val last = index == sampleRows.lastIndex
                    val showDivider = !last && !isSelected && sampleRows[index + 1].first.id != "2"
                    ServerRow(
                        n = node,
                        label = ServerRowLabel(node.name, detail, canTest = true),
                        isSelected = isSelected,
                        last = last,
                        showDivider = showDivider,
                        delay = delay,
                        busy = false,
                        motion = false,
                        palette = palette,
                        persianBoldFont = persianFont,
                        emojiFlagFont = flagFont,
                        onSelect = {},
                        onEdit = {},
                        onTest = {},
                    )
                }
            }
        }
    }
}
