/**
 * Server list screen with groups and delay results.
 * Adding servers (subscription, file/text, QR, manual and the
 * profile forms) starts from here.
 */
package com.pira.veloce

import android.content.ClipboardManager
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
                AetherForm(aether, { aether = it; aetherError = "" }, enabled = !busy)
                if (aetherError.isNotEmpty())
                    Text(trMessage(LocalLang.current, aetherError), color = Coral)
            }
            if (mode == 4) {
                VpnForm(vpn, { vpn = it; vpnError = "" }, enabled = !busy)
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
                    minLines = if (mode == 1) 4 else 1,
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
                            else vm.saveVpn(name, vpn, null, null, localId, newLocalName)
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
    var fastFirst by rememberSaveable { mutableStateOf(false) }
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
    val sortedNodes = if (fastFirst) remember(p.sources, ui.ping, collapsed) {
        p.sources.filter { it.id !in collapsed }.associate { source ->
            source.id to source.nodes.sortedBy { ui.ping[pingKey(source.id, it.id)]?.median ?: Int.MAX_VALUE }
        }
    } else emptyMap()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "dashboard", contentType = "dashboard") { dashboard() }
        item(key = "servers", contentType = "serverControls") {
            val lang = LocalLang.current
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TwoLines(
                        "Servers",
                        "${nodes.size} servers in ${p.sources.size} sources",
                        Modifier.weight(1f),
                    )
                    if (canTestAll) {
                        IconButton(onClick = { fastFirst = !fastFirst }) {
                            Icon(
                                Icons.Outlined.Sort,
                                tr(lang, "Sort by Real Delay"),
                                tint = if (fastFirst) tint else Mist,
                            )
                        }
                        IconButton(onClick = {
                            if (ui.testingAll) vm.stopTesting() else vm.measureAll(p.sources)
                        }) {
                            Icon(
                                if (ui.testingAll) Icons.Outlined.Stop else Icons.Outlined.Speed,
                                tr(lang, if (ui.testingAll) "Stop" else "Real Delay"),
                                tint = tint,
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
                        )
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Add manually")) },
                            onClick = {
                                dismiss()
                                onEdit(null)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(tr(lang, "New subscription")) },
                            onClick = {
                                dismiss()
                                choosingSubscription = true
                            },
                            enabled = !ui.busy,
                        )
                        if (remote.isNotEmpty())
                            DropdownMenuItem(
                                text = { Text(tr(lang, "Refresh all subscriptions")) },
                                onClick = {
                                    dismiss()
                                    vm.refresh(remote)
                                },
                                enabled = !ui.busy,
                            )
                    }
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
                val shape = if (hasBody) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
                    else RoundedCornerShape(18.dp)
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)
                        .clip(shape).background(Panel).border(1.dp, Line, shape)
                        .padding(start = 10.dp, end = 2.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .toggleable(value = expanded) { open ->
                                collapsed = ArrayList(
                                    if (open) collapsed - s.id else collapsed + s.id
                                )
                            }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            null,
                            tint = tint,
                            modifier = Modifier.padding(end = 4.dp).size(20.dp),
                        )
                        val type = when {
                            s.local -> "Local subscription"
                            s.manual -> "Manual"
                            s.url.isEmpty() -> "Local"
                            s.url.startsWith("http:") -> "HTTP"
                            else -> null
                        }
                        val age = remember(s.updated) {
                            DateUtils.getRelativeTimeSpanString(
                                s.updated,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS,
                            )
                        }
                        val countAndAge = s.nodes.size.toString() + tr(lang, " servers · ") + age
                        TwoLines(
                            labels.sourceNames.getValue(s.id),
                            if (type != null) tr(lang, type) + " · " + countAndAge else countAndAge,
                            translate = false,
                        )
                    }
                    if (canTest) {
                        val sourceTesting = s.id in ui.testingSources
                        IconButton(onClick = {
                            if (sourceTesting) vm.stopTesting() else vm.measureSource(s)
                        }) {
                            Icon(
                                if (sourceTesting) Icons.Outlined.Stop else Icons.Outlined.Speed,
                                tr(lang, if (sourceTesting) "Stop" else "Real Delay"),
                                tint = tint,
                            )
                        }
                    }
                    if (s.url.isNotEmpty())
                        IconButton(onClick = { vm.refresh(listOf(s)) }, enabled = !ui.busy) {
                            Icon(Icons.Outlined.Refresh, tr(lang, "Refresh ") + s.name, tint = tint)
                        }
                    ServerActions { dismiss ->
                        if (s.local)
                            DropdownMenuItem(
                                text = { Text(tr(lang, "Add configs")) },
                                onClick = {
                                    dismiss()
                                    onImport(s.id)
                                },
                                enabled = !ui.busy,
                            )
                        DropdownMenuItem(
                            text = { Text(tr(lang, if (s.manual) "Edit server" else "Edit subscription")) },
                            onClick = {
                                dismiss()
                                if (s.manual) onEdit(s) else editing = s
                            },
                            enabled = !ui.busy,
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
                            enabled = !ui.busy,
                        )
                    }
                }
            }
            if (expanded) {
                if (s.local && s.nodes.isEmpty())
                    item(key = "empty:${s.id}", contentType = "emptySubscription") {
                        Text(
                            tr(LocalLang.current, "This local subscription is empty. Add configs one by one or as a list."),
                            color = Mist,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                                .background(Panel, RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                itemsIndexed(
                    displayedNodes,
                    key = { _, node -> "node:${s.id}:${node.id}" },
                    contentType = { _, _ -> "server" },
                ) { index, node ->
                    ServerRow(
                        node,
                        labels.rows.getValue(node),
                        isSelected = p.selected == node.id,
                        last = index == displayedNodes.lastIndex,
                        delay = ui.ping[pingKey(s.id, node.id)],
                        busy = ui.busy,
                        onSelect = { vm.select(node.id, onChosen) },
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

@Composable
private fun ServerActions(content: @Composable ColumnScope.(() -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, tr(LocalLang.current, "More options"), tint = Mist)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            content { open = false }
        }
    }
}

@Composable
private fun ServerRow(
    n: Node,
    label: ServerRowLabel,
    isSelected: Boolean,
    last: Boolean,
    delay: Delay?,
    busy: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
) {
    val lang = LocalLang.current
    val canTest = label.canTest
    val ping = if (canTest) delay?.median?.takeIf { it >= 0 } else null
    var menuOpen by remember { mutableStateOf(false) }
    val inset = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
    val edge = if (last) inset.clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)) else inset
    Column(edge.background(Panel)) {
        Box(
            Modifier.fillMaxWidth()
                .background(if (isSelected) tint.copy(.09f).compositeOver(Panel) else Panel)
                .semantics { selected = isSelected }
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = { menuOpen = true },
                    onLongClickLabel = tr(lang, "More options"),
                )
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TwoLines(
                    label.name,
                    label.detail,
                    Modifier.weight(1f),
                    translate = false,
                )
                Text(
                    text = if (ping == null) "n/a" else "$ping ms",
                    color = when {
                        ping == null -> Mist
                        ping < 400 -> if (darkTheme) Color(0xff86efac) else Color(0xff166534)
                        ping <= 800 -> if (darkTheme) Color(0xfffde047) else Color(0xff805b00)
                        else -> if (darkTheme) Color(0xffff8585) else Color(0xffb91c1c)
                    },
                    fontSize = 12.sp,
                    maxLines = 1,
                )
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
                        enabled = !busy,
                    )
                    if (canTest)
                        DropdownMenuItem(
                            text = { Text(tr(lang, "Test")) },
                            onClick = {
                                menuOpen = false
                                onTest()
                            },
                        )
                }
            }
        }
        if (!last) HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 12.dp))
    }
}
