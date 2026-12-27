package com.pira.veloce

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.os.Process
import java.net.InetAddress

internal data class VpnPrefix(val address: InetAddress, val length: Int)

/** Match the Android network created for this TUN, even though Arq's UID bypasses it. */
internal class VpnRouting(
    private val addresses: Set<VpnPrefix>,
    private val routes: Set<VpnPrefix>,
    private val previousInterfaces: Map<Network, String?>,
) {
    @Suppress("DEPRECATION")
    fun findNetwork(manager: ConnectivityManager, established: Network? = null): Network? {
        val candidates = if (established == null) manager.allNetworks.asIterable() else listOf(established)
        return candidates.firstOrNull { network ->
            val caps = manager.getNetworkCapabilities(network) ?: return@firstOrNull false
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@firstOrNull false
            if (Build.VERSION.SDK_INT >= 31 && caps.ownerUid != Process.myUid()) return@firstOrNull false
            val link = manager.getLinkProperties(network) ?: return@firstOrNull false
            val name = link.interfaceName
            if (name.isNullOrEmpty() || previousInterfaces[network] == name) return@firstOrNull false
            matches(
                addresses = link.linkAddresses.map { VpnPrefix(it.address, it.prefixLength) },
                routes = link.routes
                    .filter { Build.VERSION.SDK_INT < 33 || it.type == RouteInfo.RTN_UNICAST }
                    .map { VpnPrefix(it.destination.address, it.destination.prefixLength) },
            )
        }
    }

    internal fun matches(addresses: Collection<VpnPrefix>, routes: Collection<VpnPrefix>): Boolean =
        this.addresses.isNotEmpty() && this.routes.isNotEmpty() &&
            addresses.toSet().containsAll(this.addresses) && routes.toSet().containsAll(this.routes)
}
