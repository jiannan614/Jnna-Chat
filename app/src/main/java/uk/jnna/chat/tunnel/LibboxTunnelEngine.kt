package uk.jnna.chat.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.net.NetworkInterface as JavaNetworkInterface
import libbox.BridgeOptions
import libbox.BridgeSession
import libbox.CommandClient
import libbox.CommandClientHandler
import libbox.CommandClientOptions
import libbox.CommandServer
import libbox.CommandServerHandler
import libbox.ConnectionEvents
import libbox.ConnectionOwner
import libbox.InterfaceUpdateListener
import libbox.Libbox
import libbox.LocalDNSTransport
import libbox.LogIterator
import libbox.NetworkInterface as LibboxNetworkInterface
import libbox.NetworkInterfaceIterator
import libbox.Notification
import libbox.OutboundGroupItemIterator
import libbox.OutboundGroupIterator
import libbox.OverrideOptions
import libbox.PlatformInterface
import libbox.PlatformUser
import libbox.SetupOptions
import libbox.ShellSession
import libbox.StatusMessage
import libbox.StringIterator
import libbox.SystemProxyStatus
import libbox.TunOptions
import libbox.WIFIState
import uk.jnna.chat.util.CrashReporter
import uk.jnna.chat.util.DebugLog

/**
 * T-E3: the bridge to the embedded sing-box core (`libbox`, see NOTICE.md for the exact tag and
 * build recipe).
 *
 * What this class deliberately does **not** do is open a TUN device. The engine is started with a
 * configuration whose only inbound is a loopback SOCKS listener, so `openTun` is never called and
 * the app needs neither `VpnService` nor `BIND_VPN_SERVICE` (决定 Z, §10.6 R3). The one platform
 * service the core genuinely needs on Android is the default-interface monitor, which is what
 * [LibboxPlatform] implements.
 *
 * **46: libbox 1.14 no longer has an in-process box object.** 1.12 exposed `Libbox.newService()`
 * returning a `BoxService` the caller started and closed; 1.14 removed both and runs the box behind
 * a local gRPC "command server" (`Libbox.newCommandServer` + `startOrReloadService`), with state and
 * log lines read back through a `CommandClient` attached to the same loopback port. That is why
 * starting the engine here is two objects instead of one, and why the log buffer is now fed from
 * [LogHandler] rather than from `PlatformInterface.writeLog`, which no longer exists.
 *
 * Everything the engine can throw is allowed to propagate: [TunnelEngineController] turns it into a
 * readable failure and rolls the proxy back. Swallowing it here would leave a half-started core
 * behind with no way for the caller to know.
 */
class LibboxTunnelEngine(private val context: Context) : TunnelEngine {

    @Volatile
    private var server: CommandServer? = null

    @Volatile
    private var client: CommandClient? = null

    @Volatile
    private var platform: LibboxPlatform? = null

    override val isRunning: Boolean get() = server != null

    override fun start(config: String) {
        // 47: every step below is journalled to disk *before* it runs, and the crash reporter keeps a
        // breadcrumb in the same order. A native abort takes the whole process with it, so the last
        // line on disk is the only thing that can say how far the start got — that was the missing
        // half of the 46 report ("crashes on the first dial, diagnostics show nothing").
        val filesDir = context.filesDir
        TunnelCrashEvidence.begin(filesDir, "engine start requested")
        CrashReporter.note("tunnel:start")
        // The AAR ships arm64-v8a only. Checking the ABI before touching `Libbox` keeps the failure
        // a sentence the user can read instead of an UnsatisfiedLinkError from the class loader.
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            TunnelCrashEvidence.stage(filesDir, "abi unsupported")
            throw TunnelUnavailableException("libbox is built for arm64-v8a only")
        }
        TunnelCrashEvidence.stage(filesDir, "abi ok, libbox.setup")
        CrashReporter.note("tunnel:setup")
        setupOnce(context)
        TunnelCrashEvidence.stage(filesDir, "setup done, platform interface")
        CrashReporter.note("tunnel:platform")
        val platformInterface = LibboxPlatform(context).also { platform = it }
        val started = try {
            startServer(config, platformInterface)
        } catch (failure: Throwable) {
            TunnelCrashEvidence.stage(filesDir, "start failed: ${failure.javaClass.simpleName}")
            platformInterface.release()
            platform = null
            throw failure
        }
        server = started
        TunnelCrashEvidence.running(filesDir, "service started")
        CrashReporter.note("tunnel:running")
    }

    override fun stop() {
        TunnelCrashEvidence.stage(context.filesDir, "stop requested")
        client?.let { runCatching { it.disconnect() } }
        client = null
        server?.let { commandServer ->
            runCatching { commandServer.closeService() }
            runCatching { commandServer.close() }
        }
        server = null
        platform?.release()
        platform = null
        TunnelCrashEvidence.stop(context.filesDir, clean = true)
    }

    /**
     * Starts the command server and hands it the configuration.
     *
     * Retried exactly once, and only for the one failure that deserves it: the port reserved during
     * `Libbox.setup` can be taken by another process between the reservation and the actual listen.
     * Re-reserving through [Libbox.reloadSetupOptions] reuses the same process-wide setup instead of
     * calling `Libbox.setup` a second time, which would reset paths under a running core.
     */
    private fun startServer(config: String, platformInterface: LibboxPlatform): CommandServer {
        var retried = false
        while (true) {
            TunnelCrashEvidence.stage(context.filesDir, "newCommandServer")
            val commandServer = Libbox.newCommandServer(ServerHandler, platformInterface)
            try {
                TunnelCrashEvidence.stage(context.filesDir, "commandServer.start")
                commandServer.start()
                TunnelLogBuffer.record("engine: libbox ${Libbox.version()} on port ${commandPort()}")
                // Attached *before* the service starts, so a start that fails still leaves the core's
                // own reason ("reality verification failed", a dial error, a rejected option) in the
                // exported diagnostics instead of only the wrapper's exception text.
                TunnelCrashEvidence.stage(context.filesDir, "attach log stream")
                client = attachLogStream()
                // The override block only carries VPN-service options (auto-redirect, per-package
                // routing). This app has no VPN service, so every field keeps its neutral default.
                TunnelCrashEvidence.stage(context.filesDir, "startOrReloadService")
                commandServer.startOrReloadService(config, OverrideOptions())
                TunnelCrashEvidence.stage(context.filesDir, "service started")
                return commandServer
            } catch (failure: Throwable) {
                client?.let { runCatching { it.disconnect() } }
                client = null
                runCatching { commandServer.closeService() }
                runCatching { commandServer.close() }
                if (!retried && isListenFailure(failure)) {
                    retried = true
                    TunnelLogBuffer.record("engine: command port busy, reserving another one")
                    reserveCommandPort(republish = true)
                    continue
                }
                throw failure
            }
        }
    }

    private fun isListenFailure(failure: Throwable): Boolean {
        val text = generateSequence(failure) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return "listen command server" in text || "address already in use" in text
    }

    /**
     * Attaches the read-only log stream used by the tunnel log buffer and by "复制诊断信息".
     *
     * A client that cannot attach is not fatal — the tunnel itself is already running — but it is
     * recorded, because a diagnostics export without engine lines is much harder to act on and the
     * user should be able to see why it is short.
     */
    private fun attachLogStream(): CommandClient? {
        return runCatching {
            val options = CommandClientOptions()
            // 0 = log stream (`CommandLog` in sing-box's experimental/libbox/command.go); this is the
            // only subscription this app needs, so no status/group/connection streams are requested.
            options.addCommand(COMMAND_LOG)
            val attached = Libbox.newCommandClient(LogHandler, options)
            attached.connect()
            attached
        }.onFailure { failure ->
            TunnelLogBuffer.record("engine: log stream unavailable (${failure.message})")
        }.getOrNull()
    }

    private object ServerHandler : CommandServerHandler {

        /** No VPN service, so there is no system-wide proxy to report or toggle. */
        override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().also {
            it.setAvailable(false)
            it.setEnabled(false)
        }

        override fun setSystemProxyEnabled(enabled: Boolean) = Unit

        /** The core asks the platform to restart only in a VPN service; nothing to do here. */
        override fun serviceReload() {
            TunnelLogBuffer.record("platform: service reload requested by the core")
        }

        override fun serviceStop() {
            TunnelLogBuffer.record("platform: service stop requested by the core")
        }

        override fun triggerNativeCrash() = Unit

        /** 47: `-1` (no agent) instead of a throw — a JNI-boundary throw aborts the process. */
        override fun connectSSHAgent(): Int = -1

        override fun writeDebugMessage(message: String) = record(message)
    }

    /**
     * The core's log lines, as a `CommandClientHandler`.
     *
     * Only [writeLogs] carries information this app uses; the status/group/connection callbacks are
     * never requested (see [attachLogStream]) and would not be invoked anyway.
     */
    private object LogHandler : CommandClientHandler {

        override fun writeLogs(messageList: LogIterator) {
            while (messageList.hasNext()) {
                record(messageList.next().message)
            }
        }

        override fun connected() = Unit

        override fun disconnected(message: String) {
            TunnelLogBuffer.record("engine: log stream closed (${message.ifBlank { "no reason given" }})")
        }

        override fun setDefaultLogLevel(level: Int) = Unit

        override fun clearLogs() = Unit

        override fun writeStatus(message: StatusMessage) = Unit

        override fun writeGroups(message: OutboundGroupIterator) = Unit

        override fun writeOutbounds(message: OutboundGroupItemIterator) = Unit

        override fun initializeClashMode(modeList: StringIterator, currentMode: String) = Unit

        override fun updateClashMode(newMode: String) = Unit

        override fun writeConnectionEvents(events: ConnectionEvents) = Unit
    }

    private companion object {

        /** `CommandLog` in sing-box's `experimental/libbox/command.go`. */
        private const val COMMAND_LOG = 0

        private const val SECRET_BYTES = 16

        @Volatile
        private var setupDone = false

        @Volatile
        private var commandServerPort = 0

        /**
         * `Libbox.setup` installs the core's global paths and can only meaningfully run once per
         * process; the second call would reset them under a running core.
         *
         * **46/47: the command server listens on a reserved loopback TCP port, not the default unix
         * socket.** With `commandServerListenPort == 0` the core listens on
         * `<basePath>/command.sock`, and the log client then has to reach it through a filesystem
         * path inside the app's own storage — an extra path dependency (`connect()` would fail with
         * `connection refused`/`ENOENT` if the directory moved or the socket was recreated by a
         * reload) for no benefit. A reserved loopback port is explicit, and `dialWithRetry` in the
         * 1.14 client speaks TCP without a single filesystem assumption. The secret is what keeps a
         * stray local process from driving the core through that port.
         *
         * (46 documented this as a `chown`-to-unset-uid EPERM story. That was wrong: `setup.go`
         * takes `sUserID = os.Getuid()`, i.e. this app's own uid, so no ownership change can fail.
         * The port is a design choice, not a workaround.)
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
            // sing-box documents this as the workaround for the Android goroutine-stack bug
            // (golang/go#68760); without it a deep call chain can crash the process.
            options.setFixAndroidStack(true)
            options.setCommandServerListenPort(reserveCommandPort(republish = false))
            options.setCommandServerSecret(randomSecret())
            Libbox.setup(options)
            setupDone = true
        }

        /**
         * Reserves a loopback port for the command server.
         *
         * A `ServerSocket` bound to port 0 is the only portable way to have the kernel pick a free
         * port; it is closed immediately, so the reservation is best-effort and the caller retries
         * once if the core loses the race.
         */
        @Synchronized
        private fun reserveCommandPort(republish: Boolean): Int {
            val port = runCatching {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            }.getOrElse { 0 }
            commandServerPort = port
            if (republish) {
                val options = SetupOptions()
                options.setCommandServerListenPort(port)
                options.setCommandServerSecret(commandServerSecret)
                Libbox.reloadSetupOptions(options)
            }
            return port
        }

        @Volatile
        private var commandServerSecret: String = ""

        private fun randomSecret(): String {
            val bytes = ByteArray(SECRET_BYTES)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }.also { commandServerSecret = it }
        }

        private fun commandPort(): Int = commandServerPort

        private fun record(message: String) {
            // Both sinks on purpose: the ring buffer is what a release build can still export
            // (2026-12-11), while DebugLog keeps the developer-facing stream unchanged.
            TunnelLogBuffer.record(message)
            DebugLog.d("TunnelEngine", message)
        }
    }
}

/**
 * The Android side of the core's platform interface.
 *
 * The methods that exist for a full VPN client — `openTun`, connection-owner attribution,
 * notifications, bridge, shell — are not implemented because nothing in this app's configuration
 * reaches them: the generated configuration has one loopback SOCKS inbound and no `process_name`
 * rule, no bridge, no tailscale and no shell. Each one says in its own comment which configuration
 * would make it reachable.
 *
 * **46 inventory.** The 1.14 interface grew by fifteen methods (bridge, shell, SFTP, neighbour
 * monitor, tailscale host name, app-store detection) and lost five 1.12 ones (`writeLog`,
 * `useProcFS`, `packageNameByUid`, `uidByPackageName`, `systemCertificates`). Every one of the
 * fifteen is answered below with either a real implementation or a documented degradation; none is
 * left to a default that would make the core believe a feature is present.
 *
 * **47 policy: an unreachable callback answers, it never throws and never returns null.** The
 * 1.14 core dereferences several of these results directly (`service.go` reads
 * `platformUser.Username`, `result.UserId`, `[]byte(hostKey)`…), and a Kotlin exception thrown
 * inside a JNI callback has no `error` slot to become a Go error on most of these signatures — in
 * both cases the failure is a Go panic, and a Go panic is a silent process abort with no Java stack
 * and no log line. "Not supported" is therefore said with an inert object, `""`, `-1`, or an empty
 * iterator, which the core reads as "absent" instead of dying.
 *
 * **No VPN permission (44).** This app opens a loopback SOCKS listener, never a TUN device, so no
 * socket ever needs `VpnService.protect`: outbound sockets already follow the system's default
 * route. The two platform methods that decide whether the core believes that are the pair
 * `usePlatformAutoDetectInterfaceControl()` / `autoDetectInterfaceControl(fd)`; see their comments.
 */
private class LibboxPlatform(private val context: Context) : PlatformInterface {

    private val connectivity: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** The last interface handed to the core, so a repeat callback does not re-trigger a reset. */
    @Volatile
    private var lastPublished: String? = null

    fun release() {
        networkCallback?.let { callback ->
            runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }

    /**
     * The `VpnService.protect` callback the core invokes before it dials (44).
     *
     * A plain app cannot `protect` anything, and does not need to: there is no VPN tunnel of ours
     * for the socket to escape, so the socket already leaves through the system's default network
     * with the default route. Dropping the descriptor on the floor is therefore the correct
     * behaviour here, not an omission — and it is deliberately *not* a `SO_BINDTODEVICE`: binding
     * needs `CAP_NET_RAW`, which an app without a VPN service does not hold, and a failed bind on
     * every dial is exactly the "general failure" this build removes.
     */
    override fun autoDetectInterfaceControl(fd: Int) = Unit

    override fun clearDNSCache() = Unit

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = release()

    /**
     * Connection-owner attribution (46: now returns an object instead of a uid).
     *
     * **47: returns a fully-populated "not attributed" object, never null, never an exception.**
     * `experimental/libbox/service.go` wraps this callback and dereferences the result without a
     * nil check:
     *
     * ```go
     * result, err := w.iif.FindConnectionOwner(...)
     * if err != nil { return nil, err }
     * return &adapter.ConnectionOwner{UserId: result.UserId, ...}, nil   // result == nil → panic
     * ```
     *
     * A Go panic raised inside a JNI callback aborts the whole process — no Java stack, no
     * uncaught-exception handler, nothing in the tunnel log. So "not attributed" is expressed as
     * `UserId = -1`, an empty path, and an *empty iterator* rather than a nil one, which the router
     * reads as "no match" for any `process_name` rule — and this app never emits such a rule anyway.
     */
    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner = ConnectionOwner().also { owner ->
        owner.setUserId(-1)
        owner.setUserName("")
        owner.setProcessPath("")
        owner.setAndroidPackageNames(StringList(emptyList()))
    }

    override fun getInterfaces(): NetworkInterfaceIterator = InterfaceList(readInterfaces())

    /** Only meaningful for `includeAllNetworks`, a VPN-service concept. */
    override fun includeAllNetworks(): Boolean = false

    /** No local DNS transport: the configuration this app generates has no `dns` block. */
    override fun localDNSTransport(): LocalDNSTransport? = null

    /**
     * 47: returns an invalid descriptor instead of throwing.
     *
     * Nothing in a SOCKS-only configuration reaches this — there is no `tun` inbound — but a throw
     * here used to be the kind of "honest refusal" that turns a hypothetical caller into a process
     * abort. `-1` is unmistakably not a descriptor.
     */
    override fun openTun(options: TunOptions): Int = -1

    override fun readWIFIState(): WIFIState? = null

    override fun sendNotification(notification: Notification) = Unit

    /**
     * Tells the core which interface the system currently uses, and keeps telling it when the user
     * moves between Wi-Fi and mobile data (44).
     *
     * Without a callback the core logs `missing default interface` and treats the device as having
     * no network: that line was the last line of the 43 device log. The 43 version only published
     * on `onAvailable`/`onCapabilitiesChanged` and sent the core a hard `-1` on *any* `onLost`,
     * including the loss of a network that was never the default — so a Wi-Fi↔cellular handover
     * could leave the core believing there is no interface at all until the next `onAvailable`.
     *
     * The fix is to treat `onLost` as "re-read the current default" rather than "there is none":
     * `activeNetwork` is authoritative, and `-1` is reported only when it is genuinely null.
     */
    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        // 47: no throw when the service is missing — this callback runs on a pool thread that the
        // core is waiting on, and an exception crossing the JNI boundary there is a process abort,
        // not an error the core can handle. Say so in the log and let the core proceed without a
        // default interface (it still has `getInterfaces`).
        val manager = connectivity
        if (manager == null) {
            TunnelLogBuffer.record("platform: no ConnectivityManager, default interface monitor skipped")
            return
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                publish(manager, listener)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                publish(manager, listener)
            }

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                publish(manager, listener)
            }

            override fun onLost(network: Network) {
                // The lost network may not have been the default one; ask again before declaring
                // the device offline, and only then hand the core its "no default interface" signal.
                if (!publish(manager, listener)) {
                    lastPublished = null
                    listener.updateDefaultInterface("", -1, false, false)
                }
            }
        }
        networkCallback = callback
        manager.registerDefaultNetworkCallback(callback)
        // The callback only fires on change; publish once so the core has an interface before the
        // first dial rather than after the first network event.
        manager.activeNetwork?.let { network -> publish(manager, listener, network) }
    }

    override fun underNetworkExtension(): Boolean = false

    /**
     * True, so the core asks *us* to prepare a socket instead of binding it itself (44).
     *
     * `sing-box` has exactly two roads here: with this returning true the core calls
     * [autoDetectInterfaceControl] (a no-op here, see above); with it returning false the core falls
     * back to `control.BindToInterfaceFunc`, which on Android issues `SO_BINDTOIFINDEX` /
     * `SO_BINDTODEVICE` in `sing/common/control/bind_linux.go` and gets EPERM without `VpnService` —
     * every dial fails and the SOCKS listener can only answer `general failure`. The 42 build took
     * that road.
     */
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    // ---- 1.14 additions: every one answered explicitly (46) ----

    /** Notifications would be the VPN-service status notification; this app posts none. */
    override fun cancelNotification(identifier: String, typeID: Int) = Unit

    /** Shell needs an out-of-process PTY owner; [usePlatformShell] is false, so this is a no-op. */
    override fun checkPlatformShell() = Unit

    /** Neighbour monitoring feeds LAN discovery/bridge; see [startNeighborMonitor]. */
    override fun closeNeighborMonitor(listener: libbox.NeighborUpdateListener) = Unit

    /**
     * Bridge is a VPN-service feature (host-side socket hand-off); [usePlatformBridge] is false.
     *
     * 47: an inert session instead of a throw. `service.go` wraps whatever comes back, so a null
     * would move the failure into the core; a throw would cross the JNI boundary. An object whose
     * every operation is a no-op is the only answer that cannot kill the process if a future
     * configuration ever asks for a bridge it cannot have.
     */
    override fun createBridge(options: BridgeOptions): BridgeSession = InertBridgeSession

    /** SFTP is served by the tailscale SSH subsystem, which this app does not enable. */
    override fun lookupSFTPServer(): String = ""

    /**
     * No OS user database exists on Android, and no shell is enabled in this app.
     *
     * 47: an empty user instead of null — `service.go` reads `platformUser.Username` straight off
     * the result, so null is a nil-pointer panic in the core.
     */
    override fun lookupUser(username: String): PlatformUser = PlatformUser().also { user ->
        user.setUsername(username)
        user.setUid(-1)
        user.setGid(-1)
        user.setHomeDir("")
        user.setShell("")
        user.setGroups(Int32List(emptyList()))
    }

    /** 47: inert session instead of a throw, for the same reason as [createBridge]. */
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = InertShellSession

    /**
     * Only used to build the tailscale SSH host key; no tailscale endpoint exists here.
     *
     * 47: `""` instead of null — the core does `[]byte(result)` on it.
     */
    override fun readSystemSSHHostKey(): String = ""

    /** Registers the TUN interface name with the platform; there is no TUN interface here. */
    override fun registerMyInterface(name: String) = Unit

    /**
     * Deliberately a no-op rather than a fake empty table.
     *
     * The neighbour table is read by LAN device discovery and by the bridge's host networking. This
     * app has neither, and Android's neighbour table is not readable without root anyway
     * (`/proc/net/arp` is locked down since API 30). Reporting an empty table would look like "the
     * LAN is empty" to any future feature; doing nothing keeps the state honest.
     */
    override fun startNeighborMonitor(listener: libbox.NeighborUpdateListener) = Unit

    /**
     * 47: `""` instead of null — the core passes this straight into its hostname parse, and a null
     * String from a JNI callback is dereferenced there without a check.
     */
    override fun tailscaleHostname(): String = ""

    /** Sideloaded/F-Droid build: never inside an app store build. */
    override fun underAppStore(): Boolean = false

    override fun usePlatformBridge(): Boolean = false

    override fun usePlatformShell(): Boolean = false

    /**
     * Hands the core [network] (default: the current one) as the default interface.
     *
     * @return false when there is nothing to report — no active network, no link properties, or an
     * unusable interface index — which is the only case that deserves the core's `-1`.
     */
    private fun publish(
        manager: ConnectivityManager,
        listener: InterfaceUpdateListener,
        network: Network? = manager.activeNetwork,
    ): Boolean {
        val active = network ?: return false
        val properties = runCatching { manager.getLinkProperties(active) }.getOrNull() ?: return false
        val interfaceName = properties.interfaceName ?: return false
        val index = runCatching { JavaNetworkInterface.getByName(interfaceName)?.index ?: -1 }
            .getOrDefault(-1)
        if (index <= 0) return false
        val capabilities = runCatching { manager.getNetworkCapabilities(active) }.getOrNull()
        val metered = capabilities == null ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        // `constrained` (data-saver style restrictions) only matters to the core's network-strategy
        // dialer, which this app's configuration never enables; passing false keeps the signal honest
        // instead of guessing from an unrelated capability.
        val constrained = false
        // A handover fires several callbacks for the same interface; each one makes the core reset
        // every connection it holds, so only a genuine change is forwarded.
        val signature = "$interfaceName/$index/$metered"
        if (signature == lastPublished) return true
        lastPublished = signature
        listener.updateDefaultInterface(interfaceName, index, metered, constrained)
        TunnelLogBuffer.record("platform: default interface $interfaceName ($index) metered=$metered")
        return true
    }

    /**
     * The device's interfaces, in the shape the core expects.
     *
     * Addresses are CIDR prefixes, not bare addresses — the core parses them with
     * `netip.MustParsePrefix`, which panics on anything else. That includes the `%wlan0` scope
     * suffix Java puts on link-local IPv6 addresses, which is stripped here for the same reason.
     */
    private fun readInterfaces(): List<LibboxNetworkInterface> {
        // Type / metered / DNS / gateway are only known for the network the system is actually
        // using; every other interface keeps the neutral "other" type rather than a guess (44).
        val active = runCatching { connectivity?.activeNetwork }.getOrNull()
        val activeProperties = runCatching { active?.let { connectivity?.getLinkProperties(it) } }.getOrNull()
        val activeName = activeProperties?.interfaceName
        val activeCapabilities =
            runCatching { active?.let { connectivity?.getNetworkCapabilities(it) } }.getOrNull()
        val activeDns = activeProperties?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        // Gateway addresses come from the active network's default routes (1.14 fills this field
        // into the core's interface snapshot; leaving it empty makes the snapshot claim "no gateway").
        val activeGateways = activeProperties?.routes.orEmpty()
            .mapNotNull { route -> route.gateway?.hostAddress?.substringBefore('%') }
            .distinct()

        return runCatching { JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .map { candidate ->
                val isDefault = activeName != null && candidate.name == activeName
                val item = LibboxNetworkInterface()
                item.setIndex(candidate.index)
                item.setMTU(runCatching { candidate.mtu }.getOrDefault(0).coerceAtLeast(0))
                item.setName(candidate.name)
                item.setAddresses(
                    StringList(
                        candidate.interfaceAddresses.mapNotNull { address ->
                            val host = address.address?.hostAddress ?: return@mapNotNull null
                            // `netip.MustParsePrefix` panics on anything that is not a valid prefix,
                            // and a panic inside the core's interface enumeration kills the process
                            // rather than failing the start. Android does hand out addresses whose
                            // prefix length is -1, and an IPv4 address with a prefix above 32 is
                            // equally unparsable, so both are dropped instead of emitted.
                            val prefix = address.networkPrefixLength
                            val limit = if (host.contains(':')) 128 else 32
                            if (prefix < 0 || prefix > limit) return@mapNotNull null
                            "${host.substringBefore('%')}/$prefix"
                        },
                    ),
                )
                item.setFlags(linkFlags(candidate))
                item.setType(if (isDefault) interfaceTypeOf(activeCapabilities) else TYPE_OTHER)
                item.setDNSServer(StringList(if (isDefault) activeDns else emptyList()))
                item.setGateway(StringList(if (isDefault) activeGateways else emptyList()))
                item.setMetered(
                    isDefault && activeCapabilities?.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                    ) == false,
                )
                item
            }
    }

    /** sing-box's own numbering: 0 wifi, 1 cellular, 2 ethernet, 3 other (`constant/networking.go`). */
    private fun interfaceTypeOf(capabilities: NetworkCapabilities?): Int = when {
        capabilities == null -> TYPE_OTHER
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TYPE_WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TYPE_CELLULAR
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> TYPE_ETHERNET
        else -> TYPE_OTHER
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

private class Int32List(private val values: List<Int>) : libbox.Int32Iterator {
    private var cursor = 0
    override fun hasNext(): Boolean = cursor < values.size
    override fun len(): Int = values.size
    override fun next(): Int = values[cursor++]
}

/**
 * 47: what [PlatformInterface.createBridge] hands back when asked for a bridge it cannot provide.
 *
 * The alternative — throwing — crosses the JNI boundary into the core, where a Java exception has no
 * `error` slot to land in on this call and becomes a process abort. An object whose descriptor is
 * `-1` and whose every operation does nothing cannot be mistaken for a working bridge, and cannot
 * kill the app either. `usePlatformBridge()` stays false, so nothing should ask.
 */
private object InertBridgeSession : BridgeSession {
    override fun close() = Unit
    override fun fileDescriptor(): Int = -1
    override fun inet6Active(): Boolean = false
    override fun name(): String = ""
    override fun setEgress(interfaceName: String) = Unit
}

/** 47: the same reasoning as [InertBridgeSession], for [PlatformInterface.openShellSession]. */
private object InertShellSession : ShellSession {
    override fun close() = Unit
    override fun masterFD(): Int = -1
    override fun resize(columns: Int, rows: Int) = Unit
    override fun signal(signal: Int) = Unit
    override fun waitExit(): Int = -1
}

private class InterfaceList(private val values: List<LibboxNetworkInterface>) : NetworkInterfaceIterator {
    private var cursor = 0
    override fun hasNext(): Boolean = cursor < values.size
    override fun next(): LibboxNetworkInterface = values[cursor++]
}

/** sing-box `constant.InterfaceType*`: wifi 0, cellular 1, ethernet 2, other 3. */
private const val TYPE_WIFI = 0
private const val TYPE_CELLULAR = 1
private const val TYPE_ETHERNET = 2
private const val TYPE_OTHER = 3
