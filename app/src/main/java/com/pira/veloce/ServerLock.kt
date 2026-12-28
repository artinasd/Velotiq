/**
 * Server lock decision engine, availability cache, failover ranking,
 * and thread-safe cancellation guard for automatic server switching.
 *
 * Kept pure and JVM-testable where possible so every lock and failover
 * invariant can be verified directly in unit tests.
 */
package com.pira.veloce

import android.content.Context
import java.io.File
import org.json.JSONObject

/** Cached availability and latency snapshot for one `(sourceId, nodeId)` row. */
internal data class ServerAvailability(
    val medianMs: Int? = null,
    val provenUnavailable: Boolean = false,
    val updatedAtMs: Long = 0L,
)

internal fun Delay.toServerAvailability(nowMs: Long = System.currentTimeMillis()): ServerAvailability? {
    if (busy || problem == "Stopped") return null
    val validMedian = median?.takeIf { it > 0 }
    if (validMedian != null) {
        return ServerAvailability(medianMs = validMedian, provenUnavailable = false, updatedAtMs = nowMs)
    }
    if (isProvenUnavailablePing(canTest = true, delay = this)) {
        return ServerAvailability(medianMs = null, provenUnavailable = true, updatedAtMs = nowMs)
    }
    return null
}

/**
 * Merge live ping results over persisted cache entries.
 * In-flight (`busy`) and `"Stopped"` entries never overwrite settled data.
 */
internal fun availabilityFromDelays(
    ping: Map<String, Delay>,
    cached: Map<String, ServerAvailability> = emptyMap(),
    nowMs: Long = System.currentTimeMillis(),
): Map<String, ServerAvailability> {
    if (ping.isEmpty()) return cached
    val merged = LinkedHashMap<String, ServerAvailability>(cached.size + ping.size)
    merged.putAll(cached)
    for ((key, delay) in ping) {
        val converted = delay.toServerAvailability(nowMs) ?: continue
        merged[key] = converted
    }
    return merged
}

/** Atomic local cache of last-known latency/availability keyed by `pingKey(sourceId, nodeId)`. */
internal class PingCacheStore(private val file: File) {
    @Synchronized
    fun read(): Map<String, ServerAvailability> =
        runCatching {
            if (!file.isFile) return emptyMap()
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, ServerAvailability>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                val median = if (obj.has("median") && !obj.isNull("median")) obj.optInt("median", -1).takeIf { it > 0 } else null
                val unavailable = obj.optBoolean("unavailable", false)
                val ts = obj.optLong("ts", 0L)
                if (median != null || unavailable) {
                    out[key] = ServerAvailability(medianMs = median, provenUnavailable = unavailable, updatedAtMs = ts)
                }
            }
            out
        }.getOrDefault(emptyMap())

    @Synchronized
    fun write(entries: Map<String, ServerAvailability>) {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject()
            for ((key, value) in entries) {
                if (value.medianMs == null && !value.provenUnavailable) continue
                root.put(
                    key,
                    JSONObject()
                        .put("median", value.medianMs ?: JSONObject.NULL)
                        .put("unavailable", value.provenUnavailable)
                        .put("ts", value.updatedAtMs),
                )
            }
            val content = root.toString().toByteArray(Charsets.UTF_8)
            val tmp = File(file.parentFile, file.name + ".tmp")
            val wroteTmp = runCatching {
                tmp.writeBytes(content)
                tmp.renameTo(file)
            }.getOrDefault(false)
            if (!wroteTmp) {
                runCatching { tmp.delete() }
                file.writeBytes(content)
            }
        }
    }
}

/** Process-wide ping cache storing only `sourceId:nodeId -> { median, unavailable, ts }`. */
internal object PingCache {
    private const val FILE_NAME = "ping-cache.json"
    @Volatile private var store: PingCacheStore? = null

    private fun storeOf(c: Context): PingCacheStore {
        store?.let { return it }
        synchronized(this) {
            store?.let { return it }
            val created = PingCacheStore(File(c.filesDir, FILE_NAME))
            store = created
            return created
        }
    }

    fun read(c: Context, profile: Profile? = null): Map<String, ServerAvailability> {
        val raw = storeOf(c).read()
        if (profile == null) return raw
        val valid = profile.sources.flatMapTo(HashSet()) { src ->
            src.nodes.map { node -> pingKey(src.id, node.id) }
        }
        return raw.filterKeys { it in valid }
    }

    fun write(c: Context, ping: Map<String, Delay>, profile: Profile) {
        runCatching {
            val valid = profile.sources.flatMapTo(HashSet()) { src ->
                src.nodes.map { node -> pingKey(src.id, node.id) }
            }
            val existing = storeOf(c).read().filterKeys { it in valid }
            val merged = availabilityFromDelays(ping.filterKeys { it in valid }, existing)
            storeOf(c).write(merged)
        }
    }
}

/** Whether a failover was triggered by a missing/deleted row or a runtime/connect failure. */
internal enum class FailoverFailureKind {
    PROFILE_DELETED_OR_MISSING,
    SERVER_FAILED,
}

/** Lifecycle trigger attempting to connect or recover the tunnel. */
internal enum class RecoveryTrigger {
    CONNECT,
    PHANTOM_REVOKE,
    STICKY_RESTART,
    ALWAYS_ON,
    CORE_STOPPED,
}

/** Result of resolving the exact profile a connect/recovery trigger must retry first. */
internal data class RecoveryTargetResolution(
    val targetEntry: Pair<Source, Node>?,
    val targetRef: ServerRef?,
    val targetName: String,
    val missingExplanation: String?,
)

internal fun lockedFailureMessage(
    serverName: String,
    failureKind: FailoverFailureKind,
    detail: String? = null,
): String {
    val cleanName = serverName.trim()
    return when (failureKind) {
        FailoverFailureKind.PROFILE_DELETED_OR_MISSING ->
            if (cleanName.isNotEmpty())
                "Locked server \"$cleanName\" was deleted or is unavailable. VPN disconnected."
            else
                "Selected server was deleted or is unavailable. Choose a server before connecting."
        FailoverFailureKind.SERVER_FAILED -> {
            val base =
                if (cleanName.isNotEmpty())
                    "Locked server \"$cleanName\" could not reconnect. VPN disconnected."
                else
                    "Could not reconnect to the locked server. VPN disconnected."
            val safeDetail =
                detail?.trim()?.takeIf {
                    it.isNotEmpty() &&
                        (it.startsWith("Aether") ||
                            it.startsWith("Invalid Aether") ||
                            it.startsWith("Bundled Aether") ||
                            it.startsWith("Proxy port") ||
                            it.startsWith("LAN sharing port") ||
                            it.startsWith("The other hop"))
                }
            if (safeDetail != null) "$base $safeDetail" else base
        }
    }
}

internal fun failoverSwitchedMessage(newServerName: String, previousServerName: String): String {
    val next = newServerName.trim()
    val prev = previousServerName.trim()
    return if (prev.isNotEmpty()) "Switched to $next ($prev unavailable)."
    else "Switched to $next."
}

/**
 * Resolve the exact `(source, node)` a connect/recovery attempt must try first.
 * Never substitutes an identical `nodeId` from another subscription when `sourceId` is known.
 */
internal fun resolveRecoveryTarget(
    profile: Profile,
    persisted: PersistedSessionState,
    trigger: RecoveryTrigger,
    explicitRef: ServerRef? = null,
    explicitName: String = "",
): RecoveryTargetResolution {
    val chosenRef =
        when (trigger) {
            RecoveryTrigger.PHANTOM_REVOKE ->
                explicitRef?.takeIf { it.nodeId.isNotBlank() } ?: profile.currentRef
            RecoveryTrigger.STICKY_RESTART ->
                if (persisted.serverId.isNotBlank()) ServerRef(persisted.serverSourceId, persisted.serverId)
                else profile.currentRef
            RecoveryTrigger.ALWAYS_ON,
            RecoveryTrigger.CONNECT,
            RecoveryTrigger.CORE_STOPPED,
            ->
                explicitRef?.takeIf { it.nodeId.isNotBlank() } ?: profile.currentRef
        }

    val entry =
        if (chosenRef != null && chosenRef.nodeId.isNotBlank()) {
            profile.findNode(chosenRef.sourceId, chosenRef.nodeId)
        } else {
            null
        }

    if (entry != null) {
        val (src, node) = entry
        return RecoveryTargetResolution(
            targetEntry = entry,
            targetRef = ServerRef(src.id, node.id),
            targetName = node.name,
            missingExplanation = null,
        )
    }

    val missingName =
        when {
            explicitName.isNotBlank() -> explicitName
            trigger == RecoveryTrigger.STICKY_RESTART && persisted.serverName.isNotBlank() -> persisted.serverName
            persisted.serverName.isNotBlank() && chosenRef == null -> persisted.serverName
            persisted.serverName.isNotBlank() && persisted.serverId == chosenRef?.nodeId -> persisted.serverName
            else -> ""
        }
    val explanation =
        when {
            profile.policy.serverLock && missingName.isNotBlank() ->
                lockedFailureMessage(missingName, FailoverFailureKind.PROFILE_DELETED_OR_MISSING)
            profile.policy.serverLock ->
                "Choose a server before connecting."
            missingName.isNotBlank() ->
                "Server \"$missingName\" was deleted or is unavailable."
            else ->
                "Choose a server before connecting."
        }
    return RecoveryTargetResolution(
        targetEntry = null,
        targetRef = chosenRef,
        targetName = missingName,
        missingExplanation = explanation,
    )
}

/**
 * Only confirmed server/profile failures may trigger automatic fallback.
 * Consent revocation, competing VPNs, manual stops, and local port/mode
 * errors must never silently switch servers.
 */
internal fun isConfirmedServerFailure(
    reason: StopReason?,
    errorMessage: String?,
    trigger: RecoveryTrigger,
    otherVpnActive: Boolean = false,
    consentMissing: Boolean = false,
    proxyModeAlwaysOn: Boolean = false,
    cancelled: Boolean = false,
): Boolean {
    if (cancelled || otherVpnActive || consentMissing || proxyModeAlwaysOn) return false
    if (reason != null) {
        when (reason) {
            StopReason.USER_HOME,
            StopReason.USER_HOME_CANCEL,
            StopReason.USER_NOTIFICATION,
            StopReason.USER_NOTIFICATION_CANCEL,
            StopReason.SERVER_DELETED,
            StopReason.ON_REVOKE,
            StopReason.RECONNECT_SERVER_SWITCH,
            StopReason.RECONNECT_SETTINGS,
            StopReason.RECONNECT_PROFILE_EDIT,
            -> return false
            else -> Unit
        }
    }
    val msg = errorMessage.orEmpty()
    val nonServerMarkers = listOf(
        "Proxy port",
        "LAN sharing port",
        "Always-on VPN requires",
        "missing vpn permission",
        "vpn not prepared",
        "lanAddress",
        "enter credentials",
        "No selected apps are installed",
        "Could not select the locked server",
        "Core did not establish its local tunnel",
        "The other config for this chain",
        "Chain core is not running",
        "No internet connection",
        "Another VPN is active",
        "VPN permission is required",
        "Android could not prepare",
        "Tor is not available",
    )
    if (nonServerMarkers.any { msg.contains(it, ignoreCase = true) }) return false
    if (reason == StopReason.CORE_STOPPED || trigger == RecoveryTrigger.CORE_STOPPED) return true
    if (reason == StopReason.START_FAILED) return true
    return msg.isNotBlank()
}

/** Whether a node can be safely auto-selected without a user consent/credential prompt. */
internal fun isEligibleFallbackNode(node: Node, allNodes: List<Node>): Boolean {
    if (node.plain) return false
    if (VpnProfiles.needsCredentials(node)) return false
    if (Psiphon.isPsiphon(node)) {
        val settings = Psiphon.settingsOf(node)
        if ((settings.needsServer || settings.needsAether) &&
            allNodes.none { it.id == settings.partnerId }
        ) {
            return false
        }
    }
    if (Tor.isTor(node)) {
        val settings = Tor.settingsOf(node)
        if ((settings.needsServer || settings.needsAether) &&
            allNodes.none { it.id == settings.partnerId }
        ) {
            return false
        }
    }
    return true
}

/** Candidate chosen for automatic failover when Server lock is OFF. */
internal data class FallbackCandidate(
    val source: Source,
    val node: Node,
    val latencyMs: Int?,
)

/**
 * Pick the best eligible alternative server using existing availability and latency data.
 * - Prefers servers with measured positive latency, lowest latency first.
 * - Falls back to untested eligible servers only when no measured reachable server exists.
 * - Excludes proven-unavailable (`n/a`) servers, `plain`/`native`, credential-prompting
 *   OpenVPN profiles, and chains with missing partners.
 * - For [FailoverFailureKind.SERVER_FAILED], excludes identical node ids across subscriptions
 *   so Arq does not immediately retry the exact same failing outbound.
 * - For [FailoverFailureKind.PROFILE_DELETED_OR_MISSING], excludes only the exact deleted
 *   `(sourceId, nodeId)` row so a live copy in another subscription stays eligible.
 */
internal fun pickFallbackCandidate(
    profile: Profile,
    failedRef: ServerRef?,
    excludedKeys: Set<String>,
    excludedNodeIds: Set<String>,
    availability: Map<String, ServerAvailability>,
    failureKind: FailoverFailureKind,
): FallbackCandidate? {
    val allNodes = profile.nodes
    val measured = mutableListOf<Triple<Int, FallbackCandidate, Int>>()
    val untested = mutableListOf<Triple<Int, FallbackCandidate, Int>>()
    var order = 0
    for (source in profile.sources) {
        val sameSourceRank = if (failedRef != null && source.id == failedRef.sourceId) 0 else 1
        for (node in source.nodes) {
            val idx = order++
            val key = pingKey(source.id, node.id)
            if (key in excludedKeys) continue
            if (failedRef != null && failedRef.sourceId == source.id && failedRef.nodeId == node.id) continue
            if (failureKind == FailoverFailureKind.SERVER_FAILED) {
                if (node.id in excludedNodeIds) continue
                if (failedRef != null && node.id == failedRef.nodeId) continue
            }
            if (!isEligibleFallbackNode(node, allNodes)) continue
            val avail = availability[key]
            if (avail?.provenUnavailable == true) continue
            val latency = avail?.medianMs?.takeIf { it > 0 }
            val candidate = FallbackCandidate(source, node, latency)
            if (latency != null) {
                measured += Triple(sameSourceRank, candidate, idx)
            } else {
                untested += Triple(sameSourceRank, candidate, idx)
            }
        }
    }
    val bestMeasured = measured.minWithOrNull(
        compareBy<Triple<Int, FallbackCandidate, Int>> { it.second.latencyMs ?: Int.MAX_VALUE }
            .thenBy { it.first }
            .thenBy { it.third }
    )
    if (bestMeasured != null) return bestMeasured.second
    val bestUntested = untested.minWithOrNull(
        compareBy<Triple<Int, FallbackCandidate, Int>> { it.first }
            .thenBy { it.third }
    )
    return bestUntested?.second
}

/**
 * Decide whether a live post-connect health check should initiate failover.
 * Healthy sessions (any valid latency) never switch even when another server is faster.
 */
internal fun shouldTriggerPostConnectFailover(
    serverLock: Boolean,
    hasNetwork: Boolean,
    canTest: Boolean,
    initialDelay: Delay?,
    confirmationDelay: Delay?,
): Boolean {
    if (serverLock || !hasNetwork || !canTest) return false
    if (initialDelay?.median?.let { it >= 0 } == true) return false
    if (confirmationDelay?.median?.let { it >= 0 } == true) return false
    return isProvenUnavailablePing(canTest = true, delay = initialDelay) &&
        isProvenUnavailablePing(canTest = true, delay = confirmationDelay)
}

/** Whether a policy edit changes anything that invalidates cached ping results. */
internal fun policyAffectsPing(old: Policy, next: Policy): Boolean =
    !old.tunnelConfigEquals(next) || !old.delayConfigEquals(next)

/**
 * Thread-safe guard bounding automatic failover attempts and allowing immediate
 * cancellation when Server lock is turned back ON or the user disconnects/switches.
 */
internal class AutoSwitchGuard(
    private val maxFailoversPerEpisode: Int = 3,
) {
    private var lockEnabled: Boolean = true
    private var generation: Long = 0L
    private var inFlight: Boolean = false
    private var failoverCount: Int = 0
    private val triedKeys = LinkedHashSet<String>()
    private val triedNodeIds = LinkedHashSet<String>()

    /**
     * Update the lock flag. Turning the lock ON increments the generation,
     * clears in-flight state, and returns true if an automatic switch was active.
     */
    @Synchronized
    fun setServerLock(enabled: Boolean): Boolean {
        val wasInFlight = inFlight
        lockEnabled = enabled
        if (enabled) {
            generation++
            inFlight = false
            return wasInFlight
        }
        return false
    }

    /** Cancel any pending/active switch and reset the episode history. */
    @Synchronized
    fun cancelAll(): Long {
        generation++
        inFlight = false
        failoverCount = 0
        triedKeys.clear()
        triedNodeIds.clear()
        return generation
    }

    /** Reset episode attempt tracking after a clean connect or 30s healthy uptime. */
    @Synchronized
    fun resetEpisode() {
        failoverCount = 0
        triedKeys.clear()
        triedNodeIds.clear()
    }

    /**
     * Begin an automatic switch step. Returns a token that must remain valid
     * across teardown, vault writes, and connect; returns null when locked
     * or when the episode failover cap is reached.
     */
    @Synchronized
    fun beginAutoSwitch(failedRef: ServerRef?, failureKind: FailoverFailureKind): Long? {
        if (lockEnabled || failoverCount >= maxFailoversPerEpisode) return null
        if (failedRef != null) {
            if (failedRef.isValid) triedKeys += pingKey(failedRef.sourceId, failedRef.nodeId)
            if (failureKind == FailoverFailureKind.SERVER_FAILED && failedRef.nodeId.isNotBlank()) {
                triedNodeIds += failedRef.nodeId
            }
        }
        failoverCount++
        inFlight = true
        return generation
    }

    /** Record another failed candidate within an already-started switch episode. */
    @Synchronized
    fun recordCandidateFailure(ref: ServerRef, failureKind: FailoverFailureKind): Boolean {
        if (lockEnabled || failoverCount >= maxFailoversPerEpisode) return false
        if (ref.isValid) triedKeys += pingKey(ref.sourceId, ref.nodeId)
        if (failureKind == FailoverFailureKind.SERVER_FAILED && ref.nodeId.isNotBlank()) {
            triedNodeIds += ref.nodeId
        }
        failoverCount++
        return true
    }

    @Synchronized
    fun finishAutoSwitch(token: Long) {
        if (generation == token) inFlight = false
    }

    @Synchronized
    fun isStillValid(token: Long): Boolean = !lockEnabled && generation == token

    @Synchronized
    fun isLocked(): Boolean = lockEnabled

    @Synchronized
    fun isInFlight(): Boolean = inFlight

    @Synchronized
    fun currentGeneration(): Long = generation

    @Synchronized
    fun excludedKeys(): Set<String> = triedKeys.toSet()

    @Synchronized
    fun excludedNodeIds(): Set<String> = triedNodeIds.toSet()
}
