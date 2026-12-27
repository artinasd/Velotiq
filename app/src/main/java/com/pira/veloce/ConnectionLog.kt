/**
 * Persistent connection and disconnect diagnostics log.
 * Every lifecycle transition, disconnect reason, revoke check, and
 * unexpected process exit is written locally (never contains credentials,
 * keys, or browsing destinations).
 */
package com.pira.veloce

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/** Why a VPN or local-proxy session stopped or started reconnecting. */
enum class StopReason(val code: String, val isError: Boolean) {
    USER_HOME("user_home", false),
    USER_HOME_CANCEL("user_home_cancel", false),
    USER_NOTIFICATION("user_notification", false),
    USER_NOTIFICATION_CANCEL("user_notification_cancel", false),
    USER_QUICK_CONTROL("user_quick_control", false),
    USER_QUICK_CONTROL_CANCEL("user_quick_control_cancel", false),
    SERVER_DELETED("server_deleted", false),
    RECONNECT_SERVER_SWITCH("reconnect_server_switch", false),
    RECONNECT_SETTINGS("reconnect_settings", false),
    RECONNECT_PROFILE_EDIT("reconnect_profile_edit", false),
    ON_REVOKE("on_revoke", true),
    CORE_STOPPED("core_stopped", true),
    START_FAILED("start_failed", true),
    SERVICE_DESTROYED("service_destroyed", true),
    SYSTEM_NULL_INTENT("system_null_intent", true),
    LAUNCH_FAILED("launch_failed", true),
    UNEXPECTED_EXIT("unexpected_exit", true),
    UNKNOWN("unknown", false);

    fun uiSummary(detail: String? = null): String =
        when (this) {
            USER_HOME -> "Disconnected by user (Home button)."
            USER_HOME_CANCEL -> "Connection cancelled by user (Home button)."
            USER_NOTIFICATION -> "Disconnected by user (notification)."
            USER_NOTIFICATION_CANCEL -> "Connection cancelled by user (notification)."
            USER_QUICK_CONTROL -> "Disconnected by user (tile or widget)."
            USER_QUICK_CONTROL_CANCEL -> "Connection cancelled by user (tile or widget)."
            SERVER_DELETED -> "Disconnected (active server deleted)."
            RECONNECT_SERVER_SWITCH -> "Reconnecting (server switched)."
            RECONNECT_SETTINGS -> "Reconnecting (settings changed)."
            RECONNECT_PROFILE_EDIT -> "Reconnecting (profile updated)."
            ON_REVOKE ->
                detail?.takeIf { it.startsWith("Android revoked VPN access") }
                    ?: "Android revoked VPN access."
            CORE_STOPPED ->
                detail?.trim()?.takeIf { it.isNotEmpty() }?.let { "Core stopped: $it" }
                    ?: "Core stopped unexpectedly."
            START_FAILED ->
                detail?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Could not start. Check the server, VPN permission, selected apps and DNS."
            SERVICE_DESTROYED -> "Android stopped the VPN service (onDestroy)."
            SYSTEM_NULL_INTENT -> "Android restarted or cleared the VPN service (null intent)."
            LAUNCH_FAILED -> "Android could not start the VPN service."
            UNEXPECTED_EXIT ->
                detail?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Previous session ended unexpectedly."
            UNKNOWN -> "Disconnected."
        }

    companion object {
        fun fromCode(code: String?): StopReason =
            values().firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/**
 * Circuit breaker and escalating settle backoff for phantom-revoke
 * auto-recovery: waits out prolonged Quick Settings shade interactions
 * with a short ceiling (max 5s), allows up to [maxAttemptsScreenOn]
 * attempts with the screen on and [maxAttemptsScreenOff] with the
 * screen off inside [windowMs].
 */
internal class RevokeRecoveryGuard(
    private val maxAttemptsScreenOn: Int = 8,
    private val maxAttemptsScreenOff: Int = 6,
    private val windowMs: Long = 90_000L,
    private val settleDelaysMs: List<Long> = listOf(1_200L, 2_000L, 3_000L, 4_000L, 5_000L),
) {
    private val attempts = ArrayDeque<Long>()

    val maxAttemptsCount: Int get() = maxAttemptsScreenOn
    val windowDurationMs: Long get() = windowMs

    fun maxAttemptsFor(screenOn: Boolean): Int =
        if (screenOn) maxAttemptsScreenOn else maxAttemptsScreenOff

    private fun prune(nowMs: Long) {
        while (attempts.isNotEmpty() && nowMs - attempts.first() > windowMs) {
            attempts.removeFirst()
        }
    }

    @Synchronized
    fun nextSettleMs(nowMs: Long, screenOn: Boolean = true): Long? {
        prune(nowMs)
        if (attempts.size >= maxAttemptsFor(screenOn)) return null
        return settleDelaysMs.getOrElse(attempts.size) { settleDelaysMs.last() }
    }

    @Synchronized
    fun canAttempt(nowMs: Long, screenOn: Boolean = true): Boolean =
        nextSettleMs(nowMs, screenOn) != null

    @Synchronized
    fun recordAttempt(nowMs: Long): Int {
        prune(nowMs)
        attempts.addLast(nowMs)
        return attempts.size
    }

    @Synchronized
    fun reset() {
        attempts.clear()
    }
}

/** Last persisted tunnel state, used to detect silent kills and preserve unseen errors. */
internal data class PersistedSessionState(
    val active: Boolean = false,
    val pid: Int = 0,
    val phase: String = "OFF",
    val startedWallMs: Long = 0L,
    val connectedWallMs: Long = 0L,
    val serverName: String = "",
    val serverKind: String = "",
    val serviceMode: String = "vpn",
    val lastReason: String = "",
    val unseenError: String? = null,
    val desiredConnected: Boolean = false,
    val serverId: String = "",
    val serverSourceId: String = "",
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("active", active)
            .put("pid", pid)
            .put("phase", phase)
            .put("startedWallMs", startedWallMs)
            .put("connectedWallMs", connectedWallMs)
            .put("serverName", serverName)
            .put("serverKind", serverKind)
            .put("serviceMode", serviceMode)
            .put("lastReason", lastReason)
            .put("unseenError", unseenError ?: JSONObject.NULL)
            .put("desiredConnected", desiredConnected)
            .put("serverId", serverId)
            .put("serverSourceId", serverSourceId)

    companion object {
        fun fromJson(j: JSONObject): PersistedSessionState {
            val rawError = j.optString("unseenError", "").takeIf { it.isNotBlank() && !j.isNull("unseenError") }
            return PersistedSessionState(
                active = j.optBoolean("active", false),
                pid = j.optInt("pid", 0),
                phase = j.optString("phase", "OFF"),
                startedWallMs = j.optLong("startedWallMs", 0L),
                connectedWallMs = j.optLong("connectedWallMs", 0L),
                serverName = j.optString("serverName", ""),
                serverKind = j.optString("serverKind", ""),
                serviceMode = j.optString("serviceMode", "vpn"),
                lastReason = j.optString("lastReason", ""),
                unseenError = rawError,
                desiredConnected = j.optBoolean("desiredConnected", false),
                serverId = j.optString("serverId", ""),
                serverSourceId = j.optString("serverSourceId", ""),
            )
        }
    }
}

/**
 * JVM-testable file store with bounded rotation (cuts from the front on a
 * newline boundary) and atomic session-state persistence.
 */
internal class LogStore(
    private val logFile: File,
    private val stateFile: File,
    private val maxBytes: Int = 256 * 1024,
    private val keepBytes: Int = 128 * 1024,
) {
    @Synchronized
    fun append(line: String) {
        runCatching {
            logFile.parentFile?.mkdirs()
            val clean = line.replace('\r', ' ').replace('\n', ' ')
            logFile.appendText(clean + "\n", Charsets.UTF_8)
            if (logFile.length() > maxBytes) rotate()
        }
    }

    private fun rotate() {
        val bytes = logFile.readBytes()
        if (bytes.size <= keepBytes) return
        val start = (bytes.size - keepBytes).coerceAtLeast(0)
        var newline = -1
        for (i in start until bytes.size) {
            if (bytes[i] == '\n'.code.toByte()) {
                newline = i
                break
            }
        }
        val sliceStart = if (newline in 0 until bytes.lastIndex) newline + 1 else start
        val kept = bytes.copyOfRange(sliceStart, bytes.size)
        writeAtomic(logFile, kept)
    }

    @Synchronized
    fun readAll(): String =
        runCatching { if (logFile.isFile) logFile.readText(Charsets.UTF_8) else "" }
            .getOrDefault("")

    @Synchronized
    fun readNewestFirst(): String {
        val text = readAll()
        if (text.isBlank()) return ""
        return text.lineSequence().filter { it.isNotBlank() }.toList().asReversed().joinToString("\n")
    }

    @Synchronized
    fun clear() {
        runCatching { if (logFile.exists()) logFile.delete() }
        val prev = readState()
        writeState(prev.copy(unseenError = null))
    }

    @Synchronized
    fun readState(): PersistedSessionState =
        runCatching {
            if (!stateFile.isFile) PersistedSessionState()
            else PersistedSessionState.fromJson(JSONObject(stateFile.readText(Charsets.UTF_8)))
        }.getOrDefault(PersistedSessionState())

    @Synchronized
    fun writeState(state: PersistedSessionState) {
        runCatching {
            stateFile.parentFile?.mkdirs()
            writeAtomic(stateFile, state.toJson().toString().toByteArray(Charsets.UTF_8))
        }
    }

    private fun writeAtomic(target: File, content: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        val wroteTmp = runCatching {
            tmp.writeBytes(content)
            tmp.renameTo(target)
        }.getOrDefault(false)
        if (!wroteTmp) {
            runCatching { tmp.delete() }
            target.writeBytes(content)
        }
    }

    companion object {
        fun formatTimestamp(wallMs: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(wallMs))

        fun formatUptime(durationMs: Long): String {
            val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
            val h = totalSeconds / 3600L
            val m = (totalSeconds % 3600L) / 60L
            val s = totalSeconds % 60L
            return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        }

        /** Human-readable labels matching android.app.ApplicationExitInfo.REASON_* values. */
        fun exitReasonLabel(reason: Int): String =
            when (reason) {
                1 -> "Exit self"
                2 -> "Signaled"
                3 -> "Low memory kill"
                4 -> "Crash"
                5 -> "Native crash"
                6 -> "ANR"
                7 -> "Initialization failure"
                8 -> "Permission change"
                9 -> "Excessive resource usage"
                10 -> "User requested (force stop / swipe)"
                11 -> "User stopped"
                12 -> "Dependency died"
                13 -> "Other system kill"
                14 -> "Freezer"
                15 -> "Package state change"
                else -> "Unknown ($reason)"
            }

        fun buildInterruptedSummary(
            reasonLabel: String,
            rssMb: Long?,
            description: String?,
        ): String {
            val extras = buildList {
                if (rssMb != null && rssMb > 0L) add("$rssMb MB RSS")
                val cleanDesc = description?.trim()?.takeIf { it.isNotEmpty() && !it.equals(reasonLabel, ignoreCase = true) }
                if (cleanDesc != null) add(cleanDesc.take(80))
            }
            val suffix = if (extras.isEmpty()) "" else " (${extras.joinToString(", ")})"
            return "Previous session ended unexpectedly: $reasonLabel$suffix."
        }
    }
}

/** Process-wide diagnostics logger backed by filesDir/connection-log.txt. */
object ConnectionLog {
    private const val LOG_FILE = "connection-log.txt"
    private const val STATE_FILE = "tunnel-session-state.json"

    @Volatile private var store: LogStore? = null
    @Volatile private var crashHandlerInstalled = false

    private fun storeOf(c: Context): LogStore {
        store?.let { return it }
        synchronized(this) {
            store?.let { return it }
            val created = LogStore(
                File(c.filesDir, LOG_FILE),
                File(c.filesDir, STATE_FILE),
            )
            store = created
            return created
        }
    }

    /** Enrich onRevoke() summary with consent and competing-VPN evidence. */
    fun revokeSummary(consentRevoked: Boolean, otherVpnActive: Boolean?): String =
        when {
            consentRevoked && otherVpnActive == true ->
                "Android revoked VPN access (another VPN active, VPN consent cleared)."
            consentRevoked ->
                "Android revoked VPN access (VPN consent cleared)."
            otherVpnActive == true ->
                "Android revoked VPN access (another VPN active, VPN consent intact)."
            else ->
                "Android revoked VPN access (VPN consent still intact)."
        }

    fun installCrashHandler(c: Context) {
        if (crashHandlerInstalled) return
        val appContext = c.applicationContext
        synchronized(this) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val frames = throwable.stackTrace.take(6).joinToString(" <- ") {
                        "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
                    }
                    val line =
                        "${LogStore.formatTimestamp(System.currentTimeMillis())} UNCAUGHT_CRASH " +
                            "thread=${thread.name} error=${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()} " +
                            "trace=[$frames] ${snapshot(appContext)}"
                    storeOf(appContext).append(line)
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    fun isScreenInteractive(c: Context): Boolean =
        runCatching {
            c.getSystemService(PowerManager::class.java)?.isInteractive != false
        }.getOrDefault(true)

    fun isBatteryUnrestricted(c: Context): Boolean =
        if (Build.VERSION.SDK_INT < 23) true
        else runCatching {
            c.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(c.packageName) == true
        }.getOrDefault(false)

    fun hasActiveVpnTransport(c: Context): Boolean =
        runCatching {
            val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
            @Suppress("DEPRECATION")
            cm.allNetworks.any { network ->
                cm.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }.getOrDefault(false)

    fun snapshot(c: Context, includeConsent: Boolean = false): String =
        buildList {
            runCatching {
                val pm = c.getSystemService(PowerManager::class.java) ?: return@runCatching
                add("screen=${if (pm.isInteractive) "on" else "off"}")
                if (Build.VERSION.SDK_INT >= 23) {
                    add("doze=${if (pm.isDeviceIdleMode) "yes" else "no"}")
                    add("batteryUnrestricted=${if (pm.isIgnoringBatteryOptimizations(c.packageName)) "yes" else "no"}")
                }
                add("powerSave=${if (pm.isPowerSaveMode) "yes" else "no"}")
            }
            runCatching {
                val cm = c.getSystemService(ConnectivityManager::class.java) ?: return@runCatching
                val network = NetMonitor.defaultNetwork ?: if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else null
                val caps = network?.let { cm.getNetworkCapabilities(it) }
                val lp = network?.let { cm.getLinkProperties(it) }
                val netType = when {
                    caps == null -> "none"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                    else -> "other"
                }
                add("net=$netType")
                val iface = lp?.interfaceName?.takeIf { it.isNotBlank() } ?: "none"
                add("iface=$iface")
                if (caps != null) {
                    add("metered=${if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "no" else "yes"}")
                }
            }
            runCatching {
                val mem = Debug.MemoryInfo()
                Debug.getMemoryInfo(mem)
                val pssMb = mem.totalPss / 1024
                val rssMb = readRssMb()
                add(if (rssMb != null) "mem=${pssMb}MB_pss/${rssMb}MB_rss" else "mem=${pssMb}MB_pss")
            }
            if (includeConsent) {
                val consent = runCatching {
                    if (VpnService.prepare(c) == null) "intact" else "revoked"
                }.getOrDefault("unknown")
                add("consent=$consent")
            }
        }.joinToString(" ")

    private fun readRssMb(): Long? =
        runCatching {
            val fields = File("/proc/self/statm").readText().trim().split(Regex("\\s+"))
            val rssPages = fields.getOrNull(1)?.toLongOrNull() ?: return null
            val pageSize = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
            (rssPages * pageSize) / (1024L * 1024L)
        }.getOrNull()

    fun deviceHeader(c: Context): String =
        buildString {
            appendLine("Velotiq diagnostics")
            appendLine("App: ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Build: ${Build.DISPLAY}")
            appendLine("Battery unrestricted: ${if (isBatteryUnrestricted(c)) "yes" else "no"}")
        }.trimEnd()

    fun readNewestFirst(c: Context): String = storeOf(c).readNewestFirst()

    fun clear(c: Context) = storeOf(c).clear()

    fun readCoreStderrTail(c: Context, maxLines: Int = 40): String =
        runCatching {
            val file = File(c.filesDir, "stderr.log").takeIf { it.isFile }
                ?: File(c.getExternalFilesDir(null) ?: c.filesDir, "stderr.log")
            if (!file.isFile) return ""
            val lines = file.readLines(Charsets.UTF_8)
            lines.takeLast(maxLines).joinToString("\n")
        }.getOrDefault("")

    fun buildFullReport(c: Context): String =
        buildString {
            appendLine(deviceHeader(c))
            appendLine()
            appendLine("--- Connection log (newest first) ---")
            val log = readNewestFirst(c)
            appendLine(if (log.isBlank()) "(empty)" else log)
            appendLine()
            appendLine("--- Core stderr (tail) ---")
            val stderr = readCoreStderrTail(c)
            appendLine(if (stderr.isBlank()) "(empty)" else stderr)
        }.trimEnd()

    fun recordConnectStart(
        c: Context,
        serverName: String,
        serverKind: String,
        serviceMode: String,
        serverId: String = "",
        serverSourceId: String = "",
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            val s = storeOf(c)
            s.append(
                "${LogStore.formatTimestamp(now)} CONNECT_START " +
                    "mode=$serviceMode kind=$serverKind server=\"${sanitize(serverName)}\" " +
                    "pid=${Process.myPid()} ${snapshot(c)}"
            )
            s.writeState(
                PersistedSessionState(
                    active = true,
                    pid = Process.myPid(),
                    phase = "STARTING",
                    startedWallMs = now,
                    connectedWallMs = 0L,
                    serverName = serverName.take(80),
                    serverKind = serverKind,
                    serviceMode = serviceMode,
                    lastReason = "",
                    unseenError = null,
                    desiredConnected = true,
                    serverId = serverId,
                    serverSourceId = serverSourceId,
                )
            )
        }
    }

    fun recordConnected(
        c: Context,
        serverName: String,
        serverKind: String,
        serviceMode: String,
        connectDurationMs: Long,
        mtu: Int,
        stack: String,
        serverId: String = "",
        serverSourceId: String = "",
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            val s = storeOf(c)
            s.append(
                "${LogStore.formatTimestamp(now)} CONNECTED " +
                    "mode=$serviceMode kind=$serverKind server=\"${sanitize(serverName)}\" " +
                    "connectMs=$connectDurationMs mtu=$mtu stack=$stack ${snapshot(c)}"
            )
            val prev = s.readState()
            s.writeState(
                prev.copy(
                    active = true,
                    pid = Process.myPid(),
                    phase = "ON",
                    connectedWallMs = now,
                    serverName = serverName.take(80),
                    serverKind = serverKind,
                    serviceMode = serviceMode,
                    desiredConnected = true,
                    serverId = serverId.ifBlank { prev.serverId },
                    serverSourceId = serverSourceId.ifBlank { prev.serverSourceId },
                )
            )
        }
    }

    fun recordDisconnect(
        c: Context,
        reason: StopReason,
        uiSummary: String,
        detail: String? = null,
        uptimeMs: Long = 0L,
        includeStderrTail: Boolean = false,
        keepDesiredConnected: Boolean = false,
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            val s = storeOf(c)
            val extra = buildList {
                add("reason=${reason.code}")
                if (uptimeMs > 0L) add("uptime=${LogStore.formatUptime(uptimeMs)}")
                if (!detail.isNullOrBlank()) add("detail=\"${sanitize(detail, 240)}\"")
                add("summary=\"${sanitize(uiSummary, 200)}\"")
            }.joinToString(" ")
            s.append("${LogStore.formatTimestamp(now)} DISCONNECT $extra ${snapshot(c, includeConsent = false)}")
            if (includeStderrTail) {
                val tail = readCoreStderrTail(c, maxLines = 12)
                if (tail.isNotBlank()) {
                    s.append("${LogStore.formatTimestamp(now)} CORE_STDERR_TAIL ${sanitize(tail, 800)}")
                }
            }
            val prev = s.readState()
            s.writeState(
                prev.copy(
                    active = false,
                    phase = "OFF",
                    lastReason = reason.code,
                    unseenError = if (reason.isError) uiSummary else null,
                    desiredConnected = keepDesiredConnected,
                )
            )
        }
    }

    fun shouldAutoRestartAfterKill(c: Context): Boolean =
        runCatching { storeOf(c).readState().desiredConnected }.getOrDefault(false)

    internal fun readPersistedState(c: Context): PersistedSessionState =
        runCatching { storeOf(c).readState() }.getOrDefault(PersistedSessionState())

    fun recordPostRevokeCheck(c: Context, otherVpnActive: Boolean, refinedSummary: String? = null) {
        runCatching {
            val now = System.currentTimeMillis()
            val s = storeOf(c)
            s.append(
                "${LogStore.formatTimestamp(now)} POST_REVOKE_CHECK " +
                    "otherVpnActive=$otherVpnActive ${snapshot(c, includeConsent = false)}"
            )
            if (refinedSummary != null) {
                val prev = s.readState()
                if (!prev.active && prev.lastReason == StopReason.ON_REVOKE.code) {
                    s.writeState(prev.copy(unseenError = refinedSummary))
                }
            }
        }
    }

    fun recordLaunchFailure(c: Context, error: Throwable) {
        runCatching {
            val now = System.currentTimeMillis()
            val s = storeOf(c)
            val summary = StopReason.LAUNCH_FAILED.uiSummary()
            s.append(
                "${LogStore.formatTimestamp(now)} LAUNCH_FAILED " +
                    "error=${error.javaClass.simpleName}: \"${sanitize(error.message.orEmpty(), 200)}\" " +
                    "${snapshot(c)}"
            )
            val prev = s.readState()
            s.writeState(
                prev.copy(
                    active = false,
                    phase = "OFF",
                    lastReason = StopReason.LAUNCH_FAILED.code,
                    unseenError = summary,
                )
            )
        }
    }

    fun recordEvent(c: Context, tag: String, detail: String, includeSnapshot: Boolean = false) {
        runCatching {
            val now = System.currentTimeMillis()
            val snap = if (includeSnapshot) " " + snapshot(c) else ""
            storeOf(c).append("${LogStore.formatTimestamp(now)} $tag $detail$snap")
        }
    }

    fun markErrorSeen(c: Context) {
        runCatching {
            val s = storeOf(c)
            val prev = s.readState()
            if (prev.unseenError != null) s.writeState(prev.copy(unseenError = null))
        }
    }

    /**
     * Check whether the previous process died while the tunnel was active
     * (recording ApplicationExitInfo on Android 11+) or left an unseen
     * error disconnect before the user returned to Home.
     */
    fun recoverPreviousSession(c: Context): String? =
        runCatching {
            val s = storeOf(c)
            val prev = s.readState()
            if (prev.active) {
                val now = System.currentTimeMillis()
                var reasonLabel = "Process killed or crashed"
                var rssMb: Long? = null
                var description: String? = null
                val exitDetails = buildString {
                    if (Build.VERSION.SDK_INT >= 30) {
                        runCatching {
                            val am = c.getSystemService(ActivityManager::class.java) ?: return@runCatching
                            val byPid = am.getHistoricalProcessExitReasons(c.packageName, prev.pid, 5)
                            val candidates = if (byPid.isNotEmpty()) byPid else am.getHistoricalProcessExitReasons(c.packageName, 0, 5)
                            val match = candidates.firstOrNull { it.pid == prev.pid }
                                ?: candidates.firstOrNull { it.timestamp >= prev.startedWallMs - 2_000L }
                            if (match != null) {
                                reasonLabel = LogStore.exitReasonLabel(match.reason)
                                rssMb = if (match.rss > 0L) match.rss / 1024L else null
                                val pssMb = if (match.pss > 0L) match.pss / 1024L else null
                                description = match.description
                                append("exitReason=$reasonLabel(${match.reason}) status=${match.status} ")
                                append("importance=${match.importance} ")
                                if (pssMb != null) append("pss=${pssMb}MB ")
                                if (rssMb != null) append("rss=${rssMb}MB ")
                                append("exitAt=${LogStore.formatTimestamp(match.timestamp)} ")
                                if (!description.isNullOrBlank()) append("desc=\"${sanitize(description.orEmpty(), 160)}\"")
                            }
                        }
                    }
                }.trim()
                val summary = LogStore.buildInterruptedSummary(reasonLabel, rssMb, description)
                val uptimeMs =
                    if (prev.connectedWallMs > 0L) (now - prev.connectedWallMs).coerceAtLeast(0L)
                    else 0L
                s.append(
                    "${LogStore.formatTimestamp(now)} UNEXPECTED_PROCESS_EXIT " +
                        "prevPid=${prev.pid} prevPhase=${prev.phase} prevServer=\"${sanitize(prev.serverName)}\" " +
                        "approxUptime=${LogStore.formatUptime(uptimeMs)} " +
                        (if (exitDetails.isNotEmpty()) "$exitDetails " else "") +
                        "summary=\"${sanitize(summary, 200)}\""
                )
                val tail = readCoreStderrTail(c, maxLines = 12)
                if (tail.isNotBlank()) {
                    s.append("${LogStore.formatTimestamp(now)} CORE_STDERR_TAIL ${sanitize(tail, 800)}")
                }
                s.writeState(
                    prev.copy(
                        active = false,
                        phase = "OFF",
                        lastReason = StopReason.UNEXPECTED_EXIT.code,
                        unseenError = null,
                        desiredConnected = false,
                    )
                )
                return summary
            }
            if (!prev.unseenError.isNullOrBlank()) {
                val err = prev.unseenError
                s.writeState(prev.copy(unseenError = null))
                return err
            }
            null
        }.getOrNull()

    private fun sanitize(text: String, maxLen: Int = 80): String =
        text.replace('\r', ' ').replace('\n', ' ').replace('"', '\'').trim().take(maxLen)
}
