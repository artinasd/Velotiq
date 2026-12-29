/**
 * App entry point and navigation host.
 * The shared theme colours and small UI primitives (Title,
 * CardBox, Label, ...) used by every screen live here too.
 */
package com.pira.veloce

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * App theme: light by default, with dark available in
 * Settings → Appearance (Policy.theme, persisted). The palette names
 * keep their dark-theme meanings (Ink = background, Ice = main text)
 * and flip values, so every screen follows the choice app-wide.
 * darkTheme is snapshot state: reading it in composition or in a
 * Canvas draw block re-runs that block when the theme changes.
 */
var darkTheme by mutableStateOf(DEFAULT_THEME == "dark")
val Ink: Color get() = if (darkTheme) Color(0xff080a14) else Color(0xfff4f6fb)
val Panel: Color get() = if (darkTheme) Color(0xff141826) else Color(0xffffffff)
val Line: Color get() = if (darkTheme) Color(0xff2a3043) else Color(0xffd8deeb)
val Mist: Color get() = if (darkTheme) Color(0xffabb2c8) else Color(0xff4f586c)
val Ice: Color get() = if (darkTheme) Color(0xfff5f7ff) else Color(0xff141826)
val Violet: Color get() = if (darkTheme) Color(0xffaa99ff) else Color(0xff5b4bd6)
val Coral: Color get() = if (darkTheme) Color(0xffff8c9d) else Color(0xffc81e3a)
// Text/icons drawn on a pastel accent swatch stay dark in both themes.
val OnAccent = Color(0xff080a14)
val swatches = listOf(Color(0xff80f4da), Color(0xff9ec7ff), Color(0xffffb3ce))

/**
 * The pastel accents are readable as text/icons on the dark theme
 * (contrast > 10:1) but not on white (mint is ~1.3:1), so the light
 * theme uses deep variants of the same hues as the foreground accent
 * (tint / primary): teal, blue and pink, each > 5:1 on white and on
 * the light background, with white text on filled accent surfaces.
 */
val lightAccents = listOf(Color(0xff0f766e), Color(0xff1d4ed8), Color(0xffbe185d))
fun accentFor(index: Int): Color =
    if (darkTheme) swatches.getOrElse(index) { swatches[DEFAULT_ACCENT] }
    else lightAccents.getOrElse(index) { lightAccents[DEFAULT_ACCENT] }

/**
 * Foreground on a filled accent (buttons, power icon): dark on the
 * pastel dark-theme accent, white on the deep light-theme accent.
 */
val OnTint: Color get() = if (darkTheme) OnAccent else Color.White
val tint: Color
    @Composable get() = MaterialTheme.colorScheme.primary

/*
 * Opaque blend of a colour over the card panel. Selected rows and
 * tabs use this instead of a translucent accent wash: a see-through
 * fill lets the row's own shadow show through the middle of the
 * card, which reads as a glassy rectangle in the light theme.
 */
fun panelBlend(color: Color, fraction: Float): Color =
    androidx.compose.ui.graphics.lerp(Panel, color, fraction)

/** The single activity; hosts the whole Compose UI. */
class MainActivity : ComponentActivity() {
    private val vm by viewModels<VeloceModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        GpsSpoofing.initialize(this)
        if (savedInstanceState == null) acceptLink(intent)
        setContent { Veloce(vm) }
    }

    override fun onResume() {
        super.onResume()
        GpsSpoofing.refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptLink(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Tunnel.nudgeRecovery()
    }

    private fun acceptLink(source: Intent?) {
        if (source?.action != Intent.ACTION_VIEW) return
        val value = source.dataString.orEmpty()
        source.data = null
        vm.offerLink(value)
    }
}

private data class AppBackdropKey(
    val widthPx: Int,
    val heightPx: Int,
    val isDark: Boolean,
    val accentBits: ULong,
)

private object AppBackdropCache {
    private var key: AppBackdropKey? = null
    private var bitmap: ImageBitmap? = null

    @Synchronized
    fun getOrCreate(cacheKey: AppBackdropKey, create: () -> ImageBitmap): ImageBitmap {
        if (key == cacheKey) bitmap?.let { return it }
        val created = create()
        key = cacheKey
        bitmap = created
        return created
    }
}

/**
 * Static app backdrop: vertical gradient plus both soft radial glows pre-rendered
 * once into a compact GPU ImageBitmap so scrolling never runs 3 full-screen shaders.
 */
@Composable
private fun AppBackdrop(isDark: Boolean, accent: Color, modifier: Modifier = Modifier) {
    Spacer(
        modifier.drawWithCache {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
            val key = AppBackdropKey(w, h, isDark, accent.value)
            val bmp = AppBackdropCache.getOrCreate(key) {
                val scale = if (w > 320) 320f / w else 1f
                val bw = (w * scale).roundToInt().coerceAtLeast(1)
                val bh = (h * scale).roundToInt().coerceAtLeast(1)
                val bitmap = ImageBitmap(bw, bh)
                val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
                val drawSize = Size(bw.toFloat(), bh.toFloat())
                val ink = if (isDark) Color(0xff080a14) else Color(0xfff4f6fb)
                val violet = if (isDark) Color(0xffaa99ff) else Color(0xff5b4bd6)
                CanvasDrawScope().draw(
                    density = Density(density * scale, fontScale),
                    layoutDirection = layoutDirection,
                    canvas = canvas,
                    size = drawSize,
                ) {
                    drawRect(
                        Brush.verticalGradient(
                            if (isDark) listOf(Color(0xff121830), ink, Color(0xff090b16))
                            else listOf(Color(0xffe8ecfa), ink, Color(0xffe3eaf6))
                        )
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(accent.copy(if (isDark) .16f else .18f), accent.copy(0f)),
                            center = Offset(0f, 0f),
                            radius = 900f * scale,
                        )
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(violet.copy(if (isDark) .13f else .16f), violet.copy(0f)),
                            center = Offset(1600f * scale, 2800f * scale),
                            radius = 1000f * scale,
                        )
                    )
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

/** App root: theme, language direction and tab navigation. */
@Composable
fun Veloce(vm: VeloceModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val session by Tunnel.live.collectAsStateWithLifecycle()
    // Keep the animation window outside the lazy Home item.
    val connectingSince = remember(session.phase) {
        if (session.phase == Phase.STARTING) SystemClock.elapsedRealtime() else null
    }
    val c = LocalContext.current
    val accent = accentFor(ui.profile.policy.accent)
    val pastel = swatches.getOrElse(ui.profile.policy.accent) { swatches[DEFAULT_ACCENT] }
    SideEffect { darkTheme = ui.profile.policy.theme != "light" }
    val chosen = ui.profile.current
    val link by vm.incoming.collectAsStateWithLifecycle()
    var manual by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Source?>(null) }
    var editingAether by remember { mutableStateOf<Pair<Source, Node>?>(null) }
    var editingVpn by remember { mutableStateOf<Pair<Source, Node>?>(null) }
    var editingPsiphon by remember { mutableStateOf<Pair<Source, Node>?>(null) }
    var editingTor by remember { mutableStateOf<Pair<Source, Node>?>(null) }
    var credentialPrompt by remember { mutableStateOf<Node?>(null) }
    var editingNode by remember { mutableStateOf<Node?>(null) }
    var importLocalId by remember { mutableStateOf<String?>(null) }
    var importPresetMode by remember { mutableStateOf<Int?>(null) }
    var manualLocalId by remember { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showRouting by rememberSaveable { mutableStateOf(false) }
    var showApps by rememberSaveable { mutableStateOf(false) }
    var showLogs by rememberSaveable { mutableStateOf(false) }
    var showGps by rememberSaveable { mutableStateOf(false) }
    val homeList = rememberLazyListState()
    val homeState = rememberSaveableStateHolder()
    fun showServers() {
        showGps = false
        showApps = false
        showRouting = false
        showSettings = false
        homeList.requestScrollToItem(1) // The Servers header follows the dashboard.
    }
    var importing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(link, ui.loading) {
        if (link != null && !ui.loading) {
            importPresetMode = null
            importing = true
            manual = false
            editing = null
            editingAether = null
            editingVpn = null
            editingPsiphon = null
            editingTor = null
        }
    }
    var plainDialog by remember { mutableStateOf(false) }
    var unlockServerLockPrompt by remember { mutableStateOf(false) }
    var killSwitchPrompt by rememberSaveable { mutableStateOf(false) }
    var killSwitchOn by remember { mutableStateOf<Boolean?>(null) }
    var vpnSettingsRefresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vpnSettingsRefresh++ }
    LaunchedEffect(vpnSettingsRefresh, session.phase) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            killSwitchOn = withContext(Dispatchers.IO) {
                // This read-only system query checks the calling UID's VPN configuration,
                // so it works without starting a VPN service or establishing an interface.
                runCatching { VpnService().isLockdownEnabled }.getOrNull()
            }
        }
    }
    var quickScanning by remember { mutableStateOf(false) }
    var httpImportPrompt by remember { mutableStateOf<Incoming?>(null) }
    var permissionPending by remember { mutableStateOf(false) }
    var launchQueued by remember { mutableStateOf(false) }
    var consentLaunchedAt by remember { mutableLongStateOf(0L) }
    fun launchTunnel() {
        if (launchQueued) return
        launchQueued = true
        val appContext = c.applicationContext
        vm.afterPendingWrite {
            launchQueued = false
            Tunnel.launch(appContext)
        }
    }
    val consent =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            permissionPending = false
            val ok =
                it.resultCode == android.app.Activity.RESULT_OK &&
                    runCatching { VpnService.prepare(c) == null }.getOrDefault(false)
            when {
                ok -> launchTunnel()
                shouldTreatConsentAsBlockedByOtherVpn(
                    resultOk = it.resultCode == android.app.Activity.RESULT_OK,
                    elapsedMs = SystemClock.elapsedRealtime() - consentLaunchedAt,
                    otherVpnActive = ConnectionLog.hasActiveVpnTransport(c),
                ) ->
                    vm.message(
                        "VPN permission was blocked by another VPN's Always-on setting. Check Android VPN settings."
                    )
                else -> vm.message("VPN permission was not granted.")
            }
        }
    fun prepare() {
        // Proxy mode creates no TUN and needs no VPN permission.
        if (ui.profile.policy.serviceMode == "proxy") {
            permissionPending = false
            launchTunnel()
            return
        }
        val prepareResult = runCatching { VpnService.prepare(c) }
        if (prepareResult.isFailure) {
            permissionPending = false
            vm.message("Android could not prepare the VPN permission. Check Android VPN settings.")
            return
        }
        val intent = prepareResult.getOrNull()
        if (intent == null) {
            permissionPending = false
            launchTunnel()
        } else {
            consentLaunchedAt = SystemClock.elapsedRealtime()
            runCatching { consent.launch(intent) }.onFailure {
                permissionPending = false
                vm.message("Android could not open the VPN permission dialog. Check Android VPN settings.")
            }
        }
    }
    val lanAccess =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (allowed) prepare()
            else {
                permissionPending = false
                vm.message(
                    "Local network access was denied. Disable LAN bypass or grant access to continue."
                )
            }
        }
    fun afterNotification() {
        val lan = "android.permission.ACCESS_LOCAL_NETWORK"
        if (
            Build.VERSION.SDK_INT >= 37 &&
                (ui.profile.policy.bypassLan || ui.profile.policy.shareLan) &&
                c.checkSelfPermission(lan) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { lanAccess.launch(lan) }.onFailure {
                permissionPending = false
                vm.message(
                    "Local network access was denied. Disable LAN bypass or grant access to continue."
                )
            }
        } else prepare()
    }
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            afterNotification()
        }
    fun connect() {
        if (permissionPending || launchQueued || ui.busy) return
        if (ui.testing) vm.stopTesting()
        permissionPending = true
        if (
            Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
                .onFailure { afterNotification() }
        } else afterNotification()
    }
    fun add(localId: String? = null, presetMode: Int? = null) {
        importLocalId = localId
        importPresetMode = presetMode
        importing = true
    }
    fun quickImport(raw: String) {
        if (ui.busy) return
        val parsed = Subscriptions.quickImport(raw)
        if (parsed == null) {
            vm.message("Invalid subscription link. Use HTTP or HTTPS.")
            return
        }
        val url = Subscriptions.checked(parsed.url)
        if (url.isHttps)
            vm.add(parsed.name, parsed.url, null, remote = true, consentHttp = false)
        else
            httpImportPrompt = parsed
    }
    fun quickImportClipboard() {
        if (ui.busy) return
        val clip = c.getSystemService(ClipboardManager::class.java)?.primaryClip
        val text =
            if (clip != null && clip.itemCount > 0)
                clip.getItemAt(0).text?.toString()?.trim().orEmpty()
            else ""
        when {
            text.isBlank() -> vm.message("No text on clipboard.")
            text.length > 4194304 -> vm.message("Clipboard text exceeds 4 MiB.")
            else -> quickImport(text)
        }
    }
    /**
     * The connect flow after any credential prompt: plain-link
     * warning, or straight to connecting. There is no Psiphon chain
     * question at connect time; the chain direction lives only in
     * the saved Psiphon profile.
     */
    fun proceedConnect() {
        when {
            chosen == null ->
                if (ui.profile.nodes.isEmpty()) add() else showServers()
            chosen.plain -> plainDialog = true
            else -> connect()
        }
    }
    LaunchedEffect(ui.message) {
        ui.message?.let {
            Toast.makeText(c, trMessage(ui.profile.policy.language, it), Toast.LENGTH_LONG)
                .show()
            vm.message(null)
        }
    }
    var lastImport by rememberSaveable { mutableIntStateOf(ui.imports) }
    LaunchedEffect(ui.imports) {
        if (ui.imports > lastImport) {
            importing = false
            quickScanning = false
            httpImportPrompt = null
            manual = false
            editing = null
            editingNode = null
            editingAether = null
            editingVpn = null
            editingPsiphon = null
            editingTor = null
            vm.clearLink()
            showServers()
        }
        lastImport = ui.imports
    }
    BackHandler(enabled = showSettings || showRouting || showApps || showLogs || showGps) {
        when {
            showGps -> showGps = false
            showLogs -> showLogs = false
            showApps -> showApps = false
            showRouting -> showRouting = false
            showSettings -> showSettings = false
        }
    }
    val rtlFont = if (langOf(ui.profile.policy.language).rtl) vazirmatn(c) else null
    MaterialTheme(
        typography =
            if (rtlFont != null)
                Typography(
                    bodyLarge =
                        MaterialTheme.typography.bodyLarge.copy(
                            fontFamily =
                                rtlFont
                        ),
                    bodyMedium =
                        MaterialTheme.typography.bodyMedium.copy(
                            fontFamily =
                                rtlFont
                        ),
                    titleLarge =
                        MaterialTheme.typography.titleLarge.copy(
                            fontFamily =
                                rtlFont
                        ),
                    labelLarge =
                        MaterialTheme.typography.labelLarge.copy(
                            fontFamily =
                                rtlFont
                        ),
                )
            else Typography(),
        colorScheme =
            if (darkTheme)
                darkColorScheme(
                    primary = accent,
                    onPrimary = OnAccent,
                    primaryContainer = accent.copy(alpha = .22f),
                    onPrimaryContainer = Ice,
                    secondary = Violet,
                    onSecondary = OnAccent,
                    secondaryContainer = Violet.copy(alpha = .22f),
                    onSecondaryContainer = Ice,
                    tertiary = Coral,
                    onTertiary = OnAccent,
                    background = Ink,
                    surface = Panel,
                    surfaceVariant = Line,
                    surfaceContainer = Panel,
                    surfaceContainerHigh = Panel,
                    surfaceContainerHighest = Panel,
                    onBackground = Ice,
                    onSurface = Ice,
                    onSurfaceVariant = Mist,
                    outline = Line,
                    outlineVariant = Line,
                    error = Coral,
                    onError = OnAccent,
                )
            else
                lightColorScheme(
                    primary = accent,
                    onPrimary = Color.White,
                    primaryContainer = pastel,
                    onPrimaryContainer = Ice,
                    secondary = Violet,
                    onSecondary = Color.White,
                    secondaryContainer = Color(0xffe3deff),
                    onSecondaryContainer = Ice,
                    tertiary = Coral,
                    onTertiary = Color.White,
                    background = Ink,
                    surface = Panel,
                    surfaceVariant = Line,
                    surfaceContainer = Panel,
                    surfaceContainerHigh = Panel,
                    surfaceContainerHighest = Panel,
                    onBackground = Ice,
                    onSurface = Ice,
                    onSurfaceVariant = Mist,
                    outline = Line,
                    outlineVariant = Line,
                    error = Coral,
                    onError = Color.White,
                ),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ice,
            LocalLayoutDirection provides directionOf(ui.profile.policy.language),
            LocalLang provides ui.profile.policy.language,
            /*
             * Paragraph direction follows the app language, so Persian/Arabic
             * helper texts stay right-aligned even when they start with a
             * Latin word (HTTP, sing-box, ...). Technical fields opt out
             * with an explicit LTR text style.
             */
            LocalTextStyle provides
                LocalTextStyle.current.copy(
                    textDirection =
                        if (langOf(ui.profile.policy.language).rtl) TextDirection.Rtl
                        else TextDirection.Ltr,
                    textAlign = TextAlign.Start,
                ),
        ) {
            Box(Modifier.fillMaxSize()) {
                AppBackdrop(
                    isDark = ui.profile.policy.theme != "light",
                    accent = accent,
                    modifier = Modifier.matchParentSize(),
                )
                if (ui.loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                    return@Box
                }
                if (ui.locked) {
                    Text(
                        tr(
                            LocalLang.current,
                            "Unable to unlock your profiles. Check the device lock and restart Arq.",
                        ),
                        Modifier.align(Alignment.Center).padding(28.dp),
                    )
                    return@Box
                }
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth()) {
                        AnimatedContent(
                            targetState =
                                when {
                                    showGps -> 6
                                    showLogs -> 5
                                    showApps -> 4
                                    showRouting -> 2
                                    showSettings -> 3
                                    else -> 0
                                },
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "Screen",
                        ) { index ->
                            when (index) {
                                0 -> homeState.SaveableStateProvider("home") {
                                    Servers(
                                        ui,
                                        vm,
                                        listState = homeList,
                                        onImport = { localId -> add(localId) },
                                        // External link presets URL (type 0).
                                        onImportUrl = { add(null, 0) },
                                        onChosen = {},
                                        onEdit = { src ->
                                            val node = src?.nodes?.singleOrNull()
                                            when {
                                                src != null && node?.kind == "aether" ->
                                                    editingAether = src to node
                                                src != null && node?.kind == "psiphon" ->
                                                    editingPsiphon = src to node
                                                src != null && node?.kind == "tor" ->
                                                    editingTor = src to node
                                                src != null && node != null &&
                                                    VpnProfiles.editableInVpnForm(node) ->
                                                    editingVpn = src to node
                                                else -> {
                                                    editing = src
                                                    editingNode = node
                                                    manualLocalId = null
                                                    manual = true
                                                }
                                            }
                                        },
                                        onEditNode = { src, node ->
                                            when {
                                                node.kind == "aether" ->
                                                    editingAether = src to node
                                                node.kind == "psiphon" ->
                                                    editingPsiphon = src to node
                                                node.kind == "tor" ->
                                                    editingTor = src to node
                                                VpnProfiles.editableInVpnForm(node) ->
                                                    editingVpn = src to node
                                                else -> {
                                                    editing = src
                                                    editingNode = node
                                                    manual = true
                                                }
                                            }
                                        },
                                    ) {
                                        val connectedEntry =
                                            remember(ui.profile, session.sourceId, session.id) {
                                                ui.profile.findNode(session.sourceId, session.id)
                                            }
                                        Home(
                                            ui.profile,
                                            session,
                                            ui.busy || permissionPending,
                                            onAdd = { add() },
                                            onQuickImport = ::quickImportClipboard,
                                            onQrImport = { if (!ui.busy) quickScanning = true },
                                            onSettings = { showSettings = true },
                                            onLogs = { showLogs = true },
                                            onToggleServerLock = { wantLocked ->
                                                if (wantLocked) vm.setServerLock(true)
                                                else unlockServerLockPrompt = true
                                            },
                                            killSwitchOn = killSwitchOn,
                                            onKillSwitch = { killSwitchPrompt = true },
                                            connectingSince = connectingSince,
                                            isScrolling = { homeList.isScrollInProgress },
                                            ping = connectedEntry?.let { (source, node) ->
                                                ui.ping[pingKey(source.id, node.id)]
                                            },
                                            onPing = {
                                                connectedEntry?.let { (source, node) ->
                                                    vm.measureNode(source.id, node)
                                                }
                                            },
                                            onPower = {
                                                when (session.phase) {
                                                    Phase.ON,
                                                    Phase.STARTING -> Tunnel.stop(c, StopReason.USER_HOME)
                                                    Phase.OFF ->
                                                        /*
                                                         * An OpenVPN profile
                                                         * without saved
                                                         * credentials (an
                                                         * auth-user-pass .ovpn)
                                                         * asks for them first,
                                                         * then connects.
                                                         */
                                                        if (chosen != null &&
                                                            VpnProfiles.needsCredentials(chosen)
                                                        )
                                                            credentialPrompt = chosen
                                                        else proceedConnect()
                                                    else -> Unit
                                                }
                                            },
                                        )
                                    }
                                }
                                2 -> homeState.SaveableStateProvider("routing") {
                                    Routing(
                                        ui,
                                        vm,
                                        openApps = {
                                            vm.readApps()
                                            showApps = true
                                        },
                                        onBack = { showRouting = false },
                                    )
                                }
                                3 -> homeState.SaveableStateProvider("settings") {
                                    Settings(
                                        ui,
                                        vm,
                                        openRouting = { showRouting = true },
                                        openGpsGuide = { showGps = true },
                                        onBack = { showSettings = false },
                                    )
                                }
                                4 -> Apps(ui, vm) { showApps = false }
                                5 -> {
                                    val session by Tunnel.live.collectAsStateWithLifecycle()
                                    LogPage(ui.profile.policy, session) { showLogs = false }
                                }
                                6 -> GpsGuide { showGps = false }
                            }
                        }
                        if (ui.busy && ui.refreshModal == null)
                            LinearProgressIndicator(
                                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                            )
                    }
                }
            }
            if (importing)
                key(link, importPresetMode) {
                    ImportDialog(
                        ui.busy,
                        vm,
                        link,
                        ui.profile,
                        presetLocalId = importLocalId,
                        presetMode = importPresetMode,
                        onManual = { localId ->
                            importing = false
                            vm.clearLink()
                            editing = null
                            editingNode = null
                            editingAether = null
                            editingVpn = null
                            editingPsiphon = null
                            editingTor = null
                            manualLocalId = localId
                            manual = true
                        },
                    ) {
                        importing = false
                        vm.clearLink()
                    }
                }
            if (manual)
                ManualDialog(
                    ui.busy,
                    editing,
                    vm,
                    profile = ui.profile,
                    previousNode = editingNode,
                    presetLocalId = manualLocalId,
                ) {
                    manual = false
                    editing = null
                    editingNode = null
                }
            editingAether?.let { (src, node) ->
                AetherDialog(ui.busy, src, node, ui.profile, vm) { editingAether = null }
            }
            editingVpn?.let { (src, node) ->
                VpnDialog(ui.busy, src, node, ui.profile, vm) { editingVpn = null }
            }
            editingPsiphon?.let { (src, node) ->
                PsiphonDialog(ui.busy, src, node, ui.profile, vm) {
                    editingPsiphon = null
                }
            }
            editingTor?.let { (src, node) ->
                TorDialog(ui.busy, src, node, ui.profile, vm) {
                    editingTor = null
                }
            }
            credentialPrompt?.let { node ->
                OpenVpnCredentialsDialog(
                    node,
                    enabled = !ui.busy,
                    dismiss = { credentialPrompt = null },
                ) { username, password ->
                    credentialPrompt = null
                    vm.saveOpenVpnCredentials(node, username, password) {
                        proceedConnect()
                    }
                }
            }
            if (quickScanning)
                QrScannerDialog(
                    onResult = {
                        quickScanning = false
                        quickImport(it)
                    },
                    onDismiss = { quickScanning = false },
                    onError = {
                        quickScanning = false
                        vm.message("Camera is not available on this device.")
                    },
                )
            httpImportPrompt?.let { item ->
                AlertDialog(
                    onDismissRequest = { httpImportPrompt = null },
                    title = { Text(tr(LocalLang.current, "Allow HTTP for this subscription")) },
                    text = {
                        Text(
                            tr(
                                LocalLang.current,
                                "HTTP exposes your subscription token and lets others change this list in transit. Refreshes will also use HTTP.",
                            )
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                httpImportPrompt = null
                                vm.add(item.name, item.url, null, remote = true, consentHttp = true)
                            }
                        ) {
                            Text(tr(LocalLang.current, "Continue"))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { httpImportPrompt = null }) {
                            Text(tr(LocalLang.current, "Cancel"))
                        }
                    },
                )
            }
            ui.refreshModal?.let { modal ->
                ProfileRefreshModal(
                    state = modal,
                    onCancel = vm::cancelRefresh,
                    onDismiss = vm::dismissRefreshModal,
                    onRetry = vm::retryFailedRefresh,
                )
            }
            if (unlockServerLockPrompt)
                AlertDialog(
                    onDismissRequest = { unlockServerLockPrompt = false },
                    title = { Text(tr(LocalLang.current, "Turn off Server lock?")) },
                    text = {
                        Text(
                            tr(
                                LocalLang.current,
                                "Arq still retries your chosen server first after an interruption, and only switches to another available server if it fails. Healthy connections stay on your current server.",
                            )
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                unlockServerLockPrompt = false
                                vm.setServerLock(false)
                            }
                        ) {
                            Text(tr(LocalLang.current, "Turn off"))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { unlockServerLockPrompt = false }) {
                            Text(tr(LocalLang.current, "Keep on"))
                        }
                    },
                )
            if (killSwitchPrompt) {
                val lang = LocalLang.current
                val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                val proxyMode = ui.profile.policy.serviceMode == "proxy"
                val canOpenSettings = supported && (!proxyMode || killSwitchOn != false)
                AlertDialog(
                    onDismissRequest = { killSwitchPrompt = false },
                    title = { Text(tr(lang, "Kill switch")) },
                    text = {
                        Text(
                            tr(
                                lang,
                                when {
                                    !supported -> "The kill switch requires Android 7 or later."
                                    proxyMode && killSwitchOn == false ->
                                        "Switch Arq to VPN mode in Tunnel settings before enabling the kill switch."
                                    proxyMode ->
                                        "The kill switch requires VPN mode. To use Proxy mode, turn off “Block connections without VPN” in Arq’s Android VPN settings."
                                    killSwitchOn == true ->
                                        "Android blocks traffic outside Arq, including during recovery. To turn off the kill switch, open Arq’s Android VPN settings and turn off “Block connections without VPN”."
                                    else ->
                                        "Tap the gear next to Arq in Android’s VPN settings. Turn on “Always-on VPN”, then use “Block connections without VPN” to control the kill switch. It blocks traffic outside Arq, including during recovery."
                                },
                            )
                        )
                    },
                    confirmButton = {
                        if (canOpenSettings) {
                            TextButton(onClick = {
                                killSwitchPrompt = false
                                runCatching {
                                    c.startActivity(Intent(AndroidSettings.ACTION_VPN_SETTINGS))
                                }.onFailure { vm.message("Could not open VPN settings.") }
                            }) { Text(tr(lang, "Open VPN settings")) }
                        } else {
                            TextButton(onClick = { killSwitchPrompt = false }) {
                                Text(tr(lang, "Close"))
                            }
                        }
                    },
                    dismissButton = {
                        if (canOpenSettings) {
                            TextButton(onClick = { killSwitchPrompt = false }) {
                                Text(tr(lang, "Cancel"))
                            }
                        }
                    },
                )
            }
            if (plainDialog)
                AlertDialog(
                    onDismissRequest = { plainDialog = false },
                    title = {
                        Text(
                            tr(
                                LocalLang.current,
                                if (chosen?.kind == "native") "Use native routing?"
                                else "Unencrypted server link",
                            )
                        )
                    },
                    text = {
                        Text(
                            tr(
                                LocalLang.current,
                                if (chosen?.kind == "native")
                                    "This profile can override Veloce routing and DNS and send traffic directly. Only continue if you reviewed it."
                                else
                                    "This server link does not encrypt its transport. Use only a trusted provider.",
                            )
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                plainDialog = false
                                connect()
                            }
                        ) {
                            Text(tr(LocalLang.current, "Continue"))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { plainDialog = false }) {
                            Text(tr(LocalLang.current, "Cancel"))
                        }
                    },
                )
        }
    }
}

/** Screen title with a description and an optional trailing slot. */
@Composable
fun Title(text: String, description: String, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(5.dp)
                .height(46.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Brush.verticalGradient(listOf(tint, Violet)))
        )
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                tr(LocalLang.current, text),
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = if (langOf(LocalLang.current).rtl) 0.sp else (-1).sp,
                maxLines = 1,
            )
            Text(
                trMessage(LocalLang.current, description),
                color = Mist,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
        trailing()
    }
}

/** The rounded card container used across screens. */
@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    padding: androidx.compose.ui.unit.Dp = 18.dp,
    spacing: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(26.dp), clip = false)
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.verticalGradient(
                    if (darkTheme) listOf(Color(0xff181d30), Panel)
                    else listOf(Color.White, Color(0xfff6f8fd))
                )
            )
            .border(1.dp, Line, RoundedCornerShape(26.dp))
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** A small section label above a card or field. */
@Composable
fun Label(name: String) {
    Row(
        Modifier.padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier.size(6.dp)
                .background(Brush.linearGradient(listOf(tint, Violet)), CircleShape)
        )
        Text(
            tr(LocalLang.current, name).uppercase(),
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = if (langOf(LocalLang.current).rtl) 0.sp else 1.6.sp,
        )
    }
}

/** A round icon button with a content description. */
@Composable
fun RoundIcon(image: ImageVector, description: String, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier.size(48.dp)
                .shadow(10.dp, CircleShape, clip = false)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        if (darkTheme) listOf(Color(0xff1d233c), Panel)
                        else listOf(Color.White, Color(0xffeef2fa))
                    )
                )
                .border(1.dp, Line, CircleShape),
    ) {
        Icon(image, tr(LocalLang.current, description), tint = if (enabled) Ice else Mist)
    }
}

/** A title line over a muted detail line. */
@Composable
fun TwoLines(name: String, detail: String, modifier: Modifier = Modifier, translate: Boolean = true) {
    val lang = LocalLang.current
    Column(modifier) {
        Text(
            if (translate) trMessage(lang, name) else name,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (translate) trMessage(lang, detail) else detail,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = Mist,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
