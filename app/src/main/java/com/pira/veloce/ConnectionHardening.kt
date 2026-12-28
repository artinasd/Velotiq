/**
 * Pure, JVM-testable decision helpers for connection startup,
 * foreground-service retry logic, graceful LAN-sharing gating,
 * interface-handover stall recovery, and actionable error messages.
 */
package com.pira.veloce

/**
 * Whether a core-stopped event while connected should retry the exact same
 * server once per healthy episode. Independent of Server Lock because
 * retrying never switches to another server.
 */
internal fun shouldRetryCoreStop(
    running: Boolean,
    coreStopRetried: Boolean,
    failingOver: Boolean,
    uptimeMs: Long,
    stableUptimeResetMs: Long = 30_000L,
): Boolean {
    if (!running || failingOver) return false
    val alreadyRetried = if (uptimeMs >= stableUptimeResetMs) false else coreStopRetried
    return !alreadyRetried
}

/**
 * Bounded retry loop for reasserting the selected outbound after the
 * local proxy port opens, aborting promptly when [shouldContinue] turns false.
 */
internal fun retrySelectOutbound(
    maxAttempts: Int = 5,
    delayMs: Long = 150L,
    shouldContinue: () -> Boolean,
    sleep: (Long) -> Unit,
    trySelect: () -> Boolean,
): Boolean {
    val limit = maxAttempts.coerceAtLeast(1)
    for (attempt in 0 until limit) {
        if (!shouldContinue()) return false
        if (trySelect()) return true
        if (attempt + 1 < limit && shouldContinue()) {
            sleep(delayMs)
        }
    }
    return false
}

/**
 * Whether LAN sharing should start for the current network state.
 * Binding to "all" (0.0.0.0) remains valid on hotspots even when no Wi-Fi/Ethernet
 * site-local IPv4 address is reported; "lan" skips gracefully off Wi-Fi/Ethernet.
 */
internal fun shouldStartLanShare(
    shareLan: Boolean,
    lanBind: String,
    lanAddress: String?,
): Boolean {
    if (!shareLan) return false
    if (lanBind == "all") return true
    return !lanAddress.isNullOrBlank()
}

/**
 * Whether a physical interface transition should schedule a handover stall probe.
 * Only fires after the session was already confirmed reachable on a probeable node,
 * and never fires on initial interface discovery (`prevIface == null`).
 */
internal fun shouldTriggerHandoverProbe(
    running: Boolean,
    sessionReachable: Boolean,
    canProbeNode: Boolean,
    handoverRetried: Boolean,
    prevIface: String?,
    nextIface: String?,
): Boolean {
    if (!running || !sessionReachable || !canProbeNode || handoverRetried) return false
    if (nextIface.isNullOrBlank() || nextIface == "none") return false
    return prevIface != null && prevIface != nextIface
}

/**
 * Heuristic distinguishing an instant system dismissal of the VPN consent dialog
 * (typically caused by another app holding Always-on VPN) from a human Cancel tap.
 */
internal fun shouldTreatConsentAsBlockedByOtherVpn(
    resultOk: Boolean,
    elapsedMs: Long,
    otherVpnActive: Boolean,
    thresholdMs: Long = 350L,
): Boolean = !resultOk && elapsedMs in 0 until thresholdMs && otherVpnActive

/** Map low-level startup exceptions into clear, actionable user-facing messages. */
internal fun classifyConnectFailure(
    rawMessage: String?,
    otherVpnActive: Boolean,
    consentMissing: Boolean,
    hasPhysicalNetwork: Boolean,
    proxyMode: Boolean,
): String {
    val msg = rawMessage.orEmpty()
    val explicitPrefixes = listOf(
        "Proxy port",
        "LAN sharing port",
        "Aether",
        "Invalid Aether",
        "Bundled Aether",
        "Disconnect Aether",
        "The other config",
        "Chain core is not running",
        "Tor is not available",
    )
    if (explicitPrefixes.any { msg.startsWith(it) } ||
        msg == "No selected apps are installed." ||
        msg == "Could not select the locked server."
    ) {
        return msg
    }
    if (msg.contains("Core did not establish its local tunnel in time", ignoreCase = true)) {
        return "Core did not establish its local tunnel in time."
    }
    if (!proxyMode && (
            msg.contains("missing vpn permission", ignoreCase = true) ||
                msg.contains("vpn not prepared", ignoreCase = true) ||
                consentMissing
            )
    ) {
        return if (otherVpnActive) {
            "Another VPN is active. Disconnect it or check Android VPN settings."
        } else {
            "VPN permission is required. Tap Connect again to allow Arq."
        }
    }
    if (!proxyMode && !hasPhysicalNetwork) {
        return "No internet connection. Connect to Wi-Fi or mobile data and try again."
    }
    return "Could not start. Check the server, VPN permission, selected apps and DNS."
}
