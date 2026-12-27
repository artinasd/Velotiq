package com.pira.veloce

import java.net.URI
import org.json.JSONObject

/** Addresses passed to the pinned Hiddify 6.2.1 builder, without a network lookup. */
internal object DnsSettings {
    fun address(input: String): String {
        val value = input.trim()
        require(value.isNotEmpty() && value.none(Char::isWhitespace)) { "DNS address required" }
        if (value == "local") return value
        val normalized = when {
            "://" in value -> value
            value.startsWith("[") -> "udp://$value"
            value.count { it == ':' } > 1 -> "udp://[$value]"
            else -> "udp://$value"
        }
        val uri = URI(normalized)
        require(uri.scheme in setOf("udp", "tcp", "tls", "https", "quic", "h3") &&
            !uri.host.isNullOrBlank() && uri.userInfo == null &&
            (uri.port == -1 || uri.port in 1..65535)
        ) { "Invalid DNS resolver address" }
        return normalized
    }

    // Hiddify's direct group is used for infrastructure resolution and
    // direct routing rules. Remote DNS stays on the proxy, not the ISP.
    fun directAddress(policy: Policy): String =
        address(if (policy.dnsDirect) policy.dns else policy.bootstrap)

    fun inspect(config: JSONObject, policy: Policy): List<String> {
        val issues = mutableListOf<String>()
        val dns = config.optJSONObject("dns")
        val servers = dns?.optJSONArray("servers")
        val rules = dns?.optJSONArray("rules")
        val nativeServers = (0 until (servers?.length() ?: 0)).mapNotNull { servers?.optJSONObject(it) }
        val direct = nativeServers.firstOrNull { it.optString("tag") == "dns-direct" }
        if (direct == null) issues.add("Native DNS configuration is missing the direct resolver.")
        else if (direct.optString("detour").let { it.isNotBlank() && it !in setOf("direct", "direct-fragment", "direct §hide§", "direct-fragment §hide§") })
            issues.add("Native direct resolver has a non-direct detour.")
        if (nativeServers.none { it.optString("tag") == "dns-direct-group" })
            issues.add("Native DNS configuration is missing the direct DNS group.")
        if (config.optJSONObject("route")?.optJSONObject("default_domain_resolver")?.optString("server") != "dns-direct-group")
            issues.add("Native infrastructure resolver is not the direct DNS group.")
        if (nativeServers.none { it.optString("tag") == "dns-remote-group" })
            issues.add("Native DNS configuration is missing the remote DNS group.")
        val fake = nativeServers.firstOrNull { it.optString("tag") == "dns-fake" }
        if (policy.fakeDns && policy.serviceMode == "vpn") {
            if (fake?.optString("type") != "fakeip")
                issues.add("Native FakeDNS server is missing.")
            else if (fake?.optString("inet4_range") != "198.18.0.0/15" ||
                fake?.optString("inet6_range") != "fc00::/18")
                issues.add("Native FakeDNS virtual address ranges differ from Hiddify defaults.")
            if ((0 until (rules?.length() ?: 0)).none {
                rules?.optJSONObject(it)?.optString("server") == "dns-fake"
            }) issues.add("Native FakeDNS routing rule is missing.")
            if (config.optJSONObject("experimental")?.optJSONObject("cache_file")?.optBoolean("store_fakeip") != true)
                issues.add("Native FakeDNS persistent mapping cache is not enabled.")
        } else if (fake != null) issues.add("Native FakeDNS is active despite the policy setting.")
        if (policy.serviceMode == "vpn") {
            val routeRules = config.optJSONObject("route")?.optJSONArray("rules")
            if ((0 until (routeRules?.length() ?: 0)).none {
                routeRules?.optJSONObject(it)?.optString("action") == "hijack-dns"
            }) issues.add("Native VPN DNS hijack rule is missing.")
        }
        return issues
    }
}
