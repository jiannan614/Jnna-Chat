package uk.jnna.chat.tunnel

import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.data.TunnelConfigBuilder
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelRoutingRule
import uk.jnna.chat.di.ProxySettingsSynchronizer
import java.net.ServerSocket

/**
 * Sstart a node, point this app's HTTP client at it, and get out of the way.
 *
 * The contract is **fail to direct**: every failure path ends with the engine stopped and the proxy
 * slot handed back to the manual settings, so a node that cannot connect leaves the app exactly as
 * it was before the user tapped "enable". The alternative — leaving a dead SOCKS listener in place —
 * turns "my node is wrong" into "the app cannot reach the internet", which is the one failure users
 * cannot diagnose.
 *
 * There is no `VpnService` and no TUN device anywhere in this path (by design): the engine
 * only opens a loopback SOCKS listener and this app's own requests are pointed at it. No other app's
 * traffic is touched and no permission beyond the network is needed.
 *
 * Nothing here logs: the state carries the reason the UI shows, and a log line that only exists in
 * debug builds would be the only record of a failure on a release device.
 */
class TunnelEngineController(
    private val engineFactory: () -> TunnelEngine,
    private val applyProxy: (HttpClient.ProxyConfig?) -> Unit = HttpClient::setProxy,
    /** Re-applies whatever the manual proxy settings say, after the tunnel lets go of the slot. */
    private val restoreProxy: () -> Unit = { applyProxy(null) },
) {

    @Volatile
    private var engine: TunnelEngine? = null

    @Volatile
    var state: TunnelState = TunnelState.Off
        private set

    /**
     * Starts [node] with [rules] and switches this app's requests onto it.
     *
     * @return the running state, or the failure that left the app on its previous route.
     */
    fun enable(node: TunnelNode, rules: List<TunnelRoutingRule>): TunnelState {
        // One node at a time: two engines would fight over the single proxy slot in HttpClient, and
        // "which node am I actually on" is not a question the UI could answer afterwards. The
        // previous engine is stopped without restoring the manual proxy, because the next few lines
        // either apply the new one or restore it themselves.
        stopEngine()
        state = TunnelState.Starting

        val port = freePort() ?: return fail("No free local port")
        val config = runCatching { TunnelConfigBuilder.build(node, port, rules) }
            .getOrElse { return fail("Config error: ${it.message}") }

        val started = runCatching {
            val instance = engineFactory()
            instance.start(config)
            instance
        }.getOrElse { failure ->
            // The one failure the user cannot act on is "this device cannot run the engine at all";
            // everything else is shown as the engine reported it.
            if (failure is TunnelUnavailableException) return fail(TunnelFailure.UNSUPPORTED_ABI)
            return fail(failure.message ?: "Engine failed to start")
        }

        // The engine is up but nothing is routed through it yet; if that hand-off fails the engine
        // must be rolled back rather than left listening for nobody.
        val applied = runCatching {
            applyProxy(
                HttpClient.ProxyConfig(
                    type = HttpClient.ProxyType.SOCKS,
                    host = "127.0.0.1",
                    port = port,
                    // The engine already routes private ranges direct; keeping the bypass here too
                    // means a mis-generated config still cannot send localhost to a remote node.
                    bypass = ProxySettingsSynchronizer.MANDATORY_BYPASS,
                ),
            )
        }
        if (applied.isFailure) {
            runCatching { started.stop() }
            return fail("Could not route requests through the tunnel")
        }

        engine = started
        state = TunnelState.Running(node.dedupeKey, node.name, port)
        return state
    }

    /** Stops the engine and hands the proxy slot back to the manual settings. */
    fun disable() {
        stopEngine()
        runCatching { restoreProxy() }
        state = TunnelState.Off
    }

    private fun stopEngine() {
        engine?.let { runCatching { it.stop() } }
        engine = null
    }

    private fun fail(reason: String): TunnelState {
        stopEngine()
        runCatching { restoreProxy() }
        return TunnelState.Failed(reason).also { state = it }
    }

    private companion object {
        /**
         * Asks the OS for a free port by binding one and letting go.
         *
         * There is a race here in principle (the port could be taken between closing and the engine
         * binding it), and it is accepted deliberately: a fixed port would collide with whatever the
         * user already runs — including a real proxy client on 7890 — and failing to *start* is
         * visible, whereas failing to *connect later* is not.
         */
        fun freePort(): Int? = runCatching {
            ServerSocket(0).use { it.localPort }
        }.getOrNull()
    }
}
