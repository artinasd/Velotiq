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
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.content.pm.PackageManager
import android.net.IpPrefix
import com.hiddify.core.DNSModeDisabled
import com.hiddify.core.Notification as CoreNotification
import com.hiddify.core.TunOptions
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
)

/** Starts/stops the tunnel service and publishes Session state. */
object Tunnel {
    val live = MutableStateFlow(Session())
    const val STOP = "com.pira.veloce.DISCONNECT"
    const val EXTRA_REASON = "com.pira.veloce.STOP_REASON"
    @Volatile var autoRecoverRevoke: Boolean = true
    @Volatile var wakeRecoveryRequested: Boolean = false
    internal val revokeGuard = RevokeRecoveryGuard()

    fun nudgeRecovery() {
        wakeRecoveryRequested = true
    }

    fun launch(c: Context) {
        if (live.value.phase != Phase.OFF) return
        revokeGuard.reset()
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
    }

    fun stop(c: Context, reason: StopReason = StopReason.USER_HOME) {
        if (reason in setOf(
                StopReason.USER_HOME,
                StopReason.USER_HOME_CANCEL,
                StopReason.USER_NOTIFICATION,
                StopReason.USER_NOTIFICATION_CANCEL,
                StopReason.SERVER_DELETED,
            )
        ) {
            revokeGuard.reset()
        }
        if (live.value.phase == Phase.OFF) return
        ExitLocations.clearLookup()
        c.startService(
            Intent(c, TunnelService::class.java)
                .setAction(STOP)
                .putExtra(EXTRA_REASON, reason.code)
        )
    }

    // Switch servers without user disconnect: stop, wait for OFF, reconnect.
    fun reconnect(c: Context, reason: StopReason = StopReason.RECONNECT_SERVER_SWITCH) {
        if (live.value.phase == Phase.OFF) {
            launch(c)
            return
        }
        stop(c, reason)
        Thread {
                repeat(100) {
                    if (live.value.phase == Phase.OFF) {
                        launch(c)
                        return@Thread
                    }
                    Thread.sleep(100)
                }
            }
            .start()
    }
}

/** Foreground service owning the connection (file header). */
class TunnelService : VpnService(), CorePlatform {
    override val appContext: Context get() = this
    private val worker =
        ScheduledThreadPoolExecutor(1).apply {
            setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
        }
    private var descriptor: ParcelFileDescriptor? = null
    private var policy = Policy()
    private var activeServerId = ""
    private var activeServerName = ""
    private var activeServerKind = ""
    private var connectStartedAt = 0L
    private var connectedAt = 0L
    @Volatile private var lastTrimLogAt = 0L
    @Volatile private var running = false
    @Volatile private var recovering = false
    @Volatile private var ending = false
    @Volatile private var cancelled = false

    override fun onCreate() {
        super.onCreate()
        ConnectionLog.installCrashHandler(this)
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
        startForeground(
            23,
            builder
                .setSmallIcon(R.drawable.status)
                .setContentTitle(tr(policy.language, "Veloce"))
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
                .build(),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Tunnel.STOP) {
            val rawReason = StopReason.fromCode(intent.getStringExtra(Tunnel.EXTRA_REASON))
            /*
             * Cancelling a connection still in flight (for example
             * Aether's gateway scan) is not an error: flag it and kill
             * the Aether child at once so the connect task unwinds
             * instead of waiting out the scan. The cleanup below is
             * queued behind that task on the single worker thread.
             */
            val isStarting = Tunnel.live.value.phase == Phase.STARTING || recovering
            recovering = false
            val effectiveReason =
                if (isStarting) {
                    cancelled = true
                    AetherRuntime.cancelConnect()
                    when (rawReason) {
                        StopReason.USER_HOME -> StopReason.USER_HOME_CANCEL
                        StopReason.USER_NOTIFICATION -> StopReason.USER_NOTIFICATION_CANCEL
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
            notifyState("Starting Always-on VPN…")
            if (ending) return START_NOT_STICKY
            if (running || recovering) return START_STICKY
            connectStartedAt = SystemClock.elapsedRealtime()
            connectedAt = 0L
            ExitLocations.clearLookup()
            AetherRuntime.resetConnectCancel()
            ConnectionLog.recordEvent(this, "ALWAYS_ON_START", "action=SERVICE_INTERFACE", includeSnapshot = true)
            Tunnel.live.value = Session(Phase.STARTING)
            worker.execute { startTunnelOnWorker("always_on") }
            return START_STICKY
        }
        if (intent == null) {
            notifyState("Restoring VPN…")
            if (ending) {
                @Suppress("DEPRECATION") stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
            if (running || recovering) return START_STICKY
            if (ConnectionLog.shouldAutoRestartAfterKill(this)) {
                connectStartedAt = SystemClock.elapsedRealtime()
                connectedAt = 0L
                ExitLocations.clearLookup()
                AetherRuntime.resetConnectCancel()
                ConnectionLog.recordEvent(this, "STICKY_RESTART_RECOVER", "desiredConnected=true", includeSnapshot = true)
                Tunnel.live.value = Session(Phase.STARTING)
                worker.execute { startTunnelOnWorker("sticky_restart") }
                return START_STICKY
            }
            ConnectionLog.recordEvent(this, "SYSTEM_NULL_INTENT_IDLE", "intent=null while idle")
            @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (ending || running || recovering) return START_STICKY
        connectStartedAt = SystemClock.elapsedRealtime()
        connectedAt = 0L
        ExitLocations.clearLookup()
        AetherRuntime.resetConnectCancel()
        runCatching {
            policy = Vault.read(this).policy
            Tunnel.autoRecoverRevoke = policy.autoRecoverRevoke
        }
        notifyState(
            if (policy.serviceMode == "proxy") "Starting local proxy…"
            else "Starting tunnel…"
        )
        Tunnel.live.value = Session(Phase.STARTING)
        worker.execute { startTunnelOnWorker("connect") }
        return START_STICKY
    }

    private fun startTunnelOnWorker(trigger: String, isRecovery: Boolean = false) {
        if (running || ending) return
        try {
            val profile = Vault.read(this)
            val selected = profile.current
            if (selected == null) {
                recovering = false
                finishSession(
                    problem = "Choose a server before connecting.",
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger no server selected",
                )
                return
            }
            policy = profile.policy
            Tunnel.autoRecoverRevoke = policy.autoRecoverRevoke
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
                    problem = "Open Veloce to enter credentials for this VPN profile.",
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger missing credentials",
                )
                return
            }
            activeServerId = selected.id
            activeServerName = selected.name
            activeServerKind = selected.kind
            if (!isRecovery) {
                ConnectionLog.recordConnectStart(
                    this,
                    activeServerName,
                    activeServerKind,
                    policy.serviceMode,
                )
            }
            if (!proxyMode) check(prepare(this) == null)
            if (proxyMode) checkProxyPortFree(policy.proxyPort)
            if (policy.shareLan) checkNotNull(lanAddress(this))
            NetMonitor.start(this)
            if (ending) {
                recovering = false
                return
            }
            Core.onCoreStopped = { message ->
                if (running && !recovering)
                    finishSession(
                        problem = "Core stopped: $message",
                        reason = StopReason.CORE_STOPPED,
                        detail = message,
                    )
            }
            /**
             * Aether runs as a child process before sing-box starts:
             * it scans for a gateway (status shows scanning, power
             * button cancels), then sing-box dials its loopback
             * SOCKS5. Our own UID is excluded from the VPN in
             * openTun, so its traffic goes direct.
             * The selected profile connects exactly as saved.
             * A Psiphon chain exists only as a saved Psiphon
             * profile (its direction is chosen in that profile);
             * connecting a server or Aether profile never asks
             * and never wraps it in an ephemeral chain.
             */
            val effective = selected
            val partner =
                when {
                    Psiphon.isPsiphon(effective) ->
                        profile.nodes.find {
                            it.id == Psiphon.settingsOf(effective).partnerId
                        }
                    Tor.isTor(effective) ->
                        profile.nodes.find {
                            it.id == Tor.settingsOf(effective).partnerId
                        }
                    else -> null
                }
            /**
             * Aether (and Psiphon, through the same child process)
             * runs before sing-box starts: it scans for a gateway
             * (status shows scanning, power button cancels), then
             * sing-box dials its loopback SOCKS5. Our own UID is
             * excluded from the VPN in openTun, so its traffic
             * goes direct and cannot loop into its own tunnel.
             */
            var aetherPort: Int? = null
            val needsChild =
                Aether.isAether(effective) ||
                    (Psiphon.isPsiphon(effective) &&
                        Psiphon.settingsOf(effective).mode != "psiphon-after") ||
                    (Tor.isTor(effective) &&
                        Tor.settingsOf(effective).needsAether)
            if (needsChild) {
                Tunnel.live.value = Session(Phase.STARTING, id = selected.id)
                notifyState(
                    if (Psiphon.isPsiphon(effective))
                        "Psiphon is connecting…"
                    else "Aether is scanning for a gateway…"
                )
                AetherRuntime.onTunnelStopped = { log ->
                    if (!ending && !recovering) {
                        val msg =
                            if (log.isEmpty())
                                "Aether stopped during startup. Check the network and profile settings."
                            else "Aether stopped during startup: $log"
                        finishSession(
                            problem = msg,
                            reason = StopReason.START_FAILED,
                            detail = "Aether stopped: $log",
                        )
                    }
                }
                aetherPort =
                    if (Tor.isTor(effective))
                        AetherRuntime.startTunnel(
                            this,
                            checkNotNull(partner) {
                                "The other hop for this Tor chain was not found. Edit the profile and choose it again."
                            },
                            null,
                        )
                    else AetherRuntime.startTunnel(this, effective, partner)
                if (ending) {
                    recovering = false
                    return
                }
            }
            Core.startTunnel(this, this, policy, effective, profile.nodes, aetherPort)
            running = true
            if (policy.shareLan) {
                /*
                 * App-owned LAN forwarder in front of the mixed
                 * inbound (custom proxy port in Proxy mode).
                 */
                try {
                    LanShare.start(
                        policy,
                        if (proxyMode) policy.proxyPort else 12334,
                        lanAddress(this),
                    )
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "LAN sharing port " + policy.lanPort +
                            " could not be opened. Choose another port in Routing."
                    )
                }
            }
            // Proxy mode has no TUN descriptor by design.
            if (!proxyMode) check(descriptor != null)
            if (ending) {
                recovering = false
                return
            }
            recovering = false
            val uid = Process.myUid()
            val connected =
                Session(
                    Phase.ON,
                    SystemClock.elapsedRealtime(),
                    TrafficStats.getUidRxBytes(uid),
                    TrafficStats.getUidTxBytes(uid),
                    selected.id,
                    disconnectNote = if (isRecovery) "Connection stabilized (auto-recovered)." else null,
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
            )
            if (isRecovery) {
                ConnectionLog.recordEvent(
                    this,
                    "PHANTOM_REVOKE_RECOVERED",
                    "server=\"$activeServerName\" connectMs=$connectMs",
                    includeSnapshot = true,
                )
            }
            Tunnel.live.value = connected
            /*
             * Once per connection, from the service (not the
             * Home screen): first try 2s after connecting,
             * up to 5 tries through the mixed inbound (the
             * custom port in Proxy mode, 12334 in VPN mode).
             */
            ExitLocations.startFor(
                connected,
                if (proxyMode) policy.proxyPort else 12334,
            )
            notifyState(
                if (proxyMode) "Local proxy active" else "VPN tunnel active"
            )
        } catch (_: AetherCancelled) {
            recovering = false
            // User cancelled while connecting: no error message.
            if (!ending) finishSession(reason = StopReason.USER_HOME_CANCEL)
        } catch (e: Throwable) {
            recovering = false
            if (cancelled) {
                if (!ending) finishSession(reason = StopReason.USER_HOME_CANCEL)
            } else {
                val userProblem =
                    e.message?.takeIf {
                        it.startsWith("Proxy port") ||
                            it.startsWith("LAN sharing port") ||
                            it.startsWith("Aether") ||
                            it.startsWith("Invalid Aether") ||
                            it.startsWith("Bundled Aether") ||
                            it.startsWith("Disconnect Aether")
                    }
                        ?: "Could not start. Check the server, VPN permission, selected apps and DNS."
                finishSession(
                    problem = userProblem,
                    reason = StopReason.START_FAILED,
                    detail = "trigger=$trigger ${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                )
            }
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
        recovering = false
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
        worker.execute {
            runCatching { LanShare.stop() }
            runCatching { Core.stopTunnel() }
            /*
             * Kill Aether on disconnect and server switch alike; a
             * cancelled connect reports no problem.
             */
            AetherRuntime.onTunnelStopped = null
            runCatching { AetherRuntime.stopTunnel() }
            running = false
            runCatching { descriptor?.close() }
            descriptor = null
            var finalProblem = uiProblem
            if (reason == StopReason.ON_REVOKE && policy.serviceMode != "proxy" && detail != "otherVpnActive=true") {
                val otherVpn = ConnectionLog.hasActiveVpnTransport(this)
                val refined = if (otherVpn) "Disconnected (another VPN is active)." else null
                ConnectionLog.recordPostRevokeCheck(this, otherVpn, refined)
                if (refined != null) finalProblem = refined
            }
            @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
            Tunnel.live.value =
                Session(
                    problem = if (cancelled) null else finalProblem,
                    disconnectNote = uiNote,
                )
            worker.shutdown()
        }
    }

    override fun onRevoke() {
        if (policy.serviceMode == "proxy" || ending) return
        if (recovering) {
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

    @Synchronized
    private fun handlePhantomRevokeRecovery(settleMs: Long, uptimeMs: Long, screenOn: Boolean) {
        if (ending || recovering) return
        recovering = true
        running = false
        Core.onCoreStopped = null
        AetherRuntime.onTunnelStopped = null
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
        )
        worker.execute {
            runCatching { LanShare.stop() }
            runCatching { Core.stopTunnel() }
            runCatching { AetherRuntime.stopTunnel() }
            runCatching { descriptor?.close() }
            descriptor = null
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
            startTunnelOnWorker("phantom_revoke_recovery", isRecovery = true)
        }
    }

    companion object {
        private const val STABLE_UPTIME_RESET_MS = 30_000L
        private const val MIN_COMPETING_VPN_CHECK_MS = 1_200L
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
        if (!ending && (running || recovering || Tunnel.live.value.phase == Phase.STARTING)) {
            finishSession(
                problem = StopReason.SERVICE_DESTROYED.uiSummary(),
                reason = StopReason.SERVICE_DESTROYED,
            )
        } else {
            ConnectionLog.recordEvent(this, "SERVICE_DESTROYED_AFTER_STOP", "ending=$ending")
        }
        super.onDestroy()
    }

    override fun autoDetectInterfaceControl(fd: Int) {
        protect(fd)
    }

    override fun sendNotification(notification: CoreNotification) {}

    override fun cancelNotification(identifier: String, typeID: Int) {}

    private fun includeApp(builder: Builder, name: String) {
        if (name == packageName) return
        runCatching { builder.addAllowedApplication(name) }
            .onFailure { if (it !is PackageManager.NameNotFoundException) throw it }
    }

    private fun excludeApp(builder: Builder, name: String) {
        runCatching { builder.addDisallowedApplication(name) }
            .onFailure { if (it !is PackageManager.NameNotFoundException) throw it }
    }

    @Synchronized
    override fun openTun(options: TunOptions): Int {
        check(policy.serviceMode != "proxy") { "proxy mode has no TUN" }
        check(!ending && prepare(this) == null) { "android: missing vpn permission" }
        val builder = Builder().setSession("Veloce").setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        for (address in options.inet4Address) builder.addAddress(address.address, address.prefix)
        for (address in options.inet6Address) builder.addAddress(address.address, address.prefix)
        if (options.autoRoute) {
            if (options.dnsMode != DNSModeDisabled)
                options.dnsServerAddress.forEach { builder.addDnsServer(it) }
            if (Build.VERSION.SDK_INT >= 33) {
                if (options.inet4RouteAddress.isNotEmpty())
                    options.inet4RouteAddress.forEach {
                        builder.addRoute(IpPrefix(java.net.InetAddress.getByName(it.address), it.prefix))
                    }
                else builder.addRoute("0.0.0.0", 0)
                if (options.inet6RouteAddress.isNotEmpty())
                    options.inet6RouteAddress.forEach {
                        builder.addRoute(IpPrefix(java.net.InetAddress.getByName(it.address), it.prefix))
                    }
                else builder.addRoute("::", 0)
                options.inet4RouteExcludeAddress.forEach {
                    builder.excludeRoute(IpPrefix(java.net.InetAddress.getByName(it.address), it.prefix))
                }
                options.inet6RouteExcludeAddress.forEach {
                    builder.excludeRoute(IpPrefix(java.net.InetAddress.getByName(it.address), it.prefix))
                }
            } else {
                options.inet4RouteRange.forEach { builder.addRoute(it.address, it.prefix) }
                options.inet6RouteRange.forEach { builder.addRoute(it.address, it.prefix) }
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
                    check(selected.isNotEmpty())
                    selected.forEach { includeApp(builder, it) }
                }
                "except" -> {
                    excludeApp(builder, packageName)
                    selected.forEach { excludeApp(builder, it) }
                }
                else -> {
                    if (options.includePackage.isNotEmpty())
                        options.includePackage.forEach { includeApp(builder, it) }
                    else {
                        options.excludePackage.forEach { excludeApp(builder, it) }
                        excludeApp(builder, packageName)
                    }
                }
            }
        }
        val fd = checkNotNull(builder.establish()) { "android: vpn not prepared or revoked" }
        descriptor?.close()
        descriptor = fd
        return fd.fd
    }
}
