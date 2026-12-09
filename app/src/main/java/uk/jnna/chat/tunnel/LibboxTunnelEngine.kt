package uk.jnna.chat.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import java.io.File
import java.net.NetworkInterface as JavaNetworkInterface
import libbox.BoxService
import libbox.InterfaceUpdateListener
import libbox.Libbox
import libbox.LocalDNSTransport
import libbox.NetworkInterface as LibboxNetworkInterface
import libbox.NetworkInterfaceIterator
import libbox.Notification
import libbox.PlatformInterface
import libbox.SetupOptions
import libbox.StringIterator
import libbox.TunOptions
import libbox.WIFIState
import uk.jnna.chat.util.DebugLog

/**
 * Tthe bridge to the embedded sing-box core (`libbox`, see NOTICE.md for the exact tag and
 * build recipe).
 *
 * What this class deliberately does **not** do is open a TUN device. The engine is started with a
 * configuration whose only inbound is a loopback SOCKS listener, so `openTun` is never called and
 * the app needs neither `VpnService` nor `BIND_VPN_SERVICE` (by design). The one platform
 * service the core genuinely needs on Android is the default-interface monitor, which is what
 * [LibboxPlatform] implements.
 *
 * Everything the engine can throw is allowed to propagate: [TunnelEngineController] turns it into a
 * readable failure and rolls the proxy back. Swallowing it here would leave a half-started core
 * behind with no way for the caller to know.
 */
class LibboxTunnelEngine(private val context: Context) : TunnelEngine {

    @Volatile
    private var service: BoxService? = null

    @Volatile
    private var platform: LibboxPlatform? = null

    override val isRunning: Boolean get() = service != null

    override fun start(config: String) {
        // The AAR ships arm64-v8a only. Checking the ABI before touching `Libbox` keeps the failure
        // a sentence the user can read instead of an UnsatisfiedLinkError from the class loader.
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            throw TunnelUnavailableException("libbox is built for arm64-v8a only")
        }
        setupOnce(context)
        val platformInterface = LibboxPlatform(context).also { platform = it }
        val started = Libbox.newService(config, platformInterface)
        try {
            started.start()
        } catch (failure: Throwable) {
            // A core that started and then failed is still holding a listener; closing it here is
            // the difference between "the tunnel did not start" and "the port is still taken".
            runCatching { started.close() }
            platformInterface.release()
            platform = null
            throw failure
        }
        service = started
    }

    override fun stop() {
        service?.let { runCatching { it.close() } }
        service = null
        platform?.release()
        platform = null
    }

    private companion object {
        @Volatile
        private var setupDone = false

        /**
         * `Libbox.setup` installs the core's global paths and can only meaningfully run once per
         * process; the second call would reset them under a running core.
         */
        @Synchronized
        private fun setupOnce(context: Context) {
            if (setupDone) return
            val base = File(context.filesDir, "libbox").apply { mkdirs() }
            val working = File(context.filesDir, "libbox-work").apply { mkdirs() }
            val temp = File(context.cacheDir, "libbox-temp").apply { mkdirs() }
            val options = SetupOptions()
            options.setBasePath(base.absolutePath)
            options.setWorkingPath(working.absolutePath)
            options.setTempPath(temp.absolutePath)
            options.setIsTVOS(false)
            // sing-box documents this as the workaround for the Android goroutine-stack bug
            // (golang/go#68760); without it a deep call chain can crash the process.
            options.setFixAndroidStack(true)
            Libbox.setup(options)
            setupDone = true
        }
    }
}

/**
 * The Android side of the core's platform interface.
 *
 * The methods that exist for a full VPN client — `openTun`, `findConnectionOwner`, notifications —
 * are not implemented because nothing in this app's configuration reaches them; they throw or
 * return "not available" rather than pretending, so a future config that does reach them fails
 * loudly instead of silently doing nothing.
 */
private class LibboxPlatform(private val context: Context) : PlatformInterface {

    private val connectivity: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun release() {
        networkCallback?.let { callback ->
            runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }

    override fun autoDetectInterfaceControl(fd: Int) = Unit

    override fun clearDNSCache() = Unit

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = release()

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): Int = throw UnsupportedOperationException("connection owner lookup is not available")

    override fun getInterfaces(): NetworkInterfaceIterator = InterfaceList(readInterfaces())

    override fun includeAllNetworks(): Boolean = false

    /** No local DNS transport: the configuration this app generates has no `dns` block. */
    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun openTun(options: TunOptions): Int =
        throw UnsupportedOperationException("this app never opens a TUN device")

    override fun packageNameByUid(uid: Int): String = ""

    override fun readWIFIState(): WIFIState? = null

    override fun sendNotification(notification: Notification) = Unit

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        val manager = connectivity ?: throw IllegalStateException("ConnectivityManager unavailable")
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = publish(network, listener)

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                publish(network, listener)

            override fun onLost(network: Network) {
                // -1 is the core's "no default interface" signal.
                listener.updateDefaultInterface("", -1, false, false)
            }
        }
        networkCallback = callback
        manager.registerDefaultNetworkCallback(callback)
        manager.activeNetwork?.let { publish(it, listener) }
    }

    override fun systemCertificates(): StringIterator = StringList(emptyList())

    override fun uidByPackageName(packageName: String): Int = -1

    override fun underNetworkExtension(): Boolean = false

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = false

    override fun useProcFS(): Boolean = false

    override fun writeLog(message: String) {
        DebugLog.d("TunnelEngine", message)
    }

    private fun publish(network: Network, listener: InterfaceUpdateListener) {
        val manager = connectivity ?: return
        val interfaceName = manager.getLinkProperties(network)?.interfaceName ?: return
        val index = runCatching { JavaNetworkInterface.getByName(interfaceName)?.index ?: -1 }
            .getOrDefault(-1)
        if (index <= 0) return
        val capabilities = manager.getNetworkCapabilities(network)
        val metered = capabilities == null ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        listener.updateDefaultInterface(interfaceName, index, metered, false)
    }

    /**
     * The device's interfaces, in the shape the core expects.
     *
     * Addresses are CIDR prefixes, not bare addresses — the core parses them with
     * `netip.MustParsePrefix`, which panics on anything else. That includes the `%wlan0` scope
     * suffix Java puts on link-local IPv6 addresses, which is stripped here for the same reason.
     */
    private fun readInterfaces(): List<LibboxNetworkInterface> =
        runCatching { JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .map { candidate ->
                val item = LibboxNetworkInterface()
                item.setIndex(candidate.index)
                item.setMTU(runCatching { candidate.mtu }.getOrDefault(0))
                item.setName(candidate.name)
                item.setAddresses(
                    StringList(
                        candidate.interfaceAddresses.mapNotNull { address ->
                            val host = address.address?.hostAddress ?: return@mapNotNull null
                            "${host.substringBefore('%')}/${address.networkPrefixLength}"
                        },
                    ),
                )
                item.setFlags(linkFlags(candidate))
                // 3 = InterfaceTypeOther; the core only uses the type for Wi-Fi-specific rules,
                // which this app's configuration never emits.
                item.setType(3)
                item.setDNSServer(StringList(emptyList()))
                item.setMetered(false)
                item
            }

    /** Linux `ifreq` flags, which is what the core's `linkFlags` decodes. */
    private fun linkFlags(candidate: JavaNetworkInterface): Int {
        var flags = 0
        if (candidate.isUp) flags = flags or 0x1 or 0x40
        if (candidate.isLoopback) flags = flags or 0x8
        if (candidate.isPointToPoint) flags = flags or 0x10
        if (candidate.supportsMulticast()) flags = flags or 0x1000
        return flags
    }
}

private class StringList(private val values: List<String>) : StringIterator {
    private var cursor = 0
    override fun hasNext(): Boolean = cursor < values.size
    override fun len(): Int = values.size
    override fun next(): String = values[cursor++]
}

private class InterfaceList(private val values: List<LibboxNetworkInterface>) : NetworkInterfaceIterator {
    private var cursor = 0
    override fun hasNext(): Boolean = cursor < values.size
    override fun next(): LibboxNetworkInterface = values[cursor++]
}
