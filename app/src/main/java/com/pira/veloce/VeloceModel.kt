/**
 * Main view model: state, subscriptions, connection and testing.
 * The UI observes its single ScreenState flow.
 */
package com.pira.veloce

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Delay-test result for one node. */
data class Delay(
    val median: Int? = null,
    val success: Int = 0,
    val busy: Boolean = false,
    val range: String = "",
    val problem: String? = null,
    val batch: Boolean = false,
) {
    val label
        get() =
            when {
                busy -> "Testing…"
                median != null -> "$median ms"
                else -> if (problem == "Stopped") "Stopped" else "No ping"
            }
}

internal fun pingKey(sourceId: String, nodeId: String): String = "$sourceId:$nodeId"

internal data class PingPlan(
    val todo: List<Node>,
    val targetKeys: Set<String>,
    val keysByNodeId: Map<String, List<String>>,
)

internal fun buildPingPlan(
    targets: List<Pair<String, Node>>,
    currentPing: Map<String, Delay>,
): PingPlan {
    val uniqueTargets =
        targets.distinctBy { (srcId, node) -> pingKey(srcId, node.id) }.filterNot { (srcId, node) ->
            VpnProfiles.hasNoDelayTest(node) || currentPing[pingKey(srcId, node.id)]?.busy == true
        }
    return PingPlan(
        todo = uniqueTargets.map { it.second }.distinctBy { it.id },
        targetKeys = uniqueTargets.mapTo(HashSet()) { (srcId, node) -> pingKey(srcId, node.id) },
        keysByNodeId = uniqueTargets.groupBy({ it.second.id }) { (srcId, node) -> pingKey(srcId, node.id) },
    )
}

internal fun prunePingForProfile(
    ping: Map<String, Delay>,
    profile: Profile,
): Map<String, Delay> {
    val valid = profile.sources.flatMapTo(HashSet()) { src ->
        src.nodes.map { node -> pingKey(src.id, node.id) }
    }
    return ping.filterKeys { it in valid }
}

/** Lifecycle state of a subscription or Test All ping batch. */
enum class PingBatchStatus { RUNNING, COMPLETED, STOPPED }

/** Progress and transient summary state for a batch ping run. */
data class PingBatchProgress(
    val status: PingBatchStatus,
    val completed: Int,
    val total: Int,
    val unavailable: Int = 0,
    val serial: Long = 0L,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

internal const val PING_SUMMARY_DURATION_MS = 3500L

internal fun computePingBatchProgress(
    total: Int,
    settledUnavailableByKey: Map<String, Boolean>,
    serial: Long,
    status: PingBatchStatus = PingBatchStatus.RUNNING,
): PingBatchProgress {
    val completed = settledUnavailableByKey.size.coerceAtMost(total)
    val unavailable = settledUnavailableByKey.values.count { it }.coerceAtMost(completed)
    return PingBatchProgress(
        status = status,
        completed = completed,
        total = total,
        unavailable = unavailable,
        serial = serial,
    )
}

internal fun stopPingBatchProgress(progress: PingBatchProgress?): PingBatchProgress? =
    if (progress != null && progress.status == PingBatchStatus.RUNNING)
        progress.copy(status = PingBatchStatus.STOPPED)
    else progress

internal fun pruneSourcePingProgress(
    progress: Map<String, PingBatchProgress>,
    profile: Profile,
): Map<String, PingBatchProgress> {
    val validIds = profile.sources.mapTo(HashSet()) { it.id }
    return progress.filterKeys { it in validIds }
}

/** Outcome phase for the profile refresh modal. */
enum class RefreshPhase { RUNNING, SUCCESS, PARTIAL, FAILED }

/** Result of refreshing a single subscription source. */
data class SourceRefreshOutcome(
    val sourceId: String,
    val name: String,
    val ok: Boolean,
    val serverCount: Int = 0,
    val previousCount: Int = 0,
    val error: String? = null,
)

/** Phase for the automatic launch update-then-ping sequence. */
enum class LaunchSyncPhase { IDLE, UPDATING, PINGING }

/** UI state for the automatic launch update-then-ping sequence. */
data class LaunchSyncState(
    val phase: LaunchSyncPhase = LaunchSyncPhase.IDLE,
    val completedSources: Int = 0,
    val totalSources: Int = 0,
    val currentSourceName: String = "",
) {
    val active: Boolean
        get() = phase != LaunchSyncPhase.IDLE

    val updateFraction: Float
        get() =
            if (totalSources <= 0) 0f
            else ((completedSources + 0.15f) / totalSources.toFloat()).coerceIn(0f, 1f)
}

internal fun shouldRunLaunchSync(
    policy: Policy,
    sources: List<Source>,
    tunnelPhase: Phase,
): Boolean =
    policy.autoUpdateAndPing && tunnelPhase == Phase.OFF && sources.isNotEmpty()

internal fun canManualStopTesting(
    launchSyncActive: Boolean,
    hasLockedTest: Boolean,
    force: Boolean,
): Boolean = force || (!launchSyncActive && !hasLockedTest)

internal fun pingSortKey(delay: Delay?): Int =
    when {
        delay == null || delay.busy || delay.problem == "Stopped" -> Int.MAX_VALUE - 1
        delay.median != null && delay.median >= 0 -> delay.median
        else -> Int.MAX_VALUE
    }

internal fun sortNodesByPing(
    sourceId: String,
    nodes: List<Node>,
    ping: Map<String, Delay>,
): List<Node> =
    nodes.sortedBy { pingSortKey(ping[pingKey(sourceId, it.id)]) }

internal fun formatLaunchUpdateSubtitle(
    sync: LaunchSyncState,
    lang: String = "en",
): String =
    if (sync.totalSources > 1)
        "${tr(lang, "Updating profiles")} · ${(sync.completedSources + 1).coerceAtMost(sync.totalSources)}/${sync.totalSources}"
    else
        tr(lang, "Updating profile…")

/** UI state for the in-app profile refresh modal. */
data class RefreshModalState(
    val phase: RefreshPhase,
    val total: Int,
    val completed: Int = 0,
    val currentName: String = "",
    val outcomes: List<SourceRefreshOutcome> = emptyList(),
)

internal fun resolveRefreshPhase(outcomes: List<SourceRefreshOutcome>): RefreshPhase {
    if (outcomes.isEmpty()) return RefreshPhase.FAILED
    val okCount = outcomes.count { it.ok }
    return when {
        okCount == outcomes.size -> RefreshPhase.SUCCESS
        okCount == 0 -> RefreshPhase.FAILED
        else -> RefreshPhase.PARTIAL
    }
}

internal fun refreshErrorSummary(error: Throwable): String =
    when (error) {
        is ImportError -> error.message?.takeIf { it.isNotBlank() } ?: "Invalid subscription feed."
        is java.net.SocketTimeoutException -> "Connection timed out."
        is java.net.UnknownHostException -> "Could not resolve server address."
        is javax.net.ssl.SSLException -> "Secure connection (TLS) failed."
        is java.io.IOException -> "Network connection failed."
        else -> "Invalid or empty server list."
    }

/** One installed app, for the per-app proxy picker. */
data class Installed(val id: String, val label: String, val icon: android.graphics.Bitmap? = null)

/** The single UI state the screens observe. */
data class ScreenState(
    val profile: Profile = Profile(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val locked: Boolean = false,
    val apps: List<Installed>? = null,
    val ping: Map<String, Delay> = emptyMap(),
    val testing: Boolean = false,
    val testingAll: Boolean = false,
    val testingSources: Set<String> = emptySet(),
    val allPingProgress: PingBatchProgress? = null,
    val sourcePingProgress: Map<String, PingBatchProgress> = emptyMap(),
    val update: UpdateState = UpdateState(),
    val core: String = "Loading…",
    val message: String? = null,
    val imports: Int = 0,
    val serverLabels: ServerListLabels = ServerListLabels(),
    val refreshModal: RefreshModalState? = null,
    val launchSync: LaunchSyncState = LaunchSyncState(),
)

/** Main view model (see the file header). */
class VeloceModel(private val app: Application) : AndroidViewModel(app) {
    private val state = MutableStateFlow(ScreenState())
    val ui = state.asStateFlow()
    private val pending = MutableStateFlow<Incoming?>(null)
    private var reconnectJob: Job? = null
    private var refreshJob: Job? = null
    private var launchSyncJob: Job? = null
    private var failoverProbeJob: Job? = null
    @Volatile private var activeRefreshCall: okhttp3.Call? = null
    @Volatile private var launchSyncCall: okhttp3.Call? = null

    /*
     * Serializes all Vault mutations so quiet taps (server selection,
     * Server lock toggle) never flash busy UI chrome while still
     * guaranteeing ordered Vault writes before Tunnel.launch / reconnect.
     */
    private var mutating: Boolean = false
    private var pendingPolicy: Pair<Policy, () -> Unit>? = null
    private var pendingSelection: Triple<String, String, () -> Unit>? = null
    private var pendingServerLock: Boolean? = null
    private var pendingAutoUpdateAndPing: Boolean? = null
    private var pendingSortByPing: Boolean? = null
    private val pendingAfterWrite = mutableListOf<() -> Unit>()

    /**
     * Run [action] immediately when no Vault mutation is in flight, or
     * right after any pending quiet write finishes persisting to Vault.
     */
    fun afterPendingWrite(action: () -> Unit) {
        if (
            !mutating &&
                pendingSelection == null &&
                pendingServerLock == null &&
                pendingAutoUpdateAndPing == null &&
                pendingSortByPing == null &&
                pendingPolicy == null
        ) {
            action()
        } else {
            pendingAfterWrite += action
        }
    }

    private fun drainPendingMutations() {
        val nextSelection = pendingSelection
        if (nextSelection != null) {
            pendingSelection = null
            select(nextSelection.first, nextSelection.second, nextSelection.third)
            return
        }
        val nextLock = pendingServerLock
        if (nextLock != null) {
            pendingServerLock = null
            setServerLock(nextLock)
            return
        }
        val nextAutoSync = pendingAutoUpdateAndPing
        if (nextAutoSync != null) {
            pendingAutoUpdateAndPing = null
            setAutoUpdateAndPing(nextAutoSync)
            return
        }
        val nextSort = pendingSortByPing
        if (nextSort != null && !state.value.busy) {
            pendingSortByPing = null
            setSortByPing(nextSort)
            return
        }
        val nextPolicy = pendingPolicy
        if (nextPolicy != null) {
            pendingPolicy = null
            save(nextPolicy.first, nextPolicy.second)
            return
        }
        while (!mutating && !state.value.busy && pendingAfterWrite.isNotEmpty()) {
            val next = pendingAfterWrite.removeAt(0)
            next()
        }
    }

    /** True when editing [id] changes the live chain's hops. */
    private fun affectsLive(id: String?): Boolean {
        if (id == null) return false
        val profile = state.value.profile
        if (profile.selected == id) return true
        val selected = profile.nodes.find { it.id == profile.selected }
            ?: return false
        return Chain.partnerIdOf(selected) == id
    }

    /**
     * Seamless reconnect after a tunnel-affecting settings change
     * while connected: coalesce rapid edits (typing, toggles) into
     * one reconnect, and never reconnect a tunnel the user stopped.
     */
    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob =
            viewModelScope.launch {
                delay(1200)
                val phase = Tunnel.live.value.phase
                if (phase == Phase.ON || phase == Phase.STARTING)
                    Tunnel.reconnect(app, StopReason.RECONNECT_SETTINGS)
            }
    }
    val incoming = pending.asStateFlow()

    fun clearLink() {
        pending.value = null
    }

    fun offerLink(text: String) {
        val value = Subscriptions.read(text)
        if (value == null) message("Invalid subscription link. Use HTTP or HTTPS.")
        else pending.value = value
    }

    private data class ActiveTest(
        val job: Job,
        val all: Boolean,
        val sourceId: String?,
        val locked: Boolean = false,
    )
    private val activeTests = mutableListOf<ActiveTest>()
    private var allPingSummaryJob: Job? = null
    private val sourcePingSummaryJobs = mutableMapOf<String, Job>()

    private fun scheduleAllPingSummaryClear(serial: Long) {
        allPingSummaryJob?.cancel()
        allPingSummaryJob =
            viewModelScope.launch {
                delay(PING_SUMMARY_DURATION_MS)
                state.update { s ->
                    if (s.allPingProgress?.serial == serial &&
                        s.allPingProgress.status != PingBatchStatus.RUNNING
                    ) s.copy(allPingProgress = null)
                    else s
                }
            }
    }

    private fun scheduleSourcePingSummaryClear(sourceId: String, serial: Long) {
        sourcePingSummaryJobs.remove(sourceId)?.cancel()
        sourcePingSummaryJobs[sourceId] =
            viewModelScope.launch {
                delay(PING_SUMMARY_DURATION_MS)
                state.update { s ->
                    val cur = s.sourcePingProgress[sourceId]
                    if (cur?.serial == serial && cur.status != PingBatchStatus.RUNNING)
                        s.copy(sourcePingProgress = s.sourcePingProgress - sourceId)
                    else s
                }
            }
    }

    private fun cancelSummaryJobs() {
        allPingSummaryJob?.cancel()
        allPingSummaryJob = null
        sourcePingSummaryJobs.values.forEach { it.cancel() }
        sourcePingSummaryJobs.clear()
    }

    private val testEpoch = java.util.concurrent.atomic.AtomicLong()
    private val testSerial = java.util.concurrent.atomic.AtomicLong()
    private val testOwners = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val slots = Semaphore(3)
    private val http =
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    private val launchSyncHttp =
        http.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()

    init {
        ConnectionLog.installCrashHandler(app)
        viewModelScope.launch {
            try {
                val (p, serverLabels, recoveredProblem) =
                    withContext(Dispatchers.IO) {
                        val profile = Vault.read(app)
                        warmStrings(profile.policy.language)
                        val recovered =
                            if (Tunnel.live.value.phase == Phase.OFF)
                                ConnectionLog.recoverPreviousSession(app)
                            else null
                        Triple(profile, ServerListLabels.from(profile), recovered)
                    }
                if (recoveredProblem != null &&
                    Tunnel.live.value.phase == Phase.OFF &&
                    Tunnel.live.value.problem == null &&
                    Tunnel.live.value.disconnectNote == null
                ) {
                    Tunnel.live.value = Session(problem = recoveredProblem)
                }
                /*
                 * Show the UI as soon as the profiles are read.
                 * Native core setup (loading the Go library and
                 * starting its front service) used to gate this
                 * just to fill in the About version string, which
                 * froze cold start on mid-range phones such as
                 * the Redmi Note 10; the version is a constant,
                 * and the core warms up below, off the startup
                 * path. Every core user (parse, delay test,
                 * connect) ensures setup itself, so nothing waits
                 * for the warm-up.
                 */
                Tunnel.autoRecoverRevoke = p.policy.autoRecoverRevoke
                Tunnel.autoSwitchGuard.setServerLock(p.policy.serverLock)
                state.update {
                    it.copy(profile = p, loading = false, core = Core.VERSION, serverLabels = serverLabels)
                }
                watchAutoSwitch()
                watchHomePing()
                watchQuickControls()
                watchTunnelForLaunchSync()
                viewModelScope.launch {
                    val ready =
                        withContext(Dispatchers.IO) {
                            runCatching { Core.coreVersion(app) }.isSuccess
                        }
                    if (!ready) state.update { it.copy(core = "Unavailable") }
                }
                if (p.policy.autoUpdate) {
                    viewModelScope.launch {
                        delay(2500)
                        checkUpdates()
                    }
                }
                if (shouldRunLaunchSync(p.policy, p.sources, Tunnel.live.value.phase)) {
                    runLaunchSync()
                }
            } catch (_: Exception) {
                state.value =
                    ScreenState(
                        loading = false,
                        locked = true,
                        message = "Could not open encrypted profiles. Your data was left untouched.",
                    )
            }
        }
    }

    private fun watchQuickControls() {
        viewModelScope.launch(Dispatchers.IO) {
            state.map { ui ->
                Triple(ui.profile.currentRef, ui.profile.current?.name, ui.profile.policy.language)
            }.distinctUntilChanged().collect { QuickToggle.refresh(app) }
        }
    }

    private fun watchTunnelForLaunchSync() {
        viewModelScope.launch {
            Tunnel.live
                .map { it.phase }
                .distinctUntilChanged()
                .collect { phase ->
                    if (phase != Phase.OFF && state.value.launchSync.active) {
                        abortLaunchSyncForTunnel()
                    }
                }
        }
    }

    private fun abortLaunchSyncForTunnel() {
        launchSyncCall?.cancel()
        launchSyncCall = null
        launchSyncJob?.cancel()
        launchSyncJob = null
        if (activeTests.any { it.locked }) {
            stopTesting(summarize = false, force = true)
        }
        state.update {
            if (it.launchSync.active) it.copy(launchSync = LaunchSyncState()) else it
        }
    }

    private suspend fun commitLaunchRefreshedSources(updatedById: Map<String, Source>) {
        if (updatedById.isEmpty()) return
        suspendCancellableCoroutine<Unit> { cont ->
            afterPendingWrite {
                if (cont.isActive) cont.resumeWith(Result.success(Unit))
            }
        }
        if (Tunnel.live.value.phase != Phase.OFF) return
        mutating = true
        try {
            val (fixed, labels) =
                withContext(Dispatchers.IO) {
                    val base = state.value.profile
                    val merged =
                        base.copy(
                            sources = base.sources.map { updatedById[it.id] ?: it }
                        )
                    if (merged.sources.sumOf { it.nodes.size } > 3000)
                        throw ImportError("Total server limit (3,000) exceeded.")
                    val normalized = merged.normalizedSelection()
                    val nextLabels = ServerListLabels.from(normalized)
                    Vault.write(app, normalized)
                    normalized to nextLabels
                }
            state.update { st ->
                val nextPing = prunePingForProfile(st.ping, fixed)
                Tunnel.pingSnapshot = nextPing
                st.copy(
                    profile = fixed,
                    serverLabels = labels,
                    ping = nextPing,
                    sourcePingProgress = pruneSourcePingProgress(st.sourcePingProgress, fixed),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep previously saved servers untouched if commit fails.
        } finally {
            mutating = false
            drainPendingMutations()
        }
    }

    private fun runLaunchSync() {
        if (launchSyncJob != null || state.value.launchSync.active) return
        val initial = state.value
        if (!shouldRunLaunchSync(initial.profile.policy, initial.profile.sources, Tunnel.live.value.phase)) {
            return
        }
        val remoteTargets = initial.profile.sources.filter { it.url.isNotBlank() }
        val startPhase =
            if (remoteTargets.isNotEmpty()) LaunchSyncPhase.UPDATING else LaunchSyncPhase.PINGING
        state.update {
            it.copy(
                launchSync =
                    LaunchSyncState(
                        phase = startPhase,
                        completedSources = 0,
                        totalSources = remoteTargets.size,
                        currentSourceName = remoteTargets.firstOrNull()?.name.orEmpty(),
                    )
            )
        }
        launchSyncJob =
            viewModelScope.launch {
                var handedOffToPing = false
                try {
                    yield()
                    if (Tunnel.live.value.phase != Phase.OFF) return@launch
                    if (remoteTargets.isNotEmpty()) {
                        val updatedById = linkedMapOf<String, Source>()
                        for ((index, s) in remoteTargets.withIndex()) {
                            ensureActive()
                            if (Tunnel.live.value.phase != Phase.OFF) return@launch
                            state.update { st ->
                                st.copy(
                                    launchSync =
                                        LaunchSyncState(
                                            phase = LaunchSyncPhase.UPDATING,
                                            completedSources = index,
                                            totalSources = remoteTargets.size,
                                            currentSourceName = s.name,
                                        )
                                )
                            }
                            try {
                                val updated =
                                    withContext(Dispatchers.IO) {
                                        val feed = fetch(s.url, client = launchSyncHttp) {
                                            launchSyncCall = it
                                        }
                                        val nodes = parse(feed.body).first
                                        s.copy(
                                            name = feed.title?.takeIf { s.autoName } ?: s.name,
                                            updated = System.currentTimeMillis(),
                                            nodes = nodes,
                                        )
                                    }
                                updatedById[s.id] = updated
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                if (!currentCoroutineContext().isActive) throw CancellationException()
                            }
                        }
                        ensureActive()
                        if (Tunnel.live.value.phase != Phase.OFF) return@launch
                        if (updatedById.isNotEmpty()) {
                            commitLaunchRefreshedSources(updatedById)
                        }
                    }
                    ensureActive()
                    if (Tunnel.live.value.phase != Phase.OFF) return@launch
                    val latestProfile = state.value.profile
                    val allTargets = latestProfile.sources.flatMap { s -> s.nodes.map { s.id to it } }
                    val plan = buildPingPlan(allTargets, state.value.ping)
                    if (plan.todo.isEmpty()) return@launch
                    state.update { st ->
                        st.copy(launchSync = LaunchSyncState(phase = LaunchSyncPhase.PINGING))
                    }
                    handedOffToPing =
                        measureTargets(allTargets, all = true, sourceId = null, locked = true)
                } finally {
                    launchSyncCall = null
                    if (launchSyncJob === coroutineContext[Job]) launchSyncJob = null
                    if (!handedOffToPing) {
                        state.update {
                            if (it.launchSync.active) it.copy(launchSync = LaunchSyncState()) else it
                        }
                    }
                }
            }
    }

    /**
     * Keep UI selection synchronized when [TunnelService] performs an
     * automatic failover switch while Server lock is off.
     */
    private fun watchAutoSwitch() {
        viewModelScope.launch {
            Tunnel.autoSwitchedRef.collect { ref ->
                if (ref == null) return@collect
                state.update { st ->
                    val entry = st.profile.findNode(ref.sourceId, ref.nodeId) ?: return@update st
                    st.copy(
                        profile = st.profile.copy(
                            selected = entry.second.id,
                            selectedSourceId = entry.first.id,
                        )
                    )
                }
            }
        }
    }

    /**
     * Home ping: once a connection is up, measure the connected
     * config once and show the result as a ping button under
     * the power button on Home (replacing the "Tap to
     * disconnect" text there); tapping it re-runs the test. Only for
     * configs that have a delay test at all (endpoint/Tor
     * profiles show nothing), and only once per session, so tab
     * switches and recompositions never re-test by themselves.
     *
     * When Server lock is OFF and a connected server fails both the
     * initial probe and a confirmation probe while the device has a
     * default network, ask [TunnelService] to fail over. Healthy
     * sessions always stay on their current server.
     */
    private fun watchHomePing() {
        viewModelScope.launch {
            val delayPolicy = state.map { it.profile.policy }
                .distinctUntilChanged { old, next -> old.delayConfigEquals(next) }
            combine(Tunnel.live, delayPolicy) { session, policy -> session to policy }
                .distinctUntilChanged { (old, oldPolicy), (next, nextPolicy) ->
                    old.phase == next.phase && old.started == next.started &&
                        old.sourceId == next.sourceId && old.id == next.id &&
                        oldPolicy.delayConfigEquals(nextPolicy)
                }
                .collectLatest { (session, _) ->
                    failoverProbeJob?.cancel()
                    if (session.phase != Phase.ON) return@collectLatest
                    val target =
                        state.value.profile.findNode(session.sourceId, session.id)
                            ?: return@collectLatest
                    val (src, node) = target
                    val sourceId = src.id
                    if (VpnProfiles.hasNoDelayTest(node)) return@collectLatest
                    // Let the tunnel settle before the first probe.
                    delay(600)
                    if (!Tunnel.live.value.let {
                            it.phase == Phase.ON && it.id == session.id &&
                                it.started == session.started
                        }
                    ) return@collectLatest
                    measureNode(sourceId, node)
                    // Wait briefly for the first Home probe to settle.
                    val rowKey = pingKey(sourceId, node.id)
                    val firstResult =
                        withTimeoutOrNull(45_000L) {
                            state.map { it.ping[rowKey] }
                                .filter { it != null && !it.busy }
                                .first()
                        } ?: return@collectLatest
                    val currentSession = Tunnel.live.value
                    if (state.value.profile.policy.testType == "url" &&
                        firstResult.median != null && firstResult.median >= 0 &&
                        currentSession.phase == Phase.ON &&
                        currentSession.id == session.id &&
                        currentSession.started == session.started
                    ) {
                        Tunnel.markSessionReachable(session.started)
                    }
                    if (state.value.profile.policy.serverLock ||
                        NetMonitor.defaultNetwork == null ||
                        !isProvenUnavailablePing(canTest = true, delay = firstResult)
                    ) return@collectLatest
                    val expectedToken = Tunnel.autoSwitchGuard.currentGeneration()
                    failoverProbeJob =
                        viewModelScope.launch {
                            delay(1_500L)
                            val liveNow = Tunnel.live.value
                            if (liveNow.phase != Phase.ON ||
                                liveNow.id != session.id ||
                                liveNow.started != session.started ||
                                state.value.profile.policy.serverLock ||
                                !Tunnel.autoSwitchGuard.isStillValid(expectedToken) ||
                                NetMonitor.defaultNetwork == null
                            ) return@launch
                            val confirmJson =
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        Core.delays(
                                            app,
                                            listOf(node),
                                            state.value.profile.policy,
                                            state.value.profile.selected,
                                            all = state.value.profile.nodes,
                                        )[node.id]
                                    }.getOrNull()
                                }
                            val confirmDelay = parseDelayJson(confirmJson)
                            val stillLive = Tunnel.live.value
                            if (stillLive.phase == Phase.ON &&
                                stillLive.id == session.id &&
                                stillLive.started == session.started &&
                                Tunnel.autoSwitchGuard.isStillValid(expectedToken) &&
                                shouldTriggerPostConnectFailover(
                                    serverLock = state.value.profile.policy.serverLock,
                                    hasNetwork = NetMonitor.defaultNetwork != null,
                                    canTest = !VpnProfiles.hasNoDelayTest(node),
                                    initialDelay = firstResult,
                                    confirmationDelay = confirmDelay,
                                )
                            ) {
                                Tunnel.requestFailover(
                                    app,
                                    ServerRef(sourceId, node.id),
                                    node.name,
                                    "Server probe failed",
                                )
                            }
                        }
                }
        }
    }

    fun message(text: String?) {
        state.update { it.copy(message = text) }
    }

    private fun change(
        error: String,
        transform: (Profile) -> Pair<Profile, String?>,
        after: (() -> Unit)? = null,
        allowConnected: Boolean = false,
        showBusy: Boolean = true,
        stopTests: Boolean = true,
    ) {
        val old = state.value
        if (old.locked || old.loading || old.busy) return
        if (mutating) {
            if (showBusy) {
                afterPendingWrite { change(error, transform, after, allowConnected, showBusy, stopTests) }
            }
            return
        }
        if (stopTests && old.testing && !old.launchSync.active) stopTesting(summarize = false)
        if (!allowConnected && Tunnel.live.value.phase != Phase.OFF) {
            message("Disconnect before changing this setting.")
            return
        }
        mutating = true
        if (showBusy) state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val (p, note, serverLabels) =
                    withContext(Dispatchers.IO) {
                        val (next, info) = transform(old.profile)
                        check(next.sources.sumOf { it.nodes.size } <= 3000)
                        val fixed = next.normalizedSelection()
                        val labels = if (fixed.sources === old.profile.sources &&
                            fixed.policy.language == old.profile.policy.language
                        ) old.serverLabels else ServerListLabels.from(fixed)
                        Vault.write(app, fixed)
                        Triple(fixed, info, labels)
                    }
                val clearPing = policyAffectsPing(old.profile.policy, p.policy)
                state.update {
                    val nextPing =
                        if (clearPing) emptyMap()
                        else prunePingForProfile(it.ping, p)
                    Tunnel.pingSnapshot = nextPing
                    it.copy(
                        profile = p,
                        serverLabels = serverLabels,
                        busy = if (showBusy) false else it.busy,
                        message = note,
                        ping = nextPing,
                        allPingProgress =
                            if (clearPing || p.sources.isEmpty()) null
                            else it.allPingProgress,
                        sourcePingProgress =
                            if (clearPing) emptyMap()
                            else pruneSourcePingProgress(it.sourcePingProgress, p),
                    )
                }
                after?.invoke()
            } catch (e: ImportError) {
                state.update { it.copy(busy = if (showBusy) false else it.busy, message = e.message) }
            } catch (_: LinkageError) {
                state.update {
                    it.copy(
                        busy = if (showBusy) false else it.busy,
                        message = "The native library is missing for this CPU.",
                    )
                }
            } catch (_: Exception) {
                state.update { it.copy(busy = if (showBusy) false else it.busy, message = error) }
            } finally {
                mutating = false
                drainPendingMutations()
            }
        }
    }

    fun save(policy: Policy, after: () -> Unit) {
        if (policy.serviceMode == "proxy" &&
            (policy.proxyPort !in 1024..65535 ||
                policy.proxyPort in setOf(17078, 17079))
        ) {
            message("Proxy mode needs a local port from 1024 to 65535.")
            return
        }
        val ruleProblem =
            policy.customRules.firstNotNullOfOrNull {
                RoutingRules.error(it).takeIf { problem -> problem.isNotEmpty() }
            }
        if (ruleProblem != null) {
            message(ruleProblem)
            return
        }
        if (
            policy.shareLan &&
                (policy.lanPort !in 1024..65535 ||
                    policy.lanPort in setOf(17078, 17079, 12334) ||
                    (policy.serviceMode == "proxy" &&
                        policy.lanPort == policy.proxyPort) ||
                    (policy.lanAuth &&
                        (policy.lanUsername.isBlank() ||
                            policy.lanUsername.any {
                                it.isWhitespace() || it == ':'
                            } ||
                            policy.lanPassword.length !in 4..128)))
        ) {
            message(
                "LAN sharing needs a free port from 1024 to 65535; with authentication on, a username and a password of 4–128 characters."
            )
            return
        }
        /**
         * Settings never require a manual disconnect: appearance,
         * language and other non-tunnel changes apply live, and a
         * tunnel-affecting change reconnects seamlessly by itself.
         */
        if (state.value.busy || mutating) {
            // Coalesce: only the newest autosave/reset is kept, and
            // it runs right after the in-flight save finishes.
            pendingPolicy = policy to after
            return
        }
        val oldPolicy = state.value.profile.policy
        val wasConnected = Tunnel.live.value.phase != Phase.OFF
        change(
            "Check DNS, MTU, Mux, fragment delay, test URL and app selection.",
            { p ->
                check(policy.mode != "only" || policy.packages.isNotEmpty())
                Core.validatePolicy(policy.json().toString())
                p.copy(
                    policy =
                        policy.copy(
                            serverLock = p.policy.serverLock,
                            sortByPing = p.policy.sortByPing,
                        )
                ) to "Settings saved"
            },
            {
                Tunnel.autoRecoverRevoke = policy.autoRecoverRevoke
                after()
                if (wasConnected && !oldPolicy.tunnelConfigEquals(policy))
                    scheduleReconnect()
            },
            allowConnected = true,
            stopTests = policyAffectsPing(oldPolicy, policy),
        )
    }

    /**
     * Toggle Server lock live without disconnecting or wiping cached pings.
     * Turning the lock back ON immediately cancels any pending failover probe
     * or in-flight automatic switch.
     */
    fun setServerLock(enabled: Boolean) {
        val old = state.value
        if (old.locked || old.loading || old.busy) return
        failoverProbeJob?.cancel()
        val cancelledPending =
            if (enabled) Tunnel.cancelPendingAutoSwitchAndLock(app)
            else {
                Tunnel.autoSwitchGuard.setServerLock(false)
                false
            }
        if (mutating) {
            pendingServerLock = enabled
            if (enabled && cancelledPending) message("Server lock on · Automatic switch cancelled.")
            return
        }
        val note = if (enabled && cancelledPending) "Server lock on · Automatic switch cancelled." else null
        change(
            "Could not save Server lock setting.",
            { p -> p.copy(policy = p.policy.copy(serverLock = enabled)) to note },
            allowConnected = true,
            showBusy = false,
            stopTests = false,
        )
    }

    /**
     * Toggle automatic launch update-then-ping live without interrupting
     * an in-progress launch sync or touching the running tunnel.
     */
    fun setAutoUpdateAndPing(enabled: Boolean) {
        val old = state.value
        if (old.locked || old.loading || old.busy) return
        state.update {
            it.copy(profile = it.profile.copy(policy = it.profile.policy.copy(autoUpdateAndPing = enabled)))
        }
        if (mutating) {
            pendingAutoUpdateAndPing = enabled
            return
        }
        change(
            "Could not save auto-update setting.",
            { p -> p.copy(policy = p.policy.copy(autoUpdateAndPing = enabled)) to null },
            allowConnected = true,
            showBusy = false,
            stopTests = false,
        )
    }

    /**
     * Toggle Sort by ping live with immediate visual response and quiet persistence.
     */
    fun setSortByPing(enabled: Boolean) {
        val old = state.value
        if (old.locked || old.loading) return
        state.update {
            it.copy(profile = it.profile.copy(policy = it.profile.policy.copy(sortByPing = enabled)))
        }
        if (mutating || old.busy) {
            pendingSortByPing = enabled
            return
        }
        change(
            "Could not save sort setting.",
            { p -> p.copy(policy = p.policy.copy(sortByPing = enabled)) to null },
            allowConnected = true,
            showBusy = false,
            stopTests = false,
        )
    }

    fun select(sourceId: String, id: String, after: () -> Unit) {
        val old = state.value
        if (old.locked || old.loading || old.busy) return
        val live = Tunnel.live.value
        val phase = live.phase
        val alreadySelected =
            pendingSelection == null &&
                !mutating &&
                old.profile.isSelectedRow(sourceId, id) &&
                (phase == Phase.OFF ||
                    (live.id == id && (live.sourceId.isBlank() || live.sourceId == sourceId)))
        if (alreadySelected) {
            after()
            return
        }
        failoverProbeJob?.cancel()
        Tunnel.autoSwitchGuard.cancelAll()
        Tunnel.autoSwitchedRef.value = null
        if (mutating) {
            pendingSelection = Triple(sourceId, id, after)
            return
        }
        val wasConnected = phase == Phase.ON || phase == Phase.STARTING
        change(
            "Could not save your selection.",
            { p -> p.copy(selected = id, selectedSourceId = sourceId) to null },
            {
                after()
                if (wasConnected && pendingSelection == null)
                    Tunnel.reconnect(app, StopReason.RECONNECT_SERVER_SWITCH)
            },
            allowConnected = true,
            showBusy = false,
            stopTests = false,
        )
    }

    fun editSource(src: Source, name: String, url: String) =
        change(
            "Could not edit the subscription.",
            { p ->
                p.copy(
                    sources =
                        p.sources.map {
                            if (it.id == src.id)
                                it.copy(
                                    name = name.ifBlank { it.name },
                                    autoName = it.autoName && (name.isBlank() || name == it.name),
                                    // A local subscription never gains a URL.
                                    url = if (it.local) "" else url.trim(),
                                )
                            else it
                        }
                ) to "Subscription updated"
            },
            allowConnected = true,
        )

    /**
     * Create an empty local subscription (a named group with no URL).
     * Configs are added into it afterwards, one by one or as a list.
     */
    fun createLocalSubscription(name: String) =
        change(
            "Could not create the local subscription.",
            { p ->
                val source =
                    Source(
                        UUID.randomUUID().toString(),
                        name.trim().take(60).ifBlank { "Local subscription" },
                        "",
                        System.currentTimeMillis(),
                        emptyList(),
                        manual = false,
                        local = true,
                    )
                p.copy(sources = listOf(source) + p.sources) to
                    "Local subscription created"
            },
            allowConnected = true,
        )

    fun remove(src: Source) =
        change(
            "Could not remove the source.",
            { p -> p.copy(sources = p.sources.filterNot { it.id == src.id }) to "Source removed" },
        )

    /**
     * Delete one config from its edit dialog (confirmed there).
     * Deleting the config the tunnel is running stops the tunnel
     * first; every other config and source stays as it was.
     */
    fun removeNode(source: Source, node: Node) {
        val live = Tunnel.live.value
        val matchesLive =
            live.phase != Phase.OFF &&
                live.id == node.id &&
                (live.sourceId.isBlank() || live.sourceId == source.id)
        if (
            live.phase != Phase.OFF &&
                (state.value.profile.isSelectedRow(source.id, node.id) || matchesLive)
        )
            Tunnel.stop(app, StopReason.SERVER_DELETED)
        change(
            "Could not delete this config.",
            { p -> p.withoutNode(source, node) to "Config deleted" },
            allowConnected = true,
        )
    }

    private fun limited(input: InputStream): String {
        val buf = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n + out.size() > 4194304) throw ImportError("Subscription exceeds 4 MiB limit.")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    private fun fetch(
        url: String,
        client: OkHttpClient = http,
        onCall: ((okhttp3.Call?) -> Unit)? = null,
    ): SubscriptionFeed {
        val u = Subscriptions.checked(url)
        val req =
            Request.Builder()
                .url(u)
                .header("User-Agent", "Veloce/" + BuildConfig.VERSION_NAME)
                .build()
        val call = client.newCall(req)
        onCall?.invoke(call)
        return try {
            call.execute().use { r ->
                if (!r.isSuccessful) throw ImportError("Server returned HTTP ${r.code}.")
                if (u.isHttps && !r.request.url.isHttps)
                    throw ImportError("HTTPS redirected to insecure HTTP.")
                val body = checkNotNull(r.body).byteStream().use(::limited)
                Subscriptions.feed(body, r.header("profile-title"))
            }
        } finally {
            onCall?.invoke(null)
        }
    }

    private fun parse(text: String, name: String = ""): Pair<List<Node>, String> {
        val data = XhttpImportCompatibility.parse(text) { JSONObject(Core.parseFeed(app, it, name)) }
        val nodes = data.getJSONArray("Nodes").objects().map { Node.read(it) }
        check(nodes.isNotEmpty())
        if (data.optBoolean("AmneziaWG")) return nodes to "AmneziaWG server imported"
        if (data.optBoolean("WireGuard")) return nodes to "WireGuard server imported"
        if (data.optBoolean("Aether")) return nodes to "Aether profile imported"
        val vpnKind = data.optString("VpnKind")
        if (vpnKind.isNotBlank())
            return nodes to (VpnProfiles.displayName(vpnKind) + " profile imported")
        return nodes to
            (nodes.size.toString() +
                " servers · " +
                data.optInt("Skipped") +
                " skipped · " +
                data.optInt("Repeated") +
                " duplicates")
    }

    /**
     * Remote subscriptions become their own source. Every local import
     * (text, file, QR, clipboard) goes into the local subscription the
     * user picked, or a new one they named.
     */
    fun add(
        name: String,
        raw: String,
        uri: Uri?,
        remote: Boolean,
        consentHttp: Boolean,
        targetId: String? = null,
        targetName: String = "",
    ) {
        change(
            "Import failed. Check the URL, server format and size (4 MiB per feed, 3,000 total servers).",
            { p ->
                val url =
                    if (remote)
                        Subscriptions.checked(raw)
                            .also { require(it.isHttps || consentHttp) }
                            .toString()
                    else ""
                val feed = if (remote && uri == null) fetch(url) else null
                val body =
                    when {
                        uri != null ->
                            checkNotNull(app.contentResolver.openInputStream(uri)).use(::limited)
                        else -> feed?.body ?: raw
                    }
                /**
                 * A picked file names the server after the file
                 * (wg0.conf -> wg0, home.ovpn -> home) unless the user
                 * typed a name. Detection itself is by content.
                 */
                val fileName =
                    uri?.let {
                        runCatching {
                            app.contentResolver
                                .query(
                                    it,
                                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                                    null,
                                    null,
                                    null,
                                )
                                ?.use { cursor ->
                                    if (cursor.moveToFirst()) cursor.getString(0) else null
                                }
                        }.getOrNull()
                    }.orEmpty()
                val confName =
                    listOf(
                            ".conf", ".ovpn", ".txt", ".json", ".yaml", ".yml",
                            ".sswan", ".mobileconfig", ".xml",
                        )
                        .firstOrNull { fileName.endsWith(it, true) }
                        ?.let { fileName.dropLast(it.length).trim() }
                        .orEmpty()
                val (nodes, info) = parse(body, name.trim().ifBlank { confName })
                if (!remote) {
                    p.withLocalNodes(nodes, targetId, targetName) to info
                } else {
                    val prev = p.sources.find { it.url == url }
                    val enteredName = name.trim().take(60)
                    val autoName = enteredName.isEmpty() && (prev?.autoName ?: true)
                    val title = enteredName.ifBlank {
                        feed?.title?.takeIf { autoName }
                            ?: prev?.name
                            ?: Subscriptions.checked(url).host
                    }
                    val src =
                        Source(
                            prev?.id ?: UUID.randomUUID().toString(),
                            title,
                            url,
                            System.currentTimeMillis(),
                            nodes,
                            autoName = autoName,
                        )
                    val selectFirst = p.nodes.isEmpty()
                    p.copy(
                        sources = listOf(src) + p.sources.filterNot { it.id == src.id },
                        selected = if (selectFirst) nodes.first().id else p.selected,
                        selectedSourceId = if (selectFirst) src.id else p.selectedSourceId,
                    ) to info
                }
            },
            { state.update { it.copy(imports = it.imports + 1) } },
            allowConnected = true,
        )
    }

    fun saveManual(
        title: String,
        raw: String,
        kind: String,
        previous: Source?,
        previousNode: Node? = null,
        targetId: String? = null,
        targetName: String = "",
        chain: ChainSettings = ChainSettings(),
    ) {
        val wasConnected = Tunnel.live.value.phase == Phase.ON
        change(
            "Invalid configuration. Check required fields, types and references. Local files, extra listeners and services are unavailable.",
            { p ->
                val parsed =
                    Node.read(JSONObject(Core.manualNode(app, raw, kind, title.trim().take(80))))
                /**
                 * Editing keeps the node id, so the selection and the
                 * rest of its local subscription stay exactly as they were.
                 */
                val identified =
                    if (previousNode != null) parsed.copy(id = previousNode.id) else parsed
                /*
                 * Universal chain (default alone): stored Android-side
                 * in _chain, never in the core outbound. A config that
                 * already carries its own detour is never silently
                 * re-detoured — the save is refused with the reason.
                 */
                if (chain.chained) {
                    check(
                        kind != "config" &&
                            !Aether.isAether(identified) &&
                            !Psiphon.isPsiphon(identified) &&
                            !Tor.isTor(identified)
                    ) { "This config cannot carry a chain here" }
                    check(!Chain.hasImportedDetour(identified)) {
                        "This config already has its own detour. Remove the chain or edit the detour in JSON first."
                    }
                    val partner = p.nodes.find { it.id == chain.partnerId }
                    val problem = Chain.error(chain, identified.id, partner)
                    check(problem.isEmpty()) { problem }
                }
                val saved = Chain.withChain(identified, chain)
                val next =
                    if (previous != null) p.replacingNode(previous, previousNode, saved)
                    else p.withLocalNodes(listOf(saved), targetId, targetName)
                next.copy(
                    selected =
                        when {
                            previous == null && p.nodes.isEmpty() -> saved.id
                            previous != null && p.selected == (previousNode?.id ?: previous.nodes.firstOrNull()?.id) ->
                                saved.id
                            else -> next.selected
                        }
                ) to "Profile saved"
            },
            {
                state.update { it.copy(imports = it.imports + 1) }
                if (wasConnected) Tunnel.reconnect(app, StopReason.RECONNECT_PROFILE_EDIT)
            },
            allowConnected = true,
        )
    }

    /**
     * Add or edit an Aether profile. Editing preserves the source, the
     * stable aether_id and the current selection; settings apply on
     * reconnect, so a live session is left alone. A new profile goes
     * into the chosen local subscription.
     */
    fun saveAether(
        name: String,
        settings: AetherSettings,
        previous: Source?,
        previousNode: Node?,
        targetId: String? = null,
        targetName: String = "",
    ) {
        val wasConnected = Tunnel.live.value.phase == Phase.ON
        val live = affectsLive(previousNode?.id)
        change(
            "Invalid Aether profile",
            { p ->
                val problem = Aether.error(settings)
                check(problem.isEmpty()) { problem }
                val chain =
                    ChainSettings(
                        settings.chainMode,
                        settings.chainPartnerId,
                        settings.chainPartnerName,
                    )
                if (chain.chained) {
                    val partner = p.nodes.find { it.id == chain.partnerId }
                    val chainProblem =
                        Chain.error(
                            chain,
                            previousNode?.id.orEmpty(),
                            partner,
                            selfIsAether = true,
                            selfAetherProtocol = settings.protocol,
                        )
                    check(chainProblem.isEmpty()) { chainProblem }
                }
                val id = previousNode?.id ?: UUID.randomUUID().toString()
                val saved = Aether.node(name, settings, id)
                val next =
                    if (previous != null) p.replacingNode(previous, previousNode, saved)
                    else p.withLocalNodes(listOf(saved), targetId, targetName)
                next to "Profile saved"
            },
            {
                state.update { it.copy(imports = it.imports + 1) }
                // Editing the selected Aether profile or the Aether
                // hop of the live chain reconnects with the new
                // settings; an unrelated profile leaves it alone.
                if (wasConnected && live) Tunnel.reconnect(app)
            },
            allowConnected = true,
        )
    }

    /**
     * Add or edit a VPN endpoint profile (WireGuard, OpenConnect,
     * OpenVPN, IKEv2, SSTP, MASQUE or Tailscale). The endpoint
     * JSON is validated by the Hiddify (x-ray, sing-box) core parser before
     * anything is stored; credentials stay in the encrypted vault.
     */
    fun saveVpn(
        name: String,
        settings: VpnSettings,
        previous: Source?,
        previousNode: Node?,
        targetId: String?,
        targetName: String,
        chain: ChainSettings = ChainSettings(),
    ) {
        val wasConnected = Tunnel.live.value.phase == Phase.ON
        change(
            "Invalid VPN profile. Check the server and credentials.",
            { p ->
                val problem = VpnProfiles.error(settings)
                check(problem.isEmpty()) { problem }
                val endpoint = VpnProfiles.endpoint(name, settings)
                val parsed =
                    Node.read(
                        JSONObject(
                            Core.manualNode(
                                app,
                                endpoint.toString(),
                                "endpoint",
                                name.trim().take(60),
                            )
                        )
                    )
                val saved =
                    if (previousNode != null) {
                        /**
                         * Keep dependencies (e.g. WireGuard .conf DNS
                         * servers) the simple form does not show, and
                         * point their detour at the renamed endpoint.
                         */
                        val oldWrapped = JSONObject(previousNode.outbound)
                        val deps = oldWrapped.optJSONObject("_deps")
                        if (deps == null) parsed.copy(id = previousNode.id)
                        else {
                            val oldTag =
                                oldWrapped.optJSONObject("_endpoint")
                                    ?.optString("tag").orEmpty()
                            val newTag =
                                JSONObject(parsed.outbound)
                                    .optJSONObject("_endpoint")
                                    ?.optString("tag").orEmpty()
                            for (key in listOf("outbounds", "endpoints", "dns")) {
                                val arr = deps.optJSONArray(key) ?: continue
                                for (i in 0 until arr.length()) {
                                    val dep = arr.optJSONObject(i) ?: continue
                                    if (oldTag.isNotBlank() &&
                                        dep.optString("detour") == oldTag
                                    )
                                        dep.put("detour", newTag)
                                }
                            }
                            parsed.copy(
                                id = previousNode.id,
                                outbound =
                                    JSONObject(parsed.outbound)
                                        .put("_deps", deps)
                                        .toString(),
                            )
                        }
                    } else parsed
                if (chain.chained) {
                    val partner = p.nodes.find { it.id == chain.partnerId }
                    val problem = Chain.error(chain, saved.id, partner)
                    check(problem.isEmpty()) { problem }
                }
                val chained = Chain.withChain(saved, chain)
                val next =
                    if (previous != null)
                        p.replacingNode(previous, previousNode, chained)
                    else p.withLocalNodes(listOf(chained), targetId, targetName)
                next to "Profile saved"
            },
            {
                state.update { it.copy(imports = it.imports + 1) }
                if (wasConnected && previous != null) Tunnel.reconnect(app, StopReason.RECONNECT_PROFILE_EDIT)
            },
            allowConnected = true,
        )
    }

    /**
     * Save the username/password asked at connect time for an
     * OpenVPN profile that had none (auth-user-pass .ovpn import).
     * The endpoint is validated by the core parser before storing,
     * and every other imported field is kept as-is.
     */
    fun saveOpenVpnCredentials(
        node: Node,
        username: String,
        password: String,
        after: () -> Unit,
    ) {
        change(
            "Invalid VPN profile. Check the server and credentials.",
            { p ->
                val source =
                    p.sources.firstOrNull { s -> s.nodes.any { it.id == node.id } }
                check(source != null)
                val saved = VpnProfiles.withCredentials(node, username, password)
                Core.manualNode(
                    app,
                    VpnProfiles.endpointJson(saved),
                    "endpoint",
                    saved.name,
                )
                p.replacingNode(source, node, saved) to null
            },
            after,
            allowConnected = true,
        )
    }

    /**
     * Add or edit a Psiphon profile/chain. Editing preserves the node
     * id, its source and the selection; a new profile goes into the
     * chosen local subscription.
     */
    fun savePsiphon(
        name: String,
        settings: PsiphonSettings,
        previous: Source?,
        previousNode: Node?,
        targetId: String?,
        targetName: String,
    ) {
        val wasConnected = Tunnel.live.value.phase == Phase.ON
        change(
            "Invalid Psiphon profile. Check the chain direction and partner.",
            { p ->
                val problem = Psiphon.error(settings)
                check(problem.isEmpty()) { problem }
                if (settings.needsPartner) {
                    val partner = p.nodes.find { it.id == settings.partnerId }
                    check(partner != null) {
                        "The other hop for this Psiphon chain was not found. Edit the profile and choose it again."
                    }
                    check(partner.id != previousNode?.id) {
                        "Choose the other hop for this Psiphon chain"
                    }
                    /*
                     * A partner with its own saved chain is allowed:
                     * in this chain it runs alone as one hop and its
                     * saved chain stays untouched.
                     */
                    check(
                        when {
                            settings.needsAether -> Aether.isAether(partner)
                            settings.needsTor -> Tor.isTor(partner)
                            // Server-after / Psiphon-after also accept
                            // a Tor profile as the other hop.
                            else ->
                                Psiphon.isServerPartner(partner) ||
                                    Tor.isTor(partner)
                        }
                    ) { "Choose the other hop for this Psiphon chain" }
                    if (settings.mode == "aether-after" &&
                        Aether.settingsOf(partner).protocol in
                            setOf("wg", "gool-classic")
                    )
                        error(
                            "Aether after another config needs a MASQUE-family protocol (MASQUE, Gool or MASQUE-in-MASQUE); WireGuard and classic Gool cannot dial through the first hop."
                        )
                    if (settings.mode in
                            setOf(
                                "server-after", "tor-after-psiphon",
                                "psiphon-after-tor", "aether-after-tor",
                            ) &&
                        Chain.hasImportedDetour(partner)
                    )
                        error(
                            "The other config already has its own detour, so it cannot be the exit hop. Choose another config or remove its detour in JSON first."
                        )
                }
                if (settings.exitsViaCoreOutbound)
                    Core.validatePsiphonOutbound(app, settings)
                val saved =
                    Psiphon.node(
                        name,
                        settings,
                        previousNode?.id ?: UUID.randomUUID().toString(),
                    )
                val next =
                    if (previous != null) p.replacingNode(previous, previousNode, saved)
                    else p.withLocalNodes(listOf(saved), targetId, targetName)
                next to "Profile saved"
            },
            {
                state.update { it.copy(imports = it.imports + 1) }
                if (wasConnected && previous != null) Tunnel.reconnect(app, StopReason.RECONNECT_PROFILE_EDIT)
            },
            allowConnected = true,
        )
    }

    /**
     * Add or edit a Tor profile/chain. The Tor outbound is
     * validated by the core parser before anything is stored.
     */
    fun saveTor(
        name: String,
        settings: TorSettings,
        previous: Source?,
        previousNode: Node?,
        targetId: String?,
        targetName: String,
    ) {
        val wasConnected = Tunnel.live.value.phase == Phase.ON
        change(
            "Invalid Tor profile. Check the chain direction and partner.",
            { p ->
                val problem = Tor.error(settings)
                check(problem.isEmpty()) { problem }
                if (settings.needsPartner) {
                    val partner = p.nodes.find { it.id == settings.partnerId }
                    check(partner != null) {
                        "The other hop for this Tor chain was not found. Edit the profile and choose it again."
                    }
                    check(partner.id != previousNode?.id) {
                        "Choose the other hop for this Tor chain"
                    }
                    /*
                     * A partner with its own saved chain is allowed:
                     * in this chain it runs alone as one hop and its
                     * saved chain stays untouched.
                     */
                    check(
                        when {
                            settings.needsAether -> Aether.isAether(partner)
                            settings.needsPsiphon -> Psiphon.isPsiphon(partner)
                            // Server-after also accepts Psiphon and
                            // Aether (exit, via --upstream); Tor-after
                            // also accepts Psiphon as the first hop.
                            settings.mode == "server-after" ->
                                Psiphon.isServerPartner(partner) ||
                                    Psiphon.isPsiphon(partner) ||
                                    Aether.isAether(partner)
                            else ->
                                Psiphon.isServerPartner(partner) ||
                                    Psiphon.isPsiphon(partner)
                        }
                    ) { "Choose the other hop for this Tor chain" }
                    if (settings.mode in
                            setOf("server-after", "aether-after-tor") &&
                        Aether.isAether(partner) &&
                        Aether.settingsOf(partner).protocol in
                            setOf("wg", "gool-classic")
                    )
                        error(
                            "Aether after another config needs a MASQUE-family protocol (MASQUE, Gool or MASQUE-in-MASQUE); WireGuard and classic Gool cannot dial through the first hop."
                        )
                    if (settings.mode in
                            setOf(
                                "server-after", "tor-after-psiphon",
                                "psiphon-after-tor", "aether-after-tor",
                            ) &&
                        Chain.hasImportedDetour(partner)
                    )
                        error(
                            "The other config already has its own detour, so it cannot be the exit hop. Choose another config or remove its detour in JSON first."
                        )
                }
                Core.validateTorOutbound(app, settings)
                val saved =
                    Tor.node(
                        name,
                        settings,
                        previousNode?.id ?: UUID.randomUUID().toString(),
                    )
                val next =
                    if (previous != null) p.replacingNode(previous, previousNode, saved)
                    else p.withLocalNodes(listOf(saved), targetId, targetName)
                next to "Profile saved"
            },
            {
                state.update { it.copy(imports = it.imports + 1) }
                if (wasConnected && previous != null) Tunnel.reconnect(app, StopReason.RECONNECT_PROFILE_EDIT)
            },
            allowConnected = true,
        )
    }

    fun refresh(sources: List<Source>, silent: Boolean = false) {
        val targets = sources.filter { it.url.isNotBlank() }
        if (targets.isEmpty()) return
        val old = state.value
        if (old.locked || old.loading || old.busy || old.launchSync.active) return
        if (mutating) {
            afterPendingWrite { refresh(sources, silent) }
            return
        }
        if (!silent && old.testing) stopTesting(summarize = false)
        if (!silent) {
            state.update {
                it.copy(
                    busy = true,
                    refreshModal =
                        RefreshModalState(
                            phase = RefreshPhase.RUNNING,
                            total = targets.size,
                            completed = 0,
                            currentName = targets.first().name,
                        ),
                )
            }
        }
        val launched =
            viewModelScope.launch {
                val startedAt = android.os.SystemClock.elapsedRealtime()
                try {
                    val outcomes = mutableListOf<SourceRefreshOutcome>()
                    val updatedById = linkedMapOf<String, Source>()
                    for ((index, s) in targets.withIndex()) {
                        ensureActive()
                        if (!silent) {
                            state.update { st ->
                                val modal = st.refreshModal
                                if (modal?.phase == RefreshPhase.RUNNING)
                                    st.copy(
                                        refreshModal =
                                            modal.copy(
                                                completed = index,
                                                currentName = s.name,
                                                outcomes = outcomes.toList(),
                                            )
                                    )
                                else st
                            }
                        }
                        try {
                            val (updated, count) =
                                withContext(Dispatchers.IO) {
                                    val feed = fetch(s.url) { activeRefreshCall = it }
                                    val nodes = parse(feed.body).first
                                    val next =
                                        s.copy(
                                            name = feed.title?.takeIf { s.autoName } ?: s.name,
                                            updated = System.currentTimeMillis(),
                                            nodes = nodes,
                                        )
                                    next to nodes.size
                                }
                            updatedById[s.id] = updated
                            outcomes +=
                                SourceRefreshOutcome(
                                    sourceId = s.id,
                                    name = updated.name,
                                    ok = true,
                                    serverCount = count,
                                    previousCount = s.nodes.size,
                                )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (!currentCoroutineContext().isActive) throw CancellationException()
                            outcomes +=
                                SourceRefreshOutcome(
                                    sourceId = s.id,
                                    name = s.name,
                                    ok = false,
                                    serverCount = s.nodes.size,
                                    previousCount = s.nodes.size,
                                    error = refreshErrorSummary(e),
                                )
                        }
                    }
                    ensureActive()
                    if (updatedById.isNotEmpty()) {
                        val (fixed, labels) =
                            withContext(Dispatchers.IO) {
                                val base = state.value.profile
                                val merged =
                                    base.copy(
                                        sources = base.sources.map { updatedById[it.id] ?: it }
                                    )
                                if (merged.sources.sumOf { it.nodes.size } > 3000)
                                    throw ImportError("Total server limit (3,000) exceeded.")
                                val normalized = merged.normalizedSelection()
                                val nextLabels = ServerListLabels.from(normalized)
                                Vault.write(app, normalized)
                                normalized to nextLabels
                            }
                        state.update { st ->
                            val nextPing = prunePingForProfile(st.ping, fixed)
                            Tunnel.pingSnapshot = nextPing
                            st.copy(
                                profile = fixed,
                                serverLabels = labels,
                                ping = nextPing,
                            )
                        }
                    }
                    if (!silent) {
                        val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                        if (elapsed < 420L) delay(420L - elapsed)
                        ensureActive()
                        state.update { st ->
                            st.copy(
                                busy = false,
                                refreshModal =
                                    RefreshModalState(
                                        phase = resolveRefreshPhase(outcomes),
                                        total = targets.size,
                                        completed = targets.size,
                                        currentName = "",
                                        outcomes = outcomes,
                                    ),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    if (!silent) {
                        state.update { st -> st.copy(busy = false, refreshModal = null) }
                    }
                    throw e
                } catch (e: Throwable) {
                    if (!silent) {
                        val summary = refreshErrorSummary(e)
                        state.update { st ->
                            st.copy(
                                busy = false,
                                refreshModal =
                                    RefreshModalState(
                                        phase = RefreshPhase.FAILED,
                                        total = targets.size,
                                        completed = targets.size,
                                        currentName = "",
                                        outcomes =
                                            targets.map {
                                                SourceRefreshOutcome(
                                                    sourceId = it.id,
                                                    name = it.name,
                                                    ok = false,
                                                    serverCount = it.nodes.size,
                                                    previousCount = it.nodes.size,
                                                    error = summary,
                                                )
                                            },
                                    ),
                            )
                        }
                    }
                } finally {
                    activeRefreshCall = null
                    if (refreshJob === coroutineContext[Job]) refreshJob = null
                    drainPendingMutations()
                }
            }
        refreshJob = launched
    }

    fun cancelRefresh() {
        activeRefreshCall?.cancel()
        refreshJob?.cancel()
        refreshJob = null
        state.update { it.copy(busy = false, refreshModal = null) }
        drainPendingMutations()
    }

    fun dismissRefreshModal() {
        state.update {
            if (it.refreshModal?.phase == RefreshPhase.RUNNING) it
            else it.copy(refreshModal = null)
        }
    }

    fun retryFailedRefresh() {
        val modal = state.value.refreshModal ?: return
        val failedIds = modal.outcomes.filter { !it.ok }.mapTo(HashSet()) { it.sourceId }
        val failedSources =
            state.value.profile.sources.filter { it.id in failedIds && it.url.isNotBlank() }
        if (failedSources.isNotEmpty()) {
            state.update { it.copy(busy = false, refreshModal = null) }
            refresh(failedSources, silent = false)
        } else {
            dismissRefreshModal()
        }
    }

    @Suppress("DEPRECATION")
    fun readApps() {
        viewModelScope.launch {
            val apps =
                withContext(Dispatchers.IO) {
                    val pm = app.packageManager
                    val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    pm.queryIntentActivities(q, 0)
                        .mapNotNull { item ->
                            val id = item.activityInfo.packageName
                            if (id == app.packageName) null
                            else
                                Installed(
                                    id,
                                    item.loadLabel(pm).toString(),
                                    runCatching {
                                            val d = item.loadIcon(pm)
                                            val b =
                                                android.graphics.Bitmap.createBitmap(
                                                    96,
                                                    96,
                                                    android.graphics.Bitmap.Config.ARGB_8888,
                                                )
                                            val canvas = android.graphics.Canvas(b)
                                            d.setBounds(0, 0, 96, 96)
                                            d.draw(canvas)
                                            b
                                        }
                                        .getOrNull(),
                                )
                        }
                        .distinctBy { it.id }
                        .sortedBy { it.label.lowercase() }
                }
            state.update { it.copy(apps = apps) }
        }
    }

    fun checkUpdates() {
        if (state.value.update.checking) return
        state.update { it.copy(update = UpdateState("Checking GitHub…", checking = true)) }
        viewModelScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    try {
                        val req =
                            Request.Builder()
                                .url(Releases.API)
                                .header("Accept", "application/vnd.github+json")
                                .header("User-Agent", "Veloce/" + BuildConfig.VERSION_NAME)
                                .build()
                        http.newCall(req).execute().use { r ->
                            when (r.code) {
                                200 ->
                                    Releases.result(
                                        checkNotNull(r.body).byteStream().use(::limited),
                                        BuildConfig.VERSION_NAME,
                                    )
                                404 ->
                                    UpdateState(
                                        "No public release found. The repository may be private."
                                    )
                                403,
                                429 ->
                                    UpdateState(
                                        "GitHub denied access or reached its request limit."
                                    )
                                else ->
                                    UpdateState(
                                        "GitHub returned HTTP " + r.code + ". Try again later."
                                    )
                            }
                        }
                    } catch (_: IllegalArgumentException) {
                        UpdateState("Unrecognized release tag. See GitHub for details.")
                    } catch (_: Exception) {
                        UpdateState("Could not reach GitHub or read its response.")
                    }
                }
            state.update { it.copy(update = result) }
        }
    }

    fun stopTesting(summarize: Boolean = true, force: Boolean = false) {
        if (!canManualStopTesting(state.value.launchSync.active, activeTests.any { it.locked }, force)) {
            return
        }
        // Invalidate callbacks before touching the native core: an old run
        // must never update a row belonging to a fresh tap.
        val wasAllRunning =
            if (summarize) state.value.allPingProgress?.takeIf { it.status == PingBatchStatus.RUNNING }
            else null
        val wasRunningSources =
            if (summarize) state.value.sourcePingProgress.filterValues { it.status == PingBatchStatus.RUNNING }
            else emptyMap()
        if (!summarize) {
            allPingSummaryJob?.cancel()
            allPingSummaryJob = null
            sourcePingSummaryJobs.values.forEach { it.cancel() }
            sourcePingSummaryJobs.clear()
        }
        testEpoch.incrementAndGet()
        testOwners.clear()
        val tests = activeTests.toList()
        activeTests.clear()
        tests.forEach { it.job.cancel() }
        state.update { s ->
            val nextAll =
                if (summarize) stopPingBatchProgress(s.allPingProgress)
                else if (s.allPingProgress?.status == PingBatchStatus.RUNNING) null
                else s.allPingProgress
            val nextSources =
                if (summarize)
                    s.sourcePingProgress.mapValues { (_, p) -> stopPingBatchProgress(p) ?: p }
                else
                    s.sourcePingProgress.filterValues { it.status != PingBatchStatus.RUNNING }
            s.copy(
                testing = false,
                testingAll = false,
                testingSources = emptySet(),
                allPingProgress = nextAll,
                sourcePingProgress = nextSources,
                ping = s.ping.mapValues { (_, delay) ->
                    if (delay.busy) Delay(problem = "Stopped") else delay
                },
            )
        }
        if (summarize) {
            wasAllRunning?.let { scheduleAllPingSummaryClear(it.serial) }
            wasRunningSources.forEach { (srcId, prog) ->
                scheduleSourcePingSummaryClear(srcId, prog.serial)
            }
        }
        Core.stopDelayTest()
    }

    private fun parseDelayJson(json: String?): Delay =
        try {
            val j = JSONObject(json ?: "{}")
            if (j.has("reason") || !j.has("median"))
                Delay(problem = j.optString("reason", "Failed"))
            else
                Delay(
                    j.getInt("median"),
                    j.getInt("success"),
                    false,
                    j.getInt("min").toString() + "\u2013" + j.getInt("max") + " ms",
                )
        } catch (_: Exception) {
            Delay(problem = "Failed")
        }

    fun measureSource(source: Source) {
        if (state.value.busy || state.value.launchSync.active || source.nodes.isEmpty()) return
        if (mutating) {
            afterPendingWrite { measureSource(source) }
            return
        }
        if (state.value.testing) stopTesting(summarize = false)
        measureTargets(source.nodes.map { source.id to it }, all = false, sourceId = source.id)
    }

    fun measureAll(sources: List<Source>) {
        if (state.value.busy || state.value.launchSync.active) return
        if (mutating) {
            afterPendingWrite { measureAll(sources) }
            return
        }
        val targets = sources.flatMap { s -> s.nodes.map { s.id to it } }
        if (targets.isEmpty()) return
        if (state.value.testing) stopTesting(summarize = false)
        measureTargets(targets, all = true, sourceId = null)
    }

    fun measureNode(sourceId: String, node: Node) {
        if (state.value.busy || state.value.launchSync.active) return
        if (mutating) {
            afterPendingWrite { measureNode(sourceId, node) }
            return
        }
        measureTargets(listOf(sourceId to node), all = false, sourceId = null)
    }

    private fun measureTargets(
        targets: List<Pair<String, Node>>,
        all: Boolean,
        sourceId: String?,
        locked: Boolean = false,
    ): Boolean {
        val phase = Tunnel.live.value.phase
        if (
            state.value.busy ||
                targets.isEmpty() ||
                (if (locked) phase != Phase.OFF else (phase == Phase.STARTING || phase == Phase.STOPPING))
        ) return false
        val plan = buildPingPlan(targets, state.value.ping)
        if (plan.todo.isEmpty()) return false
        val isBatch = all || sourceId != null
        val epoch = testEpoch.get()
        val serial = testSerial.incrementAndGet()
        val profile = state.value.profile
        val p = profile.policy
        val previous = state.value.ping
        val dropKeys =
            targets.filter { (_, node) -> VpnProfiles.hasNoDelayTest(node) }
                .mapTo(HashSet()) { (srcId, node) -> pingKey(srcId, node.id) }
        val settled =
            if (isBatch) java.util.concurrent.ConcurrentHashMap<String, Boolean>() else null
        var completedNormally = false
        if (all) {
            allPingSummaryJob?.cancel()
            allPingSummaryJob = null
        } else if (sourceId != null) {
            sourcePingSummaryJobs.remove(sourceId)?.cancel()
        }
        for (key in plan.targetKeys) testOwners[key] = serial
        lateinit var entry: ActiveTest
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    val results =
                        withContext(Dispatchers.IO) {
                            ensureActive()
                            runCatching {
                                    Core.delays(app, plan.todo, p, profile.selected, all = profile.nodes) { id, json ->
                                        /**
                                         * Show each result as it lands, like
                                         * hiddify-app's proxies page.
                                         */
                                        val delay = parseDelayJson(json)
                                        val unavail = delay.median == null || delay.median < 0
                                        val keys = plan.keysByNodeId[id].orEmpty()
                                        state.update { st ->
                                            if (testEpoch.get() != epoch) return@update st
                                            val owned = keys.filter { testOwners[it] == serial }
                                            if (owned.isEmpty()) return@update st
                                            if (settled != null) {
                                                for (k in owned) settled[k] = unavail
                                            }
                                            val updates = owned.associateWith { delay }
                                            val nextAll =
                                                if (all && settled != null && st.allPingProgress?.serial == serial)
                                                    computePingBatchProgress(
                                                        plan.targetKeys.size,
                                                        settled,
                                                        serial,
                                                        PingBatchStatus.RUNNING,
                                                    )
                                                else st.allPingProgress
                                            val nextSources =
                                                if (sourceId != null && settled != null &&
                                                    st.sourcePingProgress[sourceId]?.serial == serial
                                                )
                                                    st.sourcePingProgress + (
                                                        sourceId to computePingBatchProgress(
                                                            plan.targetKeys.size,
                                                            settled,
                                                            serial,
                                                            PingBatchStatus.RUNNING,
                                                        )
                                                    )
                                                else st.sourcePingProgress
                                            val nextPing = st.ping + updates
                                            Tunnel.pingSnapshot = nextPing
                                            if (st.profile.policy.testType == "url" &&
                                                delay.median != null && delay.median >= 0
                                            ) {
                                                val liveNow = Tunnel.live.value
                                                if (liveNow.phase == Phase.ON &&
                                                    pingKey(liveNow.sourceId, liveNow.id) in owned
                                                ) {
                                                    Tunnel.markSessionReachable(liveNow.started)
                                                }
                                            }
                                            st.copy(
                                                ping = nextPing,
                                                allPingProgress = nextAll,
                                                sourcePingProgress = nextSources,
                                            )
                                        }
                                    }
                                }
                                .getOrDefault(emptyMap())
                        }
                    ensureActive()
                    state.update { s ->
                        if (testEpoch.get() != epoch) return@update s
                        val updates = mutableMapOf<String, Delay>()
                        for (node in plan.todo) {
                            val allKeys = plan.keysByNodeId[node.id].orEmpty()
                            val ownedKeys = allKeys.filter { testOwners[it] == serial }
                            val delay = parseDelayJson(results[node.id])
                            val unavail = delay.median == null || delay.median < 0
                            for (key in ownedKeys) {
                                updates[key] = delay
                                if (settled != null) settled[key] = unavail
                            }
                            if (settled != null) {
                                for (key in allKeys) settled.putIfAbsent(key, unavail)
                            }
                        }
                        if (updates.isEmpty()) s
                        else {
                            val nextPing = s.ping + updates
                            Tunnel.pingSnapshot = nextPing
                            s.copy(ping = nextPing)
                        }
                    }
                    completedNormally = true
                } finally {
                    activeTests.remove(entry)
                    state.update { s ->
                        val nextLaunchSync =
                            if (locked) LaunchSyncState() else s.launchSync
                        if (testEpoch.get() != epoch) {
                            return@update if (locked && s.launchSync.active) s.copy(launchSync = nextLaunchSync) else s
                        }
                        val finalStatus =
                            if (completedNormally) PingBatchStatus.COMPLETED
                            else PingBatchStatus.STOPPED
                        val nextAll =
                            if (all && settled != null)
                                computePingBatchProgress(
                                    plan.targetKeys.size,
                                    settled,
                                    serial,
                                    finalStatus,
                                )
                            else s.allPingProgress
                        val nextSources =
                            if (sourceId != null && settled != null)
                                s.sourcePingProgress + (
                                    sourceId to computePingBatchProgress(
                                        plan.targetKeys.size,
                                        settled,
                                        serial,
                                        finalStatus,
                                    )
                                )
                            else s.sourcePingProgress
                        s.copy(
                            testing = activeTests.isNotEmpty(),
                            testingAll = activeTests.any { t -> t.all },
                            testingSources = activeTests.mapNotNullTo(HashSet()) { t -> t.sourceId },
                            allPingProgress = nextAll,
                            sourcePingProgress = nextSources,
                            launchSync = nextLaunchSync,
                            ping =
                                s.ping.mapValues { (key, v) ->
                                    if (v.busy && key in plan.targetKeys && testOwners[key] == serial)
                                        previous[key] ?: Delay(problem = "Stopped")
                                    else v
                                },
                        )
                    }
                    if (testEpoch.get() == epoch && isBatch) {
                        if (all) scheduleAllPingSummaryClear(serial)
                        else if (sourceId != null) scheduleSourcePingSummaryClear(sourceId, serial)
                    }
                    if (testEpoch.get() == epoch) {
                        val snapshotPing = state.value.ping
                        val snapshotProfile = state.value.profile
                        Tunnel.pingSnapshot = snapshotPing
                        viewModelScope.launch(Dispatchers.IO) {
                            PingCache.write(app, snapshotPing, snapshotProfile)
                        }
                    }
                    for (key in plan.targetKeys) testOwners.remove(key, serial)
                }
            }
        entry = ActiveTest(job, all = all, sourceId = sourceId, locked = locked)
        activeTests += entry
        state.update { st ->
            val nextAll =
                if (all)
                    PingBatchProgress(
                        status = PingBatchStatus.RUNNING,
                        completed = 0,
                        total = plan.targetKeys.size,
                        unavailable = 0,
                        serial = serial,
                    )
                else st.allPingProgress
            val nextSources =
                if (sourceId != null)
                    st.sourcePingProgress + (
                        sourceId to PingBatchProgress(
                            status = PingBatchStatus.RUNNING,
                            completed = 0,
                            total = plan.targetKeys.size,
                            unavailable = 0,
                            serial = serial,
                        )
                    )
                else st.sourcePingProgress
            st.copy(
                testing = activeTests.isNotEmpty(),
                testingAll = activeTests.any { t -> t.all },
                testingSources = activeTests.mapNotNullTo(HashSet()) { t -> t.sourceId },
                allPingProgress = nextAll,
                sourcePingProgress = nextSources,
                ping =
                    st.ping.filterKeys { it !in dropKeys } +
                        plan.targetKeys.associateWith { Delay(busy = true, batch = isBatch) },
            )
        }
        job.start()
        return true
    }

    override fun onCleared() {
        pendingPolicy = null
        pendingSelection = null
        pendingServerLock = null
        pendingAutoUpdateAndPing = null
        pendingSortByPing = null
        pendingAfterWrite.clear()
        failoverProbeJob?.cancel()
        launchSyncCall?.cancel()
        launchSyncJob?.cancel()
        activeRefreshCall?.cancel()
        refreshJob?.cancel()
        cancelSummaryJobs()
        if (state.value.testing || state.value.launchSync.active) {
            stopTesting(summarize = false, force = true)
        }
        super.onCleared()
    }
}
