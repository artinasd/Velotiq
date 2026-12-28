/**
 * Platform interface for the Hiddify (x-ray, sing-box) core, adapted
 * from hiddify-app (GPL-3.0): network monitoring, local DNS and
 * the callbacks the core makes into Android.
 */
package com.pira.veloce

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.CancellationSignal
import android.os.Process
import android.system.ErrnoException
import android.system.OsConstants
import com.hiddify.core.AutoRedirectHandlerRef
import com.hiddify.core.AutoRedirectSession
import com.hiddify.core.BridgeOptions
import com.hiddify.core.BridgeSession
import com.hiddify.core.ConnectionOwner
import com.hiddify.core.InterfaceTypeCellular
import com.hiddify.core.InterfaceTypeEthernet
import com.hiddify.core.InterfaceTypeOther
import com.hiddify.core.InterfaceTypeWIFI
import com.hiddify.core.InterfaceUpdateListenerRef
import com.hiddify.core.LocalDNSExchangeResult
import com.hiddify.core.LocalDNSLookupResult
import com.hiddify.core.LocalDNSTransport
import com.hiddify.core.NeighborUpdateListenerRef
import com.hiddify.core.PlatformInterface
import com.hiddify.core.PlatformUser
import com.hiddify.core.ShellSession
import com.hiddify.core.WIFIState
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.UnknownHostException
import java.security.KeyStore
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import com.hiddify.core.NetworkInterface as CoreNetworkInterface

/** Tracks the default network for the core. */
object NetMonitor {
    @Volatile var defaultNetwork: Network? = null
        private set
    @Volatile var onInterfaceChanged: ((prevIface: String?, nextIface: String?) -> Unit)? = null
    private var listener: InterfaceUpdateListenerRef? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var manager: ConnectivityManager? = null
    private var appContext: Context? = null
    private var lastInterface: InterfaceSnapshot? = null
    private var lastLoggedInterface: String? = null
    private data class InterfaceSnapshot(val name: String, val index: Int, val metered: Boolean)
    private val handler by lazy {
        android.os.Handler(android.os.HandlerThread("VeloceNetwork").apply { start() }.looper)
    }

    private fun physical(cm: ConnectivityManager, network: Network?): Boolean {
        val caps = network?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    // Some MIUI/HyperOS versions briefly report the just-created VPN as
    // activeNetwork. Never use that network for protected sockets or bootstrap DNS.
    private fun choose(cm: ConnectivityManager, preferred: Network? = null, lost: Network? = null): Network? {
        val active = cm.activeNetwork
        if (active != lost && physical(cm, active)) return active
        if (preferred != lost && physical(cm, preferred)) return preferred
        if (defaultNetwork != lost && physical(cm, defaultNetwork)) return defaultNetwork
        return cm.allNetworks.filter { it != lost && physical(cm, it) }
            .maxByOrNull {
                val caps = cm.getNetworkCapabilities(it)
                (if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) 4 else 0) +
                    (if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) 2 else 0)
            }
    }

    @Synchronized
    fun start(c: Context) {
        if (callback != null) return
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return
        manager = cm
        appContext = c.applicationContext
        defaultNetwork = choose(cm)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed(this, network)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                changed(this, network)
            override fun onLinkPropertiesChanged(network: Network, properties: android.net.LinkProperties) =
                changed(this, network)
            override fun onLost(network: Network) = changed(this, lost = network)
        }
        callback = cb
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            when {
                Build.VERSION.SDK_INT >= 31 -> cm.registerBestMatchingNetworkCallback(request, cb, handler)
                Build.VERSION.SDK_INT >= 26 -> cm.registerNetworkCallback(request, cb, handler)
                else -> cm.registerNetworkCallback(request, cb)
            }
        }.onFailure {
            // Permit a future registration retry, and retain the current physical network.
            callback = null
        }
    }

    @Synchronized
    private fun changed(source: ConnectivityManager.NetworkCallback, preferred: Network? = null, lost: Network? = null) {
        if (callback !== source) return
        val cm = manager ?: return
        val previous = defaultNetwork
        defaultNetwork = choose(cm, preferred, lost)
        val context = appContext
        if (context != null && lost != null && lost == previous && Tunnel.live.value.phase != Phase.OFF) {
            ConnectionLog.recordEvent(context, "NET_LOST", "prevIface=" + (lastLoggedInterface ?: "none"))
        }
        schedulePush()
    }

    @Synchronized
    fun currentNetwork(): Network? {
        val cm = manager ?: return null
        if (!physical(cm, defaultNetwork)) defaultNetwork = choose(cm)
        return defaultNetwork
    }

    @Synchronized
    fun hasPhysicalNetwork(c: Context): Boolean {
        val cm = manager ?: c.getSystemService(ConnectivityManager::class.java) ?: return false
        return physical(cm, defaultNetwork) || choose(cm) != null
    }

    @Synchronized
    fun setListener(c: Context, value: InterfaceUpdateListenerRef?) {
        val previous = listener
        listener = value
        lastInterface = null
        if (previous !== value) runCatching { previous?.close() }
        schedulePush()
    }

    @Synchronized
    fun clearListener(value: InterfaceUpdateListenerRef?) {
        if (listener !== value) return
        listener = null
        lastInterface = null
        runCatching { value?.close() }
    }

    private val pushTask = Runnable { push() }

    // Coalesce bursts of link/capability callbacks and do not sleep in
    // the Android connectivity callback (or call native code under it).
    private fun schedulePush() {
        handler.removeCallbacks(pushTask)
        handler.post(pushTask)
    }

    private fun push() {
        var callbackToNotify: Pair<String?, String?>? = null
        synchronized(this) {
            val target = listener ?: return
            val cm = manager ?: return
            val network = defaultNetwork
            val snapshot = if (network == null) InterfaceSnapshot("", -1, false) else {
                val name = cm.getLinkProperties(network)?.interfaceName ?: return
                val index = runCatching { NetworkInterface.getByName(name)?.index }.getOrNull()
                if (index == null) {
                    handler.postDelayed(pushTask, 150)
                    return
                }
                val caps = cm.getNetworkCapabilities(network)
                InterfaceSnapshot(name, index,
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false)
            }
            val iface = snapshot.name.ifEmpty { "none" }
            val context = appContext
            if (context != null && Tunnel.live.value.phase != Phase.OFF && lastLoggedInterface != iface) {
                val prev = lastLoggedInterface
                lastLoggedInterface = iface
                ConnectionLog.recordEvent(context, "NET_CHANGED", "iface=$iface", includeSnapshot = iface != "none")
                callbackToNotify = prev to iface.takeIf { it != "none" }
            }
            if (snapshot != lastInterface) {
                runCatching {
                    target.updateDefaultInterface(snapshot.name, snapshot.index, snapshot.metered, false)
                    lastInterface = snapshot
                }
            }
        }
        callbackToNotify?.let { (prev, next) ->
            runCatching { onInterfaceChanged?.invoke(prev, next) }
        }
    }

    @Synchronized
    fun stop(c: Context) {
        val cm = manager
        callback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
        callback = null
        defaultNetwork = null
        manager = null
        appContext = null
        lastLoggedInterface = null
        handler.removeCallbacks(pushTask)
        clearListener(listener)
    }
}

/** Resolves DNS through Android for the core. */
object LocalResolver : LocalDNSTransport {
    override fun raw(): Boolean = Build.VERSION.SDK_INT >= 29

    override suspend fun exchange(message: ByteArray): LocalDNSExchangeResult {
        check(Build.VERSION.SDK_INT >= 29) { "raw DNS exchange needs Android 10" }
        val network = NetMonitor.currentNetwork() ?: error("no physical network")
        return query(
            onAnswer = { answer: ByteArray, rcode -> LocalDNSExchangeResult(answer, rcode, 0) },
            onErrno = { errno -> LocalDNSExchangeResult(ByteArray(0), 0, errno) },
        ) { signal, callback ->
            DnsResolver.getInstance()
                .rawQuery(
                    network,
                    message,
                    0,
                    Dispatchers.IO.asExecutor(),
                    signal,
                    callback,
                )
        }
    }

    override suspend fun lookup(network: String, domain: String): LocalDNSLookupResult {
        val net = NetMonitor.currentNetwork() ?: error("no physical network")
        if (Build.VERSION.SDK_INT < 29) {
            val answer =
                try {
                    net.getAllByName(domain)
                } catch (_: UnknownHostException) {
                    return LocalDNSLookupResult(emptyList(), 3, 0)
                }
            val filtered = answer.filter {
                when {
                    network.endsWith("4") -> it is java.net.Inet4Address
                    network.endsWith("6") -> it is Inet6Address
                    else -> true
                }
            }
            return LocalDNSLookupResult(filtered.mapNotNull { it.hostAddress }, 0, 0)
        }
        val type =
            when {
                network.endsWith("4") -> DnsResolver.TYPE_A
                network.endsWith("6") -> DnsResolver.TYPE_AAAA
                else -> null
            }
        return query(
            onAnswer = { answer: Collection<InetAddress>, rcode ->
                LocalDNSLookupResult(answer.mapNotNull { it.hostAddress }, rcode, 0)
            },
            onErrno = { errno -> LocalDNSLookupResult(emptyList(), 0, errno) },
        ) { signal, callback ->
            if (type != null)
                DnsResolver.getInstance()
                    .query(
                        net,
                        domain,
                        type,
                        0,
                        Dispatchers.IO.asExecutor(),
                        signal,
                        callback,
                    )
            else
                DnsResolver.getInstance()
                    .query(
                        net,
                        domain,
                        0,
                        Dispatchers.IO.asExecutor(),
                        signal,
                        callback,
                    )
        }
    }

    private suspend fun <T : Any, R> query(
        onAnswer: (T, Int) -> R,
        onErrno: (Int) -> R,
        start: (CancellationSignal, DnsResolver.Callback<T>) -> Unit,
    ): R = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        start(signal, callback(continuation, onAnswer, onErrno))
    }

    private fun <T : Any, R> callback(
        continuation: CancellableContinuation<R>,
        onAnswer: (T, Int) -> R,
        onErrno: (Int) -> R,
    ) =
        object : DnsResolver.Callback<T> {
            override fun onAnswer(answer: T, rcode: Int) {
                if (continuation.isActive) continuation.resume(onAnswer(answer, rcode))
            }

            override fun onError(error: DnsResolver.DnsException) {
                if (!continuation.isActive) return
                val cause = error.cause
                if (cause is ErrnoException) continuation.resume(onErrno(cause.errno))
                else continuation.resumeWithException(error)
            }
        }
}

/** Callbacks the core needs from Android (see TunnelService). */
interface CorePlatform : PlatformInterface {
    val appContext: Context

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val uid =
            if (Build.VERSION.SDK_INT >= 29 && cm != null)
                cm.getConnectionOwnerUid(
                    ipProtocol,
                    InetSocketAddress(sourceAddress, sourcePort),
                    InetSocketAddress(destinationAddress, destinationPort),
                )
            else Process.INVALID_UID
        val packages =
            if (uid != Process.INVALID_UID)
                appContext.packageManager.getPackagesForUid(uid)?.toList().orEmpty()
            else emptyList()
        return ConnectionOwner(uid, packages.firstOrNull() ?: "", "", emptyList(), packages)
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        NetMonitor.start(appContext)
        NetMonitor.setListener(appContext, listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) {
        NetMonitor.clearListener(listener)
    }

    override fun getInterfaces(): List<CoreNetworkInterface> {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val ifaces = NetworkInterface.getNetworkInterfaces().toList()
        return cm.allNetworks.mapNotNull { network ->
            val lp = cm.getLinkProperties(network) ?: return@mapNotNull null
            val caps = cm.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return@mapNotNull null
            val name = lp.interfaceName ?: return@mapNotNull null
            val iface = ifaces.find { it.name == name } ?: return@mapNotNull null
            val type =
                when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                        InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                        InterfaceTypeEthernet
                    else -> InterfaceTypeOther
                }
            var flags = 0
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            if (iface.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
            if (iface.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
            if (iface.supportsMulticast()) flags = flags or OsConstants.IFF_MULTICAST
            CoreNetworkInterface(
                index = iface.index,
                mtu = runCatching { iface.mtu }.getOrDefault(0),
                name = name,
                addresses =
                    iface.interfaceAddresses.map {
                        val host =
                            if (it.address is Inet6Address)
                                Inet6Address.getByAddress(it.address.address).hostAddress
                            else it.address.hostAddress
                        "$host/${it.networkPrefixLength}"
                    },
                flags = flags,
                type = type,
                dnsServer = lp.dnsServers.mapNotNull { it.hostAddress },
                dnsSearchDomain = emptyList(),
                gateway = emptyList(),
                metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            )
        }
    }

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun clearDNSCache() {}

    override fun readWIFIState(): WIFIState = WIFIState("", "")

    override fun localDNSTransport(): LocalDNSTransport = LocalResolver

    @OptIn(ExperimentalEncodingApi::class)
    override fun systemCertificates(): List<String> =
        runCatching {
                val store = KeyStore.getInstance("AndroidCAStore")
                store.load(null, null)
                store.aliases().toList().mapNotNull { alias ->
                    store.getCertificate(alias)?.let {
                        "-----BEGIN CERTIFICATE-----\n" +
                            Base64.encode(it.encoded) +
                            "\n-----END CERTIFICATE-----"
                    }
                }
            }
            .getOrDefault(emptyList())

    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        listener?.close()
    }

    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) {
        listener?.close()
    }

    override fun registerMyInterface(name: String) {}

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() {
        error("platform shell not supported")
    }

    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession? = error("platform shell not supported")

    override fun lookupUser(username: String): PlatformUser =
        error("platform shell not supported")

    override fun lookupSFTPServer(): String = error("not supported")

    override fun readSystemSSHHostKey(): String = error("not supported")

    override fun tailscaleHostname(): String =
        android.provider.Settings.Global.getString(
            appContext.contentResolver,
            android.provider.Settings.Global.DEVICE_NAME,
        )?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: BridgeOptions): BridgeSession? =
        error("platform bridge not supported")

    override fun usePlatformAutoRedirect(): Boolean = false

    override fun createAutoRedirect(
        options: ByteArray,
        handler: AutoRedirectHandlerRef?,
    ): AutoRedirectSession? {
        handler?.close()
        error("platform auto redirect not supported")
    }
}
