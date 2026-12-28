/**
 * Android service that owns the connection lifecycle. In VPN mode
 * it is the VpnService TUN owner; in Proxy mode the same foreground
 * service runs the core with the TUN off and only the local
 * SOCKS/HTTP mixed inbound on the user's port — no VpnService
 * interface is established and no VPN permission is needed.
 */
package com.pira.veloce

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.content.pm.PackageManager
import android.net.IpPrefix
import android.system.Os
import android.system.StructPollfd
import com.hiddify.core.DNSModeDisabled
import com.hiddify.core.Notification as CoreNotification
import com.hiddify.core.TunOptions
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow

/** The device LAN IPv4 address, for LAN sharing; null if none. */
@Suppress("DEPRECATION")
fun lanAddress(c: Context): String? {
    val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
    return cm.allNetworks
        .asSequence()
        .mapNotNull { n ->
            val caps = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            if (
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                    !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            )
                return@mapNotNull null
            cm.getLinkProperties(n)
                ?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }
        .firstOrNull()
}

/** Connection lifecycle phase shown across the app. */
enum class Phase {
    OFF,
    STARTING,
    ON,
    STOPPING,
}

/** Live connection state: phase, counters, exit location. */
data class Session(
    val phase: Phase = Phase.OFF,
    val started: Long = 0,
    val rx: Long = 0,
    val tx: Long = 0,
    val id: String = "",
    val problem: String? = null,
    /**
     * Exit location of this connection, filled in once by the
     * service-level lookup (ExitLocations.startFor) and kept for
     * the whole session: Tunnel.live outlives every screen, so
     * the flag survives tab switches, the server list and
     * background/foreground without refetching. Every new Session
     * (STARTING/STOPPING/OFF, and each fresh ON) starts without
     * one, so disconnect and server/profile/chain/mode changes
     * (which reconnect) clear it automatically.
     */
    val exit: ExitLocation? = null,
    val disconnectNote: String? = null,
    val sourceId: String = "",
    val vpn: Boolean = true,
)

/** Starts/stops the tunnel service and publishes Session state. */
object Tunnel {
    val live = MutableStateFlow(Session())
    const val STOP = "com.pira.veloce.DISCONNECT"
    const val RECONNECT = "com.pira.veloce.RECONNECT"
    const val FAILOVER = "com.pira.veloce.FAILOVER"
    const val CANCEL_FAILOVER = "com.pira.veloce.CANCEL_FAILOVER"
    const val EXTRA_REASON = "com.pira.veloce.STOP_REASON"
    const val EXTRA_FAILED_SOURCE_ID = "com.pira.veloce.FAILED_SOURCE_ID"
    const val EXTRA_FAILED_NODE_ID = "com.pira.veloce.FAILED_NODE_ID"
    const val EXTRA_FAILED_NAME = "com.pira.veloce.FAILED_NAME"
    const val EXTRA_FAILURE_REASON = "com.pira.veloce.FAILURE_REASON"
    @Volatile var autoRecoverRevoke: Boolean = true
    @Volatile var wakeRecoveryRequested: Boolean = false
    @Volatile var pingSnapshot: Map<String, Delay> = emptyMap()
    @Volatile var reachableSessionStartedAt: Long = 0L
    val autoSwitchedRef = MutableStateFlow<ServerRef?>(null)
    internal val revokeGuard = RevokeRecoveryGuard()
    internal val autoSwitchGuard = AutoSwitchGuard()

    fun nudgeRecovery() {
        wakeRecoveryRequested = true
    }

    fun markSessionReachable(startedAt: Long) {
        if (startedAt > 0L) reachableSessionStartedAt = startedAt
    }

    @Synchronized
    fun launch(c: Context) {
        if (live.value.phase != Phase.OFF) return
        revokeGuard.reset()
        autoSwitchGuard.cancelAll()
        autoSwitchedRef.value = null
        reachableSessionStartedAt = 0L
        ExitLocations.clearLookup()
        live.value = Session(Phase.STARTING)
        val i = Intent(c, TunnelService::class.java).setAction("com.pira.veloce.CONNECT")
        runCatching {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            }
            .onFailure {
                ConnectionLog.recordLaunchFailure(c, it)
                live.value = Session(problem = StopReason.LAUNCH_FAILED.uiSummary())
            }
        QuickToggle.refresh(c)
    }

    fun requestFailover(c: Context, failedRef: ServerRef, failedName: String, reason: String) {
        if (autoSwitchGuard.isLocked() || live.value.phase != Phase.ON) return
        runCatching {
            c.startService(
                Intent(c, TunnelService::class.java)
                    .setAction(FAILOVER)
                    .putExtra(EXTRA_FAILED_SOURCE_ID, failedRef.sourceId)
                    .putExtra(EXTRA_FAILED_NODE_ID, failedRef.nodeId)
                    .putExtra(EXTRA_FAILED_NAME, failedName)
                    .putExtra(EXTRA_FAILURE_REASON, reason)
            )
        }
    }

    fun cancelPendingAutoSwitchAndLock(c: Context): Boolean {
        val wasPending = autoSwitchGuard.setServerLock(true)
        if (wasPending && live.value.phase == Phase.STARTING) {
            runCatching {
                c.startService(Intent(c, TunnelService::class.java).setAction(CANCEL_FAILOVER))
            }
        }
        return wasPending
    }

    @Synchronized
    fun stop(c: Context, reason: StopReason = StopReason.USER_HOME) {
        if (reason in setOf(
                StopReason.USER_HOME,
                StopReason.USER_HOME_CANCEL,
                StopReason.USER_NOTIFICATION,
                StopReason.USER_NOTIFICATION_CANCEL,
                StopReason.USER_QUICK_CONTROL,
                StopReason.USER_QUICK_CONTROL_CANCEL,
                StopReason.SERVER_DELETED,
            )
        ) {
            revokeGuard.reset()
            autoSwitchGuard.cancelAll()
        }
        val previous = live.value
        if (previous.phase == Phase.OFF) return
        // The service still needs STARTING to identify and cancel an in-flight connection.
        val stopping = previous.copy(phase = Phase.STOPPING, exit = null)
        val published = previous.phase == Phase.ON && live.compareAndSet(previous, stopping)
        runCatching {
            c.startService(
                Intent(c, TunnelService::class.java)
                    .setAction(STOP)
                    .putExtra(EXTRA_REASON, reason.code)
            )
        }.onSuccess {
            ExitLocations.clearLookup()
        }.onFailure {
            if (published) live.compareAndSet(stopping, previous)
            TunnelLogs.event("error", "Android rejected the disconnect request.")
        }
        QuickToggle.refresh(c)
    }

    fun reconnect(c: Context, reason: StopReason = StopReason.RECONNECT_SERVER_SWITCH) {
        if (live.value.phase == Phase.OFF) {
            launch(c)
            return
        }
        runCatching {
            c.startService(
                Intent(c, TunnelService::class.java)
                    .setAction(RECONNECT)
                    .putExtra(EXTRA_REASON, reason.code)
            )
        }.onFailure { ConnectionLog.recordLaunchFailure(c, it) }
    }
}

/** Foreground service owning the connection (file header). */
class TunnelService : VpnService(), CorePlatform {
    private class ConnectionAttempt {
        @Volatile var stopped: String? = null
        @Volatile var routing: VpnRouting? = null
        @Volatile var routingFailure: VpnRoutingFailure? = null
        val handoverGeneration = java.util.concurrent.atomic.AtomicLong()
        @Volatile var activeHandoverProbe: ParallelDelayRunner.Cancellation? = null
        @Volatile var proxyPort: Int = 12334
        @Volatile var canProbeNode: Boolean = false

        fun cancelHandoverProbe() {
            handoverGeneration.incrementAndGet()
            activeHandoverProbe?.cancel()
            activeHandoverProbe = null
        }
    }

    private class VpnRoutingFailure(message: String) : IllegalStateException(message)

    override val appContext: Context get() = this
    private val worker =
        ScheduledThreadPoolExecutor(1).apply {
            setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
            removeOnCancelPolicy = true
        }
    private val main = Handler(Looper.getMainLooper())
    private var startId = 0
    private var restartRequested = false
    private var pendingStartTrigger = "connect"
    private var destroyed = false
    @Volatile private var starting = false
    @Volatile private var foreground = false
    @Volatile private var descriptor: ParcelFileDescriptor? = null
    @Volatile private var connectionAttempt: ConnectionAttempt? = null
    @Volatile private var handoverTask: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile private var protectionWarning = false
    private var policy = Policy()
    private var activeSourceId = ""
    private var activeServerId = ""
    private var activeServerName = ""
    private var activeServerKind = ""
    private var connectStartedAt = 0L
    private var connectedAt = 0L
    @Volatile private var lastTrimLogAt = 0L
    @Volatile private var running = false
    @Volatile private var recovering = false
    @Volatile private var failingOver = false
    @Volatile private var ending = false
    @Volatile private var cancelled = false
    @Volatile private var coreStopRetried = false
    private var handoverRetried = false
    private var routingRetried = false

    override fun onCreate() {
        super.onCreate()
        ConnectionLog.installCrashHandler(this)
        GpsSpoofing.attachService(this)
    }

    private fun notifyState(message: String) {
        val mgr = getSystemService(NotificationManager::class.java)!!
        val id = "connection"
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, TunnelService::class.java)
                    .setAction(Tunnel.STOP)
                    .putExtra(Tunnel.EXTRA_REASON, StopReason.USER_NOTIFICATION.code),
                flags,
            )
        val builder =
            if (Build.VERSION.SDK_INT >= 26) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        id,
                        tr(policy.language, "VPN connection"),
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
                Notification.Builder(this, id)
            } else @Suppress("DEPRECATION") Notification.Builder(this)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        val notification = builder
                .setSmallIcon(R.drawable.status)
                .setContentTitle("Arq")
                .setContentText(trMessage(policy.language, message))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(
                    Notification.Action.Builder(
                            android.R.drawable.ic_menu_close_clear_cancel,
                            tr(policy.language, "Disconnect"),
                            stop,
                        )
                        .build()
                )
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build()
        if (!foreground) {
            startForeground(23, notification)
            foreground = true
        } else mgr.notify(23, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        this.startId = startId
        if (intent?.action == Tunnel.RECONNECT) {
            val wasEnding = synchronized(this) {
                if (ending) {
                    restartRequested = true
                    pendingStartTrigger = "connect"
                    true
                } else false
            }
            if (wasEnding) {
                if (!foreground) notifyState("Starting tunnel…")
                return START_STICKY
            }
            restartRequested = true
            pendingStartTrigger = "connect"
            val reason = StopReason.fromCode(intent.getStringExtra(Tunnel.EXTRA_REASON))
            cancelled = true
            Tunnel.autoSwitchGuard.cancelAll()
            AetherRuntime.cancelConnect()
            finishSession(reason = reason, keepDesiredConnected = true)
            return START_STICKY
        }
        if (intent?.action == Tunnel.CANCEL_FAILOVER) {
            if (failingOver && !running) {
                failingOver = false
                cancelled = true
                Tunnel.autoSwitchGuard.setServerLock(true)
                AetherRuntime.cancelConnect()
                ConnectionLog.recordEvent(
                    this,
                    "SERVER_LOCK_CANCELLED_FAILOVER",
                    "action=CANCEL_FAILOVER",
                )
                finishSession(
                    reason = StopReason.UNKNOWN,
                    detail = "Automatic switch cancelled (Server lock turned on).",
                )
            }
            return if (running) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == Tunnel.FAILOVER) {
            val failedSourceId = intent.getStringExtra(Tunnel.EXTRA_FAILED_SOURCE_ID).orEmpty()
            val failedNodeId = intent.getStringExtra(Tunnel.EXTRA_FAILED_NODE_ID).orEmpty()
            val failedName = intent.getStringExtra(Tunnel.EXTRA_FAILED_NAME).orEmpty()
            val failureReason = intent.getStringExtra(Tunnel.EXTRA_FAILURE_REASON).orEmpty()
            if (ending || !running || recovering || failingOver || Tunnel.autoSwitchGuard.isLocked()) {
                return if (running || recovering || failingOver) START_STICKY else START_NOT_STICKY
            }
            val matchesActive =
                failedNodeId == activeServerId &&
                    (failedSourceId.isBlank() || activeSourceId.isBlank() || failedSourceId == activeSourceId)
            if (!matchesActive) return START_STICKY
            val failedRef = ServerRef(activeSourceId.ifBlank { failedSourceId }, activeServerId)
            worker.execute {
                val profile = runCatching { Vault.read(this) }.getOrNull() ?: return@execute
                Tunnel.autoSwitchGuard.setServerLock(profile.policy.serverLock)
                if (profile.policy.serverLock || ending || cancelled || !running || recovering || failingOver) {
                    return@execute
                }
                policy = profile.policy
                tryFailoverOnWorker(
                    profile = profile,
                    failedRef = failedRef,
                    failedName = failedName.ifBlank { activeServerName },
                    failureKind = FailoverFailureKind.SERVER_FAILED,
                    trigger = RecoveryTrigger.CONNECT,
                    detail = failureReason.ifBlank { "Server probe failed" },
                )
            }
            return START_STICKY
        }
        if (intent?.action == Tunnel.STOP) {
            val rawReason = StopReason.fromCode(intent.getStringExtra(Tunnel.EXTRA_REASON))
            val cancelRestart = synchronized(this) {
                val prev = restartRequested
                restartRequested = false
                pendingStartTrigger = "connect"
                prev
            }
            if (ending && cancelRestart) {
                ConnectionLog.recordDisconnect(
                    this, rawReason, rawReason.uiSummary(), uptimeMs = 0L,
                    keepDesiredConnected = false,
                )
            }
            /*
             * Cancelling a connection still in flight (for example
             * Aether's gateway scan) is not an error: flag it and kill
             * the Aether child at once so the connect task unwinds
             * instead of waiting out the scan. The cleanup below is
             * queued behind that task on the single worker thread.
             */
            val isStarting = Tunnel.live.value.phase == Phase.STARTING || recovering || failingOver
            recovering = false
            failingOver = false
            Tunnel.autoSwitchGuard.cancelAll()
            val effectiveReason =
                if (isStarting) {
                    cancelled = true
                    AetherRuntime.cancelConnect()
                    when (rawReason) {
                        StopReason.USER_HOME -> StopReason.USER_HOME_CANCEL
                        StopReason.USER_NOTIFICATION -> StopReason.USER_NOTIFICATION_CANCEL
                        StopReason.USER_QUICK_CONTROL -> StopReason.USER_QUICK_CONTROL_CANCEL
                        else -> rawReason
                    }
                } else rawReason
            finishSession(
                reason = effectiveReason,
                keepDesiredConnected = effectiveReason.code.startsWith("reconnect_"),
            )
            return START_NOT_STICKY
        }
        if (intent?.action == VpnService.SERVICE_INTERFACE) {
            if (!foreground) notifyState("Starting Always-on VPN…")
            val shouldStart = synchronized(this) {
                when {
                    ending -> {
                        restartRequested = true
                        pendingStartTrigger = "always_on"
                        false
                    }
                    starting || running || recovering || failingOver -> false
                    else -> true
                }
            }
            if (shouldStart) beginConnection("always_on")
            return START_STICKY
        }
        if (intent == null) {
            if (ending) return START_NOT_STICKY
            if (starting || running || recovering || failingOver) return START_STICKY
            notifyState("Restoring VPN…")
            if (ConnectionLog.shouldAutoRestartAfterKill(this)) {
                beginConnection("sticky_restart")
                return START_STICKY
            }
            ConnectionLog.recordEvent(this, "SYSTEM_NULL_INTENT_IDLE", "intent=null while idle")
            @Suppress("DEPRECATION")
            stopForeground(true)
            foreground = false
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!foreground) notifyState("Starting tunnel…")
        val shouldStart = synchronized(this) {
            when {
                ending -> {
                    restartRequested = true
                    pendingStartTrigger = "connect"
                    Tunnel.live.value = Session(Phase.STARTING)
                    false
                }
                starting || running || recovering || failingOver -> false
                else -> true
            }
        }
        if (shouldStart) beginConnection("connect")
        return START_STICKY
    }

    private fun beginConnection(trigger: String) {
        starting = true
        cancelled = false
        connectStartedAt = SystemClock.elapsedRealtime()
        connectedAt = 0L
        coreStopRetried = false
        handoverRetried = false
        routingRetried = false
        Tunnel.reachableSessionStartedAt = 0L
        handoverTask?.cancel(false)
        handoverTask = null
        ExitLocations.clearLookup()
        AetherRuntime.resetConnectCancel()
        Tunnel.live.value = Session(Phase.STARTING)
        QuickToggle.refresh(this)
        worker.execute {
            try {
                when (trigger) {
                    "always_on" -> ConnectionLog.recordEvent(
                        this, "ALWAYS_ON_START", "action=SERVICE_INTERFACE", includeSnapshot = true,
                    )
                    "sticky_restart" -> ConnectionLog.recordEvent(
                        this, "STICKY_RESTART_RECOVER", "desiredConnected=true", includeSnapshot = true,
                    )
                }
                startTunnelOnWorker(trigger)
            } finally {
                starting = false
            }
        }
    }

    private fun recoveryTriggerOf(trigger: String): RecoveryTrigger =
        when (trigger) {
            "phantom_revoke_recovery" -> RecoveryTrigger.PHANTOM_REVOKE
            "sticky_restart" -> RecoveryTrigger.STICKY_RESTART
            "always_on" -> RecoveryTrigger.ALWAYS_ON
            "core_stop_retry", "vpn_routing_retry", "handover_stall_retry" -> RecoveryTrigger.CORE_STOPPED
            else -> RecoveryTrigger.CONNECT
        }

    private fun connectNodeOnWorker(
        profile: Profile,
        source: Source,
        selected: Node,
        trigger: String,
        isRecovery: Boolean,
        overrideNote: String? = null,
    ): Boolean {
        val attempt = synchronized(this) {
            if (ending || cancelled) return false
            policy = profile.policy
            activeSourceId = source.id
            activeServerId = selected.id
            activeServerName = selected.name
            activeServerKind = selected.kind
            if (!isRecovery) {
                ConnectionLog.recordConnectStart(
                    this,
                    activeServerName,
                    activeServerKind,
                    policy.serviceMode,
                    serverId = activeServerId,
                    serverSourceId = activeSourceId,
                )
            }
            ConnectionAttempt().also { connectionAttempt = it }
        }
        return try {
            startNodeOnWorker(profile, selected, attempt, trigger, isRecovery, overrideNote)
        } catch (e: Throwable) {
            if (!isCurrentAttempt(attempt)) return false
            val routingFailure = e as? VpnRoutingFailure ?: attempt.routingFailure ?: throw e
            handleVpnRoutingFailure(attempt, routingFailure.message.orEmpty(), trigger)
            false
        }
    }

    private fun isCurrentAttempt(attempt: ConnectionAttempt): Boolean =
        connectionAttempt === attempt && !ending && !cancelled

    private fun startNodeOnWorker(
        profile: Profile,
        selected: Node,
        attempt: ConnectionAttempt,
        trigger: String,
        isRecovery: Boolean,
        overrideNote: String?,
    ): Boolean {
        Tunnel.autoRecoverRevoke = policy.autoRecoverRevoke
        Tunnel.autoSwitchGuard.setServerLock(policy.serverLock)
        val proxyMode = policy.serviceMode == "proxy"
        protectionWarning = false
        TunnelLogs.begin(policy.logLevel)
        TunnelLogs.event("info", "Starting connection")
        synchronized(this) {
            if (!isCurrentAttempt(attempt)) return false
            notifyState(if (proxyMode) "Starting local proxy…" else "Starting tunnel…")
            if (!proxyMode) check(prepare(this) == null) { "android: missing vpn permission" }
        }
        if (proxyMode) checkProxyPortFree(policy.proxyPort)
        NetMonitor.start(this)
        Core.onCoreStopped = { message -> handleCoreStopped(attempt, message) }
        val effective = selected
        val partner =
            profile.nodes.find { it.id == Chain.partnerIdOf(effective) }
        val plan = Chain.plan(effective, partner)
        /**
         * Aether (and Psiphon, through the same child process)
         * normally runs before sing-box starts: it scans for
         * a gateway (status shows scanning, power button
         * cancels), then sing-box dials its loopback SOCKS5.
         * Our own UID is excluded from the VPN in openTun, so
         * its traffic goes direct and cannot loop into its
         * own tunnel.
         *
         * The one reversed order is an Aether exit after
         * another hop: sing-box starts first and opens the
         * loopback chain inbound, then the Aether child
         * dials its gateway through that first hop with
         * --upstream. The selector exit port is reserved
         * before the core starts, so the config already
         * points at the child that is about to listen.
         */
        var aetherPort: Int? = null
        var upstreamPort: Int? = null
        fun startChild(bindPort: Int? = null): Int {
            synchronized(this) {
                check(isCurrentAttempt(attempt)) { "Connection cancelled" }
                Tunnel.live.value = Session(Phase.STARTING, id = selected.id, sourceId = activeSourceId)
                QuickToggle.refresh(this)
                notifyState(
                    if (plan.child == ChainChild.PSIPHON ||
                        plan.child == ChainChild.PSIPHON_AETHER
                    )
                        "Psiphon is connecting…"
                    else "Aether is scanning for a gateway…"
                )
            }
            AetherRuntime.onTunnelStopped = { log ->
                handleChildStopped(attempt, log)
            }
            return when (plan.child) {
                ChainChild.AETHER -> {
                    val aetherNode =
                        when {
                            Aether.isAether(effective) -> effective
                            partner != null && Aether.isAether(partner) ->
                                partner
                            else ->
                                error(
                                    "The other config for this chain was not found. Edit the profile and choose it again."
                                )
                        }
                    AetherRuntime.startTunnel(
                        this, aetherNode, null,
                        upstreamPort = upstreamPort,
                        bindPort = bindPort,
                    )
                }
                ChainChild.PSIPHON -> {
                    val psiphonNode =
                        when {
                            Psiphon.isPsiphon(effective) -> effective
                            partner != null &&
                                Psiphon.isPsiphon(partner) -> partner
                            else ->
                                error(
                                    "The other config for this chain was not found. Edit the profile and choose it again."
                                )
                        }
                    AetherRuntime.startTunnel(
                        this, psiphonNode, null, bindPort = bindPort,
                        /*
                         * A Psiphon partner hop runs Psiphon
                         * alone for this chain, whatever chain
                         * its own profile carries; the selected
                         * Psiphon profile keeps its saved mode.
                         */
                        psiphonSettings =
                            if (psiphonNode.id == effective.id) null
                            else Chain.psiphonPartnerSettings(psiphonNode),
                    )
                }
                ChainChild.PSIPHON_AETHER -> {
                    if (Psiphon.isPsiphon(effective))
                        AetherRuntime.startTunnel(
                            this, effective, partner,
                            bindPort = bindPort,
                        )
                    else {
                        // Aether chained with a Psiphon
                        // profile: synthesise the Psiphon
                        // direction; the saved Psiphon
                        // profile itself stays alone.
                        val psiphonNode =
                            checkNotNull(partner) {
                                "The other config for this chain was not found. Edit the profile and choose it again."
                            }
                        val settings =
                            Psiphon.settingsOf(psiphonNode).copy(
                                mode =
                                    if (Chain.of(effective).mode ==
                                        "after"
                                    )
                                        "aether-after"
                                    else "psiphon-aether",
                                partnerId = effective.id,
                                partnerName = effective.name,
                            )
                        AetherRuntime.startTunnel(
                            this, psiphonNode, effective,
                            bindPort = bindPort,
                            psiphonSettings = settings,
                        )
                    }
                }
                ChainChild.NONE ->
                    error("No chain child to start")
            }
        }
        if (plan.child != ChainChild.NONE && !plan.upstream) {
            aetherPort = startChild()
            if (!isCurrentAttempt(attempt)) return false
            attempt.stopped?.let { error(it) }
        }
        if (plan.upstream) {
            upstreamPort = AetherRuntime.freePort()
            aetherPort = AetherRuntime.freePort()
        }
        Core.startTunnel(
            this, this, policy, effective, profile.nodes,
            aetherPort, upstreamPort,
        ) {
            isCurrentAttempt(attempt) && attempt.stopped == null
        }
        if (!isCurrentAttempt(attempt)) return false
        attempt.stopped?.let { error(it) }
        if (plan.upstream) {
            // Core first (chain inbound open), child second;
            // ON is only published after both are ready.
            startChild(bindPort = aetherPort)
            if (!isCurrentAttempt(attempt)) return false
        }
        // The mixed port can listen before Android has registered any device routes.
        var deadline = SystemClock.elapsedRealtime() + 30_000L
        val port = if (proxyMode) policy.proxyPort else 12334
        var proxyReady = false
        while (isCurrentAttempt(attempt) && SystemClock.elapsedRealtime() < deadline) {
            attempt.stopped?.let { error(it) }
            if (!proxyReady && isProxyListening(port)) {
                proxyReady = true
                deadline = SystemClock.elapsedRealtime() + VPN_ROUTING_TIMEOUT_MS
            }
            if (proxyReady && (proxyMode || activeVpnNetwork(attempt) != null)) break
            Thread.sleep(100)
        }
        if (!isCurrentAttempt(attempt)) return false
        attempt.stopped?.let { error(it) }
        check(proxyReady) { "Core did not establish its local tunnel in time" }
        if (!proxyMode && activeVpnNetwork(attempt) == null) {
            throw VpnRoutingFailure("Android did not install the VPN routes.")
        }
        Core.selectConnected(effective, Tunnel.autoSwitchGuard.isLocked()) {
            isCurrentAttempt(attempt) && attempt.stopped == null
        }
        if (!isCurrentAttempt(attempt)) return false
        attempt.stopped?.let { error(it) }
        Core.inspectDns(this, policy)
        val lanIp = if (policy.shareLan) lanAddress(this) else null
        if (shouldStartLanShare(policy.shareLan, policy.lanBind, lanIp)) {
            try {
                LanShare.start(
                    policy,
                    if (proxyMode) policy.proxyPort else 12334,
                    lanIp,
                )
            } catch (_: Exception) {
                throw IllegalStateException(
                    "LAN sharing port " + policy.lanPort +
                        " could not be opened. Choose another port in Routing."
                )
            }
        } else if (policy.shareLan) {
            TunnelLogs.event("info", "LAN sharing skipped: no Wi-Fi or Ethernet network.")
            ConnectionLog.recordEvent(this, "LAN_SHARE_SKIPPED", "bind=${policy.lanBind}")
        }
        return publishConnected(attempt, selected, trigger, isRecovery, overrideNote, proxyMode, port)
    }

    private fun isProxyListening(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 150) }
        true
    }.getOrDefault(false)

    private fun activeVpnNetwork(attempt: ConnectionAttempt, established: Network? = null): Network? {
        val fd = descriptor?.fileDescriptor ?: return null
        val routing = attempt.routing ?: return null
        val manager = getSystemService(ConnectivityManager::class.java) ?: return null
        return runCatching {
            // With no requested events, poll reports descriptor errors without reading packets.
            val poll = StructPollfd().apply { this.fd = fd }
            if (!fd.valid() || Os.poll(arrayOf(poll), 0) != 0) return null
            routing.findNetwork(manager, established)
        }.getOrNull()
    }

    @Synchronized
    private fun publishConnected(
        attempt: ConnectionAttempt,
        selected: Node,
        trigger: String,
        isRecovery: Boolean,
        overrideNote: String?,
        proxyMode: Boolean,
        port: Int,
    ): Boolean {
        if (!isCurrentAttempt(attempt)) return false
        attempt.stopped?.let { error(it) }
        val vpnNetwork = if (proxyMode) null else {
            activeVpnNetwork(attempt) ?: throw VpnRoutingFailure("Android removed the VPN routes during startup.")
        }
        if (vpnNetwork != null) {
            ConnectionLog.recordEvent(this, "VPN_ROUTES_READY", "androidNetwork=$vpnNetwork")
        }
        recovering = false
        running = true
        attempt.proxyPort = port
        attempt.canProbeNode = !VpnProfiles.hasNoDelayTest(selected) && !selected.plain
        val uid = Process.myUid()
        val connected =
            Session(
                Phase.ON,
                SystemClock.elapsedRealtime(),
                TrafficStats.getUidRxBytes(uid),
                TrafficStats.getUidTxBytes(uid),
                selected.id,
                disconnectNote =
                    overrideNote
                        ?: if (isRecovery) "Connection stabilized (auto-recovered)." else null,
                sourceId = activeSourceId,
                vpn = !proxyMode,
            )
        connectedAt = connected.started
        val connectMs = (connectedAt - connectStartedAt).coerceAtLeast(0L)
        ConnectionLog.recordConnected(
            this,
            activeServerName,
            activeServerKind,
            policy.serviceMode,
            connectMs,
            policy.mtu,
            policy.stack,
            serverId = activeServerId,
            serverSourceId = activeSourceId,
        )
        val recoveryEvent = when (trigger) {
            "phantom_revoke_recovery" -> "PHANTOM_REVOKE_RECOVERED"
            "vpn_routing_retry" -> "VPN_ROUTES_RESTORED"
            "core_stop_retry" -> "CORE_RETRY_CONNECTED"
            "handover_stall_retry" -> "HANDOVER_RECOVERED"
            else -> null
        }
        if (recoveryEvent != null) {
            ConnectionLog.recordEvent(
                this,
                recoveryEvent,
                "server=\"$activeServerName\" connectMs=$connectMs",
                includeSnapshot = true,
            )
        }
        Tunnel.live.value = connected
        QuickToggle.refresh(this)
        GpsSpoofing.requestRefresh()
        TunnelLogs.event("info", "Tunnel ready")
        ExitLocations.startFor(connected, port)
        notifyState(
            when {
                overrideNote != null && !proxyMode -> "VPN tunnel active · ${selected.name}"
                overrideNote != null && proxyMode -> "Local proxy active · ${selected.name}"
                proxyMode -> "Local proxy active"
                else -> "VPN tunnel active"
            }
        )
        NetMonitor.onInterfaceChanged = { prevIface, nextIface ->
            onPhysicalInterfaceChanged(attempt, connected.started, prevIface, nextIface)
        }
        if (vpnNetwork != null) watchVpnRouting(attempt, vpnNetwork)
        return true
    }

    @Synchronized
    private fun onPhysicalInterfaceChanged(
        attempt: ConnectionAttempt,
        sessionStartedAt: Long,
        prevIface: String?,
        nextIface: String?,
    ) {
        if (!isCurrentAttempt(attempt) || !running) return
        val uptimeMs = (SystemClock.elapsedRealtime() - connectedAt).coerceAtLeast(0L)
        if (uptimeMs >= STABLE_UPTIME_RESET_MS) handoverRetried = false
        if (!shouldTriggerHandoverProbe(
                running = running,
                sessionReachable = Tunnel.reachableSessionStartedAt == sessionStartedAt,
                canProbeNode = attempt.canProbeNode,
                handoverRetried = handoverRetried,
                prevIface = prevIface,
                nextIface = nextIface,
            )
        ) return
        handoverTask?.cancel(false)
        val gen = attempt.handoverGeneration.incrementAndGet()
        attempt.activeHandoverProbe?.cancel()
        attempt.activeHandoverProbe = null
        val iface = nextIface!!
        handoverTask =
            worker.schedule(
                { launchHandoverProbe(attempt, iface, gen) },
                HANDOVER_SETTLE_MS,
                TimeUnit.MILLISECONDS,
            )
    }

    private fun launchHandoverProbe(attempt: ConnectionAttempt, iface: String, gen: Long) {
        if (attempt.handoverGeneration.get() != gen ||
            !isCurrentAttempt(attempt) || !running || NetMonitor.currentNetwork() == null
        ) return
        val probeUrl = policy.probeUrl
        Thread(
            {
                val probeCancel = ParallelDelayRunner.Cancellation()
                attempt.activeHandoverProbe = probeCancel
                try {
                    if (attempt.handoverGeneration.get() != gen || !isCurrentAttempt(attempt)) {
                        probeCancel.cancel()
                        return@Thread
                    }
                    val firstOk =
                        runCatching {
                            DelayProbe.measure(
                                url = probeUrl,
                                socks = false,
                                proxyPort = attempt.proxyPort,
                                timeoutMs = HANDOVER_PROBE_TIMEOUT_MS,
                                warm = false,
                                cancellation = probeCancel,
                            )
                        }.isSuccess
                    if (firstOk || attempt.handoverGeneration.get() != gen ||
                        !isCurrentAttempt(attempt) || probeCancel.isCancelled()
                    ) return@Thread
                    var waited = 0L
                    while (waited < HANDOVER_CONFIRM_DELAY_MS) {
                        if (attempt.handoverGeneration.get() != gen ||
                            !isCurrentAttempt(attempt) || probeCancel.isCancelled()
                        ) return@Thread
                        runCatching { Thread.sleep(100L) }
                        waited += 100L
                    }
                    if (attempt.handoverGeneration.get() != gen ||
                        !isCurrentAttempt(attempt) || probeCancel.isCancelled() ||
                        NetMonitor.currentNetwork() == null
                    ) return@Thread
                    val secondOk =
                        runCatching {
                            DelayProbe.measure(
                                url = probeUrl,
                                socks = false,
                                proxyPort = attempt.proxyPort,
                                timeoutMs = HANDOVER_PROBE_TIMEOUT_MS,
                                warm = false,
                                cancellation = probeCancel,
                            )
                        }.isSuccess
                    if (secondOk || attempt.handoverGeneration.get() != gen ||
                        !isCurrentAttempt(attempt) || probeCancel.isCancelled() ||
                        NetMonitor.currentNetwork() == null
                    ) return@Thread
                    handleHandoverStall(attempt, iface, gen)
                } finally {
                    probeCancel.cancel()
                    if (attempt.activeHandoverProbe === probeCancel) {
                        attempt.activeHandoverProbe = null
                    }
                }
            },
            "veloce-handover-probe",
        ).apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun handleHandoverStall(attempt: ConnectionAttempt, iface: String, gen: Long) {
        if (attempt.handoverGeneration.get() != gen ||
            !isCurrentAttempt(attempt) || !running || handoverRetried || failingOver
        ) return
        handoverRetried = true
        ConnectionLog.recordEvent(
            this,
            "HANDOVER_STALL_DETECTED",
            "iface=$iface server=\"$activeServerName\"",
            includeSnapshot = true,
        )
        retrySameServer("handover_stall_retry")
    }

    private fun watchVpnRouting(attempt: ConnectionAttempt, network: Network, confirmLoss: Boolean = false) {
        val delay = if (confirmLoss) VPN_ROUTING_RECHECK_MS else VPN_ROUTING_CHECK_MS
        worker.schedule({
            if (!isCurrentAttempt(attempt) || !running) return@schedule
            if (activeVpnNetwork(attempt, network) != null) {
                watchVpnRouting(attempt, network)
            } else if (confirmLoss) {
                handleVpnRoutingFailure(attempt, "Android removed the VPN routes.", "connected")
            } else {
                watchVpnRouting(attempt, network, confirmLoss = true)
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    private fun startTunnelOnWorker(
        trigger: String,
        isRecovery: Boolean = false,
        explicitRef: ServerRef? = null,
        explicitName: String = "",
    ) {
        if (running || ending) return
        val recoveryTrigger = recoveryTriggerOf(trigger)
        var profile: Profile? = null
        var targetRef: ServerRef? = explicitRef
        var targetName = explicitName
        try {
            val loaded = Vault.read(this)
            profile = loaded
            policy = loaded.policy
            Tunnel.autoRecoverRevoke = policy.autoRecoverRevoke
            Tunnel.autoSwitchGuard.setServerLock(policy.serverLock)
            val persisted = ConnectionLog.readPersistedState(this)
            val effectiveExplicitRef =
                explicitRef
                    ?: if (isRecovery && activeServerId.isNotBlank()) ServerRef(activeSourceId, activeServerId)
                    else null
            val resolution =
                resolveRecoveryTarget(
                    profile = loaded,
                    persisted = persisted,
                    trigger = recoveryTrigger,
                    explicitRef = effectiveExplicitRef,
                    explicitName = explicitName.ifBlank { if (isRecovery) activeServerName else "" },
                )
            targetRef = resolution.targetRef
            targetName = resolution.targetName
            val entry = resolution.targetEntry
            if (entry == null) {
                recovering = false
                if (!policy.serverLock && !cancelled && !ending) {
                    tryFailoverOnWorker(
                        profile = loaded,
                        failedRef = targetRef,
                        failedName = targetName,
                        failureKind = FailoverFailureKind.PROFILE_DELETED_OR_MISSING,
                        trigger = recoveryTrigger,
                        detail = "missing_profile",
                    )
                    return
                }
                ConnectionLog.recordEvent(
                    this,
                    "LOCKED_SERVER_UNAVAILABLE",
                    "trigger=$trigger server=\"$targetName\" locked=${policy.serverLock}",
                    includeSnapshot = true,
                )
                finishSession(
                    problem = resolution.missingExplanation ?: "Choose a server before connecting.",
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger missing server",
                    keepDesiredConnected = false,
                )
                return
            }
            val (source, selected) = entry
            val proxyMode = policy.serviceMode == "proxy"
            if (trigger == "always_on" && proxyMode) {
                recovering = false
                finishSession(
                    problem = "Always-on VPN requires VPN service mode.",
                    reason = StopReason.START_FAILED,
                    detail = "trigger=always_on proxy mode",
                )
                return
            }
            if ((trigger == "always_on" || trigger == "sticky_restart") &&
                VpnProfiles.needsCredentials(selected)
            ) {
                recovering = false
                finishSession(
                    problem = "Open Arq to enter credentials for this VPN profile.",
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger missing credentials",
                )
                return
            }
            activeSourceId = source.id
            activeServerId = selected.id
            activeServerName = selected.name
            activeServerKind = selected.kind
            if ((isRecovery || trigger == "sticky_restart" || trigger == "always_on") && !proxyMode) {
                NetMonitor.start(this)
                if (NetMonitor.currentNetwork() == null) {
                    var waited = 0L
                    while (waited < RECOVERY_NETWORK_WAIT_MS && !ending && !cancelled &&
                        NetMonitor.currentNetwork() == null
                    ) {
                        runCatching { Thread.sleep(200L) }
                        waited += 200L
                    }
                    if (waited > 0L) {
                        ConnectionLog.recordEvent(
                            this,
                            "RECOVERY_WAITED_FOR_NETWORK",
                            "trigger=$trigger waitedMs=$waited hasNet=${NetMonitor.currentNetwork() != null}",
                        )
                    }
                    if (ending || cancelled) return
                }
            }
            connectNodeOnWorker(loaded, source, selected, trigger, isRecovery)
        } catch (_: AetherCancelled) {
            recovering = false
            if (!ending) finishSession(reason = StopReason.USER_HOME_CANCEL)
        } catch (e: Throwable) {
            recovering = false
            if (cancelled) {
                if (!ending) finishSession(reason = StopReason.USER_HOME_CANCEL)
            } else {
                val loadedProfile = profile
                val proxyMode = policy.serviceMode == "proxy"
                val otherVpn = !proxyMode && ConnectionLog.hasActiveVpnTransport(this)
                val consentMissing = !proxyMode && !otherVpn &&
                    runCatching { prepare(this) != null }.getOrDefault(false)
                val hasPhysicalNet = NetMonitor.hasPhysicalNetwork(this)
                val userProblem =
                    classifyConnectFailure(
                        rawMessage = e.message,
                        otherVpnActive = otherVpn,
                        consentMissing = consentMissing,
                        hasPhysicalNetwork = hasPhysicalNet,
                        proxyMode = proxyMode,
                    )
                val confirmed =
                    isConfirmedServerFailure(
                        reason = StopReason.START_FAILED,
                        errorMessage = if (!hasPhysicalNet && !proxyMode) userProblem else (e.message ?: userProblem),
                        trigger = recoveryTrigger,
                        otherVpnActive = otherVpn,
                        consentMissing = consentMissing,
                        proxyModeAlwaysOn = trigger == "always_on" && proxyMode,
                        cancelled = cancelled,
                    )
                if (loadedProfile != null && !loadedProfile.policy.serverLock && confirmed && !ending) {
                    tryFailoverOnWorker(
                        profile = loadedProfile,
                        failedRef = targetRef ?: ServerRef(activeSourceId, activeServerId),
                        failedName = targetName.ifBlank { activeServerName },
                        failureKind = FailoverFailureKind.SERVER_FAILED,
                        trigger = recoveryTrigger,
                        detail = e.message ?: userProblem,
                    )
                    return
                }
                val finalProblem =
                    if (loadedProfile?.policy?.serverLock == true &&
                        (isRecovery || trigger == "sticky_restart" || trigger == "always_on" ||
                            trigger == "core_stop_retry" || trigger == "handover_stall_retry")
                    ) {
                        lockedFailureMessage(
                            targetName.ifBlank { activeServerName },
                            FailoverFailureKind.SERVER_FAILED,
                            userProblem,
                        )
                    } else userProblem
                finishSession(
                    problem = finalProblem,
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                )
            }
        }
    }

    @Synchronized
    private fun handleCoreStopped(attempt: ConnectionAttempt, message: String) {
        if (!isCurrentAttempt(attempt)) return
        attempt.stopped = "Core stopped: $message"
        if (!running) return
        val uptimeMs =
            if (connectedAt > 0L) (SystemClock.elapsedRealtime() - connectedAt).coerceAtLeast(0L)
            else 0L
        if (uptimeMs >= STABLE_UPTIME_RESET_MS) coreStopRetried = false
        if (shouldRetryCoreStop(
                running = running,
                coreStopRetried = coreStopRetried,
                failingOver = failingOver,
                uptimeMs = uptimeMs,
                stableUptimeResetMs = STABLE_UPTIME_RESET_MS,
            )
        ) {
            coreStopRetried = true
            retrySameServer("core_stop_retry")
        } else {
            finishSession(problem = attempt.stopped, reason = StopReason.CORE_STOPPED, detail = message)
        }
    }

    @Synchronized
    private fun handleChildStopped(attempt: ConnectionAttempt, log: String) {
        if (!isCurrentAttempt(attempt)) return
        attempt.stopped =
            if (log.isEmpty()) "Aether stopped. Check the network and profile settings."
            else "Aether stopped: $log"
        if (running) finishSession(problem = attempt.stopped, reason = StopReason.START_FAILED)
    }

    @Synchronized
    private fun handleVpnRoutingFailure(attempt: ConnectionAttempt, message: String, trigger: String) {
        if (!isCurrentAttempt(attempt)) return
        val uptimeMs = if (running) SystemClock.elapsedRealtime() - connectedAt else 0L
        if (uptimeMs >= STABLE_UPTIME_RESET_MS) routingRetried = false
        val retry = !routingRetried && !failingOver
        ConnectionLog.recordEvent(
            this, "VPN_ROUTING_FAILED", "trigger=$trigger retry=$retry detail=$message",
            includeSnapshot = true,
        )
        if (!retry) {
            finishSession(problem = message, reason = StopReason.START_FAILED, detail = "trigger=$trigger")
            return
        }
        routingRetried = true
        retrySameServer("vpn_routing_retry")
    }

    // Called with the service lock held, so a stop cannot race with publishing STARTING.
    private fun retrySameServer(trigger: String) {
        val retryRef = ServerRef(activeSourceId, activeServerId)
        val retryName = activeServerName
        val routingRetry = trigger == "vpn_routing_retry"
        val handoverRetry = trigger == "handover_stall_retry"
        handoverTask?.cancel(false)
        handoverTask = null
        connectionAttempt?.cancelHandoverProbe()
        connectionAttempt = null
        recovering = true
        running = false
        ConnectionLog.recordEvent(
            this,
            when {
                routingRetry -> "VPN_ROUTING_RETRYING_SAME"
                handoverRetry -> "HANDOVER_STALL_RETRYING_SAME"
                else -> "CORE_STOPPED_RETRYING_SAME"
            },
            "server=\"$retryName\"",
            includeSnapshot = true,
        )
        notifyState("Stabilizing VPN tunnel…")
        Tunnel.live.value = Session(
            Phase.STARTING,
            id = retryRef.nodeId,
            sourceId = retryRef.sourceId,
            disconnectNote = "Stabilizing connection…",
        )
        QuickToggle.refresh(this)
        GpsSpoofing.requestRefresh()
        worker.execute {
            stopTunnelOnWorker()
            ExitLocations.clearLookup()
            if (routingRetry && !ending && !cancelled) Thread.sleep(MIN_COMPETING_VPN_CHECK_MS)
            if (ending || cancelled) return@execute
            if (policy.serviceMode != "proxy" && ConnectionLog.hasActiveVpnTransport(this)) {
                recovering = false
                finishSession(
                    problem = "Disconnected (another VPN is active).",
                    reason = StopReason.ON_REVOKE,
                    detail = "otherVpnActive=true",
                )
                return@execute
            }
            if (policy.serviceMode != "proxy" && runCatching { prepare(this) != null }.getOrDefault(true)) {
                recovering = false
                finishSession(
                    problem = "Android revoked VPN access (VPN consent cleared).",
                    reason = StopReason.ON_REVOKE,
                    detail = "consentRevoked=true",
                )
                return@execute
            }
            connectStartedAt = SystemClock.elapsedRealtime()
            connectedAt = 0L
            AetherRuntime.resetConnectCancel()
            startTunnelOnWorker(
                trigger = trigger,
                isRecovery = true,
                explicitRef = retryRef,
                explicitName = retryName,
            )
        }
    }

    private fun stopTunnelOnWorker() {
        Core.onCoreStopped = null
        AetherRuntime.onTunnelStopped = null
        runCatching { LanShare.stop() }
        runCatching { Core.stopTunnel() }
        runCatching { AetherRuntime.stopTunnel() }
        runCatching { descriptor?.close() }
        descriptor = null
    }

    private fun tryFailoverOnWorker(
        profile: Profile,
        failedRef: ServerRef?,
        failedName: String,
        failureKind: FailoverFailureKind,
        trigger: RecoveryTrigger,
        detail: String? = null,
    ) {
        val token = synchronized(this) {
            if (ending || cancelled || failingOver || recovering) return
            if (profile.policy.serverLock || Tunnel.autoSwitchGuard.isLocked()) return
            val token = Tunnel.autoSwitchGuard.beginAutoSwitch(failedRef, failureKind)
            if (token == null) {
                finishSession(
                    problem =
                        if (failedName.isNotBlank()) "Server \"$failedName\" is unavailable. VPN disconnected."
                        else "Could not reconnect. VPN disconnected.",
                    reason = StopReason.START_FAILED,
                    detail = "failover_limit_reached",
                )
                return
            }
            failingOver = true
            running = false
            handoverTask?.cancel(false)
            handoverTask = null
            connectionAttempt?.cancelHandoverProbe()
            connectionAttempt = null
            token
        }
        var currentFailedRef = failedRef
        var currentFailureKind = failureKind
        try {
            val availability = availabilityFromDelays(Tunnel.pingSnapshot, PingCache.read(this, profile))
            while (true) {
                if (recovering) return
                if (ending || cancelled || !Tunnel.autoSwitchGuard.isStillValid(token)) {
                    ConnectionLog.recordEvent(this, "FAILOVER_CANCELLED_BY_LOCK", "reason=lock_or_cancel")
                    finishSession(
                        reason = if (cancelled) StopReason.USER_HOME_CANCEL else StopReason.UNKNOWN,
                        detail = "Automatic switch cancelled.",
                    )
                    return
                }
                connectionAttempt = null
                stopTunnelOnWorker()
                ExitLocations.clearLookup()
                if (ending || cancelled) return
                if (profile.policy.serviceMode != "proxy") {
                    if (ConnectionLog.hasActiveVpnTransport(this)) {
                        finishSession(
                            problem = "Disconnected (another VPN is active).",
                            reason = StopReason.ON_REVOKE,
                            detail = "otherVpnActive=true",
                        )
                        return
                    }
                    if (runCatching { prepare(this) != null }.getOrDefault(true)) {
                        finishSession(
                            problem = "Android revoked VPN access (VPN consent cleared).",
                            reason = StopReason.ON_REVOKE,
                            detail = "consentRevoked=true",
                        )
                        return
                    }
                }
                val candidate =
                    pickFallbackCandidate(
                        profile = profile,
                        failedRef = currentFailedRef,
                        excludedKeys = Tunnel.autoSwitchGuard.excludedKeys(),
                        excludedNodeIds = Tunnel.autoSwitchGuard.excludedNodeIds(),
                        availability = availability,
                        failureKind = currentFailureKind,
                    )
                if (candidate == null) {
                    ConnectionLog.recordEvent(
                        this,
                        "FAILOVER_NO_CANDIDATE",
                        "failed=\"$failedName\" detail=\"${detail.orEmpty()}\"",
                        includeSnapshot = true,
                    )
                    finishSession(
                        problem =
                            if (failedName.isNotBlank())
                                "Server \"$failedName\" is unavailable. No eligible alternative server found."
                            else
                                "No eligible alternative server found.",
                        reason = StopReason.START_FAILED,
                        detail = "no_eligible_fallback",
                    )
                    return
                }
                val (altSource, altNode, altLatency) = candidate
                val altRef = ServerRef(altSource.id, altNode.id)
                ConnectionLog.recordEvent(
                    this,
                    "FAILOVER_TRYING",
                    "from=\"$failedName\" to=\"${altNode.name}\" latency=${altLatency ?: -1}ms trigger=${trigger.name}",
                    includeSnapshot = true,
                )
                Tunnel.live.value = Session(
                    Phase.STARTING,
                    id = altNode.id,
                    sourceId = altSource.id,
                    disconnectNote = "Switching to ${altNode.name}…",
                )
                QuickToggle.refresh(this)
                GpsSpoofing.requestRefresh()
                notifyState("Switching to ${altNode.name}…")
                if (ending || cancelled || !Tunnel.autoSwitchGuard.isStillValid(token)) {
                    ConnectionLog.recordEvent(this, "FAILOVER_CANCELLED_BY_LOCK", "before_vault_write=true")
                    finishSession(
                        reason = if (cancelled) StopReason.USER_HOME_CANCEL else StopReason.UNKNOWN,
                        detail = "Automatic switch cancelled.",
                    )
                    return
                }
                connectStartedAt = SystemClock.elapsedRealtime()
                connectedAt = 0L
                coreStopRetried = false
                AetherRuntime.resetConnectCancel()
                val attemptError =
                    try {
                        val updatedProfile = profile.copy(selected = altNode.id, selectedSourceId = altSource.id)
                        Vault.write(this, updatedProfile)
                        if (ending || cancelled || !Tunnel.autoSwitchGuard.isStillValid(token)) {
                            ConnectionLog.recordEvent(this, "FAILOVER_CANCELLED_BY_LOCK", "before_start=true")
                            finishSession(
                                reason = if (cancelled) StopReason.USER_HOME_CANCEL else StopReason.UNKNOWN,
                                detail = "Automatic switch cancelled.",
                            )
                            return
                        }
                        val switchedNote = failoverSwitchedMessage(altNode.name, failedName)
                        val connected = connectNodeOnWorker(
                            profile = updatedProfile,
                            source = altSource,
                            selected = altNode,
                            trigger = "failover",
                            isRecovery = false,
                            overrideNote = switchedNote,
                        )
                        if (!connected) return
                        if (ending || cancelled || !Tunnel.autoSwitchGuard.isStillValid(token)) {
                            ConnectionLog.recordEvent(this, "FAILOVER_CANCELLED_BY_LOCK", "after_connect=true")
                            finishSession(
                                reason = if (cancelled) StopReason.USER_HOME_CANCEL else StopReason.UNKNOWN,
                                detail = "Automatic switch cancelled.",
                            )
                            return
                        }
                        Tunnel.autoSwitchedRef.value = altRef
                        ConnectionLog.recordEvent(
                            this,
                            "FAILOVER_SWITCHED",
                            "from=\"$failedName\" to=\"${altNode.name}\" latency=${altLatency ?: -1}ms",
                            includeSnapshot = true,
                        )
                        return
                    } catch (_: AetherCancelled) {
                        finishSession(reason = StopReason.USER_HOME_CANCEL)
                        return
                    } catch (e: Throwable) {
                        e
                    }
                if (ending || cancelled || !Tunnel.autoSwitchGuard.isStillValid(token)) {
                    finishSession(
                        reason = if (cancelled) StopReason.USER_HOME_CANCEL else StopReason.UNKNOWN,
                        detail = "Automatic switch cancelled.",
                    )
                    return
                }
                val canTryNext =
                    Tunnel.autoSwitchGuard.recordCandidateFailure(altRef, FailoverFailureKind.SERVER_FAILED)
                ConnectionLog.recordEvent(
                    this,
                    "FAILOVER_CANDIDATE_FAILED",
                    "to=\"${altNode.name}\" error=\"${attemptError.message.orEmpty().take(120)}\" tryNext=$canTryNext",
                )
                if (!canTryNext) {
                    finishSession(
                        problem =
                            if (failedName.isNotBlank())
                                "Server \"$failedName\" is unavailable and automatic switching could not connect."
                            else
                                "Automatic switching could not connect to an alternative server.",
                        reason = StopReason.START_FAILED,
                        detail = "failover_exhausted",
                    )
                    return
                }
                currentFailedRef = altRef
                currentFailureKind = FailoverFailureKind.SERVER_FAILED
            }
        } finally {
            failingOver = false
            Tunnel.autoSwitchGuard.finishAutoSwitch(token)
        }
    }

    @Synchronized
    private fun finishSession(
        problem: String? = null,
        reason: StopReason = if (problem != null) StopReason.START_FAILED else StopReason.UNKNOWN,
        detail: String? = null,
        keepDesiredConnected: Boolean = false,
    ) {
        if (ending) return
        ending = true
        handoverTask?.cancel(false)
        handoverTask = null
        connectionAttempt?.cancelHandoverProbe()
        connectionAttempt = null
        recovering = false
        failingOver = false
        val uptimeMs =
            if (connectedAt > 0L) (SystemClock.elapsedRealtime() - connectedAt).coerceAtLeast(0L)
            else 0L
        val uiProblem = if (reason.isError) problem ?: reason.uiSummary(detail) else null
        val uiNote = if (reason.isError) null else reason.uiSummary(detail)
        ConnectionLog.recordDisconnect(
            c = this,
            reason = reason,
            uiSummary = uiProblem ?: uiNote.orEmpty(),
            detail = detail,
            uptimeMs = uptimeMs,
            includeStderrTail = (reason == StopReason.CORE_STOPPED || reason == StopReason.START_FAILED),
            keepDesiredConnected = keepDesiredConnected,
        )
        ExitLocations.clearLookup()
        Tunnel.live.value = Session(Phase.STOPPING)
        QuickToggle.refresh(this)
        GpsSpoofing.requestRefresh()
        worker.execute {
            stopTunnelOnWorker()
            running = false
            NetMonitor.onInterfaceChanged = null
            NetMonitor.stop(this)
            TunnelLogs.event(if (reason.isError && !cancelled) "error" else "info",
                if (cancelled) "Connection cancelled" else uiProblem ?: uiNote ?: "Disconnected")
            var finalProblem = uiProblem
            if (reason == StopReason.ON_REVOKE && policy.serviceMode != "proxy" && detail != "otherVpnActive=true") {
                val otherVpn = ConnectionLog.hasActiveVpnTransport(this)
                val refined = if (otherVpn) "Disconnected (another VPN is active)." else null
                ConnectionLog.recordPostRevokeCheck(this, otherVpn, refined)
                if (refined != null) finalProblem = refined
            }
            main.post {
                var restartTrigger: String? = null
                var stopId = 0
                synchronized(this) {
                    if (!destroyed && restartRequested) {
                        restartRequested = false
                        restartTrigger = pendingStartTrigger
                        pendingStartTrigger = "connect"
                        ending = false
                    } else {
                        ending = false
                        stopId = startId
                        if (!destroyed && foreground) {
                            @Suppress("DEPRECATION")
                            stopForeground(true)
                            foreground = false
                        }
                        if (!destroyed || Tunnel.live.value.phase == Phase.STOPPING) {
                            Tunnel.live.value = Session(
                                problem = if (cancelled && reason != StopReason.SERVICE_DESTROYED) null else finalProblem,
                                disconnectNote = uiNote,
                            )
                            QuickToggle.refresh(this)
                        }
                    }
                }
                if (restartTrigger != null) {
                    if (!foreground) notifyState("Starting tunnel…")
                    beginConnection(restartTrigger!!)
                } else if (!destroyed) {
                    stopSelfResult(stopId)
                }
            }
        }
    }

    @Synchronized
    override fun onRevoke() {
        if (policy.serviceMode == "proxy" || ending) return
        if (recovering && connectionAttempt == null) {
            ConnectionLog.recordEvent(this, "ON_REVOKE_WHILE_RECOVERING", "ignoring duplicate revoke")
            return
        }
        if (!Tunnel.autoRecoverRevoke) {
            finishSession(
                problem = "Android revoked VPN access.",
                reason = StopReason.ON_REVOKE,
                detail = "autoRecover=off",
            )
            return
        }
        val now = SystemClock.elapsedRealtime()
        val uptimeMs =
            if (connectedAt > 0L) (now - connectedAt).coerceAtLeast(0L)
            else 0L
        val screenOn = ConnectionLog.isScreenInteractive(this)
        // A clean 30s+ session resets the backoff so normal periodic shade opens stay fast.
        if (uptimeMs >= STABLE_UPTIME_RESET_MS) {
            Tunnel.revokeGuard.reset()
            Tunnel.autoSwitchGuard.resetEpisode()
        }
        val settleMs = Tunnel.revokeGuard.nextSettleMs(now, screenOn)
        val maxAttempts = Tunnel.revokeGuard.maxAttemptsFor(screenOn)
        if (settleMs == null) {
            ConnectionLog.recordEvent(
                this,
                "REVOKE_RECOVERY_LIMIT_REACHED",
                "max=$maxAttempts screenOn=$screenOn windowMs=${Tunnel.revokeGuard.windowDurationMs}",
                includeSnapshot = true,
            )
            finishSession(
                problem = "Android repeatedly revoked VPN access (auto-recovery paused).",
                reason = StopReason.ON_REVOKE,
                detail = "circuitBreaker=tripped",
            )
            return
        }
        handlePhantomRevokeRecovery(settleMs, uptimeMs, screenOn)
    }

    // Called with the service lock held from onRevoke.
    private fun handlePhantomRevokeRecovery(settleMs: Long, uptimeMs: Long, screenOn: Boolean) {
        if (cancelled || activeServerId.isBlank()) {
            finishSession(reason = StopReason.ON_REVOKE)
            return
        }
        val wasRunning = running
        handoverTask?.cancel(false)
        handoverTask = null
        connectionAttempt?.cancelHandoverProbe()
        connectionAttempt = null
        recovering = true
        failingOver = false
        running = false
        if (!wasRunning) AetherRuntime.cancelConnect()
        Tunnel.wakeRecoveryRequested = false
        ConnectionLog.recordEvent(
            this,
            "ON_REVOKE_DETECTED",
            "uptime=${LogStore.formatUptime(uptimeMs)} settleMs=$settleMs screenOn=$screenOn",
            includeSnapshot = true,
        )
        notifyState("Stabilizing VPN tunnel…")
        Tunnel.live.value = Session(
            Phase.STARTING,
            id = activeServerId,
            disconnectNote = "Stabilizing connection…",
            sourceId = activeSourceId,
        )
        QuickToggle.refresh(this)
        GpsSpoofing.requestRefresh()
        worker.execute {
            stopTunnelOnWorker()
            ExitLocations.clearLookup()

            // Settle window so a real competing VPN finishes establishing or an open shade settles.
            var waited = 0L
            while (waited < settleMs) {
                if (ending || cancelled || !recovering) return@execute
                if (waited >= MIN_COMPETING_VPN_CHECK_MS && Tunnel.wakeRecoveryRequested) {
                    Tunnel.wakeRecoveryRequested = false
                    ConnectionLog.recordEvent(
                        this,
                        "RECOVERY_WAKE_ON_FOCUS",
                        "waitedMs=$waited targetMs=$settleMs",
                    )
                    break
                }
                val step = minOf(100L, settleMs - waited)
                runCatching { Thread.sleep(step) }
                waited += step
            }
            if (ending || cancelled || !recovering) return@execute

            val otherVpn = ConnectionLog.hasActiveVpnTransport(this)
            if (otherVpn) {
                ConnectionLog.recordEvent(
                    this,
                    "REVOKE_CONFIRMED",
                    "otherVpnActive=true",
                    includeSnapshot = true,
                )
                recovering = false
                finishSession(
                    problem = "Disconnected (another VPN is active).",
                    reason = StopReason.ON_REVOKE,
                    detail = "otherVpnActive=true",
                )
                return@execute
            }

            // Safe to inspect consent only after confirming no other VPN is active.
            val needsConsent = runCatching { prepare(this) != null }.getOrDefault(true)
            if (needsConsent) {
                ConnectionLog.recordEvent(
                    this,
                    "REVOKE_CONSENT_LOST",
                    "otherVpnActive=false consentRevoked=true",
                    includeSnapshot = true,
                )
                recovering = false
                finishSession(
                    problem = "Android revoked VPN access (VPN consent cleared).",
                    reason = StopReason.ON_REVOKE,
                    detail = "consentRevoked=true",
                )
                return@execute
            }

            val attempt = Tunnel.revokeGuard.recordAttempt(SystemClock.elapsedRealtime())
            val maxAttempts = Tunnel.revokeGuard.maxAttemptsFor(screenOn)
            ConnectionLog.recordEvent(
                this,
                "PHANTOM_REVOKE_RECOVERING",
                "attempt=$attempt/$maxAttempts settleMs=$settleMs screenOn=$screenOn",
                includeSnapshot = true,
            )
            connectStartedAt = SystemClock.elapsedRealtime()
            connectedAt = 0L
            AetherRuntime.resetConnectCancel()
            startTunnelOnWorker(
                trigger = "phantom_revoke_recovery",
                isRecovery = true,
                explicitRef = ServerRef(activeSourceId, activeServerId),
                explicitName = activeServerName,
            )
        }
    }

    companion object {
        private const val STABLE_UPTIME_RESET_MS = 30_000L
        private const val MIN_COMPETING_VPN_CHECK_MS = 1_200L
        private const val VPN_ROUTING_TIMEOUT_MS = 5_000L
        private const val VPN_ROUTING_CHECK_MS = 5_000L
        private const val VPN_ROUTING_RECHECK_MS = 1_000L
        private const val RECOVERY_NETWORK_WAIT_MS = 6_000L
        private const val HANDOVER_SETTLE_MS = 2_500L
        private const val HANDOVER_CONFIRM_DELAY_MS = 2_000L
        private const val HANDOVER_PROBE_TIMEOUT_MS = 5_000
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        ConnectionLog.recordEvent(
            this,
            "TASK_REMOVED",
            "phase=${Tunnel.live.value.phase} running=$running",
            includeSnapshot = true,
        )
        super.onTaskRemoved(rootIntent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if ((running || Tunnel.live.value.phase == Phase.STARTING) &&
            level >= TRIM_MEMORY_RUNNING_LOW
        ) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastTrimLogAt >= 10_000L) {
                lastTrimLogAt = now
                ConnectionLog.recordEvent(
                    this,
                    "TRIM_MEMORY",
                    "level=$level",
                    includeSnapshot = true,
                )
            }
        }
    }

    /**
     * Fail before starting the core when another app already holds
     * the chosen local proxy port, with a message that says so
     * instead of a generic start failure.
     */
    private fun checkProxyPortFree(port: Int) {
        runCatching {
                java.net.ServerSocket(
                        port,
                        1,
                        java.net.InetAddress.getByName("127.0.0.1"),
                    )
                    .close()
            }
            .onFailure {
                error(
                    "Proxy port $port is already in use. Choose another port in Settings."
                )
            }
    }

    override fun onDestroy() {
        GpsSpoofing.detachService(this)
        destroyed = true
        restartRequested = false
        handoverTask?.cancel(false)
        handoverTask = null
        connectionAttempt?.cancelHandoverProbe()
        NetMonitor.onInterfaceChanged = null
        if (!ending && (starting || running || recovering || failingOver)) {
            cancelled = true
            AetherRuntime.cancelConnect()
            finishSession(
                problem = StopReason.SERVICE_DESTROYED.uiSummary(),
                reason = StopReason.SERVICE_DESTROYED,
            )
        } else {
            ConnectionLog.recordEvent(this, "SERVICE_DESTROYED_AFTER_STOP", "ending=$ending")
        }
        worker.shutdown()
        super.onDestroy()
    }

    override fun autoDetectInterfaceControl(fd: Int) {
        if (policy.serviceMode != "proxy" && !protect(fd) && !protectionWarning) {
            protectionWarning = true
            TunnelLogs.event("warn", "Android refused socket protection; app UID is excluded from the VPN.")
        }
    }

    override fun sendNotification(notification: CoreNotification) {}

    override fun cancelNotification(identifier: String, typeID: Int) {}

    private fun includeApp(builder: Builder, name: String): Boolean {
        if (name == packageName) return false
        return try {
            builder.addAllowedApplication(name)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun excludeApp(builder: Builder, name: String) {
        runCatching { builder.addDisallowedApplication(name) }
            .onFailure { if (it !is PackageManager.NameNotFoundException) throw it }
    }

    @Synchronized
    override fun openTun(options: TunOptions): Int {
        val attempt = checkNotNull(connectionAttempt) { "Connection cancelled" }
        check(policy.serviceMode != "proxy") { "proxy mode has no TUN" }
        check(isCurrentAttempt(attempt)) { "Connection cancelled" }
        check(prepare(this) == null) { "android: missing vpn permission" }
        val builder = Builder().setSession("Arq").setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        val addresses = (options.inet4Address.asIterable() + options.inet6Address.asIterable())
            .mapTo(mutableSetOf()) {
                val address = InetAddress.getByName(it.address)
                builder.addAddress(address, it.prefix)
                VpnPrefix(address, it.prefix)
            }
        val routes = mutableSetOf<VpnPrefix>()
        fun addRoute(address: String, length: Int) {
            val inetAddress = InetAddress.getByName(address)
            if (Build.VERSION.SDK_INT >= 33) {
                val prefix = IpPrefix(inetAddress, length)
                builder.addRoute(prefix)
                routes.add(VpnPrefix(prefix.address, length))
            } else {
                builder.addRoute(inetAddress, length)
                routes.add(VpnPrefix(inetAddress, length))
            }
        }
        if (options.autoRoute) {
            if (options.dnsMode != DNSModeDisabled)
                options.dnsServerAddress.forEach { builder.addDnsServer(it) }
            if (Build.VERSION.SDK_INT >= 33) {
                if (options.inet4RouteAddress.isNotEmpty())
                    options.inet4RouteAddress.forEach { addRoute(it.address, it.prefix) }
                else if (options.inet4Address.isNotEmpty()) addRoute("0.0.0.0", 0)
                if (options.inet6RouteAddress.isNotEmpty())
                    options.inet6RouteAddress.forEach { addRoute(it.address, it.prefix) }
                else if (options.inet6Address.isNotEmpty()) addRoute("::", 0)
                for (route in options.inet4RouteExcludeAddress.asIterable() + options.inet6RouteExcludeAddress.asIterable()) {
                    val prefix = IpPrefix(InetAddress.getByName(route.address), route.prefix)
                    builder.excludeRoute(prefix)
                    routes.remove(VpnPrefix(prefix.address, route.prefix))
                }
            } else {
                if (options.inet4Address.isNotEmpty())
                    options.inet4RouteRange.forEach { addRoute(it.address, it.prefix) }
                if (options.inet6Address.isNotEmpty())
                    options.inet6RouteRange.forEach { addRoute(it.address, it.prefix) }
            }
            /**
             * Anti-loop: our own app (and therefore the Aether child
             * process, which shares our UID) never enters the VPN —
             * excluded explicitly below, and simply not allowed in
             * "only" mode — so Aether's gateway traffic goes direct.
             */
            val selected = policy.packages - packageName
            when (policy.mode) {
                "only" -> {
                    check(selected.count { includeApp(builder, it) } > 0) {
                        "No selected apps are installed."
                    }
                }
                "except" -> {
                    excludeApp(builder, packageName)
                    selected.forEach { excludeApp(builder, it) }
                }
                else -> {
                    if (options.includePackage.isNotEmpty()) {
                        check(options.includePackage.count { includeApp(builder, it) } > 0) {
                            "No selected apps are installed."
                        }
                    } else {
                        options.excludePackage.forEach { excludeApp(builder, it) }
                        excludeApp(builder, packageName)
                    }
                }
            }
        }
        if (routes.isEmpty()) {
            val failure = VpnRoutingFailure("The VPN configuration provides no device routes.")
            attempt.routingFailure = failure
            throw failure
        }
        val manager = checkNotNull(getSystemService(ConnectivityManager::class.java))
        @Suppress("DEPRECATION")
        val previousInterfaces = if (Build.VERSION.SDK_INT >= 31) emptyMap() else {
            manager.allNetworks
                .filter { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
                .associateWith { manager.getLinkProperties(it)?.interfaceName }
        }
        val routing = VpnRouting(addresses, routes, previousInterfaces)
        val fd = checkNotNull(builder.establish()) { "android: vpn not prepared or revoked" }
        descriptor?.close()
        descriptor = fd
        attempt.routing = routing
        return fd.fd
    }
}
