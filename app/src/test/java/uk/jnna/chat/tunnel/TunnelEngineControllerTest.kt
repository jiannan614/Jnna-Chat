package uk.jnna.chat.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.data.RoutingAction
import uk.jnna.chat.data.RoutingMatchKind
import uk.jnna.chat.data.TunnelConfigBuilder
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelRoutingRule
import uk.jnna.chat.data.TunnelType

/**
 * T-E4/T-E7: the controller's contract, exercised against a fake engine.
 *
 * What is asserted is not "the engine works" — no JVM test can say that — but the part that decides
 * what the user experiences when it does not: the proxy is handed over only after a successful
 * start, and every failure ends with the app back on its previous route.
 */
class TunnelEngineControllerTest {

    private class FakeEngine(
        private val failOnStart: Boolean = false,
        private val throwOnStop: Boolean = false,
        private val unavailable: Boolean = false,
    ) : TunnelEngine {
        var starts = 0
        var stops = 0
        var lastConfig: String? = null
        override var isRunning: Boolean = false
            private set

        override fun start(config: String) {
            starts++
            lastConfig = config
            if (unavailable) throw TunnelUnavailableException("libbox is built for arm64-v8a only")
            if (failOnStart) throw IllegalStateException("engine refused the config")
            isRunning = true
        }

        override fun stop() {
            stops++
            if (throwOnStop) throw IllegalStateException("stop exploded")
            isRunning = false
        }
    }

    private val node = TunnelNode(
        type = TunnelType.VLESS,
        name = "n",
        host = "example.com",
        port = 443,
        credential = "uuid",
        security = "tls",
        sni = "example.com",
        raw = "vless://uuid@example.com:443?security=tls&sni=example.com#n",
    )

    private fun controller(
        engine: TunnelEngine,
        applied: MutableList<HttpClient.ProxyConfig?>,
        restored: MutableList<Unit> = mutableListOf(),
        applyThrows: Boolean = false,
    ) = TunnelEngineController(
        engineFactory = { engine },
        applyProxy = { config ->
            applied += config
            if (applyThrows) throw IllegalStateException("no proxy slot")
        },
        restoreProxy = { restored += Unit },
    )

    @Test
    fun `enable routes the app through a local socks listener`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val engine = FakeEngine()
        val state = controller(engine, applied).enable(node, emptyList())

        assertTrue(state is TunnelState.Running)
        val running = state as TunnelState.Running
        assertEquals(node.dedupeKey, running.nodeKey)
        assertEquals(node.name, running.nodeName)
        assertTrue(running.port in 1..65535)

        val config = applied.single()!!
        assertEquals(HttpClient.ProxyType.SOCKS, config.type)
        assertEquals("127.0.0.1", config.host)
        assertEquals(running.port, config.port)
        assertTrue(config.bypass.contains("127.0.0.1"))
        assertTrue(config.bypass.contains("192.168.0.0/16"))
    }

    @Test
    fun `the config handed to the engine listens on the same port the proxy points at`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val engine = FakeEngine()
        val state = controller(engine, applied).enable(node, emptyList()) as TunnelState.Running
        assertTrue(engine.lastConfig!!.contains("\"listen_port\":${state.port}"))
    }

    @Test
    fun `rules reach the engine config`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val engine = FakeEngine()
        controller(engine, applied).enable(
            node,
            listOf(
                TunnelRoutingRule("r1", RoutingMatchKind.DOMAIN_KEYWORD, "openai", RoutingAction.PROXY),
            ),
        )
        assertTrue(engine.lastConfig!!.contains("openai"))
    }

    @Test
    fun `a failing engine leaves the app on its previous route`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val state = controller(FakeEngine(failOnStart = true), applied, restored).enable(node, emptyList())

        assertTrue(state is TunnelState.Failed)
        assertEquals("engine refused the config", (state as TunnelState.Failed).reason)
        // Nothing was ever pointed at a tunnel, and the manual proxy settings were handed the slot
        // back: a half-applied tunnel must never remain.
        assertTrue(applied.isEmpty())
        assertEquals(1, restored.size)
    }

    @Test
    fun `a failing proxy hand-off rolls the engine back`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val engine = FakeEngine()
        val state = controller(engine, applied, restored, applyThrows = true)
            .enable(node, emptyList())

        assertTrue(state is TunnelState.Failed)
        assertEquals(1, engine.stops)
        assertTrue(!engine.isRunning)
        assertEquals(1, restored.size)
    }

    @Test
    fun `disable stops the engine and restores the manual proxy`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val engine = FakeEngine()
        val controller = controller(engine, applied, restored)
        controller.enable(node, emptyList())
        controller.disable()

        assertEquals(TunnelState.Off, controller.state)
        assertEquals(1, engine.stops)
        assertEquals(1, restored.size)
    }

    @Test
    fun `enabling a second node replaces the first`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val engine = FakeEngine()
        val controller = controller(engine, applied, restored)
        controller.enable(node, emptyList())
        controller.enable(node.copy(host = "other.example", raw = "raw2"), emptyList())

        assertEquals(2, engine.starts)
        assertEquals(1, engine.stops)
        assertTrue(applied.last()!!.host == "127.0.0.1")
    }

    @Test
    fun `a stop that throws still leaves the controller off`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val engine = FakeEngine(throwOnStop = true)
        val controller = controller(engine, applied)
        controller.enable(node, emptyList())
        controller.disable()
        assertEquals(TunnelState.Off, controller.state)
    }

    @Test
    fun `a device the engine cannot run gets a reason the UI can translate`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val state = controller(FakeEngine(unavailable = true), applied, restored).enable(node, emptyList())

        // The raw message would be an English loader error; the UI keys off this marker instead.
        assertEquals(TunnelFailure.UNSUPPORTED_ABI, (state as TunnelState.Failed).reason)
        assertTrue(applied.isEmpty())
        assertEquals(1, restored.size)
    }

    @Test
    fun `generated config never opens a tun inbound`() {
        val text = TunnelConfigBuilder.build(node, 1080)
        assertTrue(!text.contains("\"type\":\"tun\""))
    }

    @Test
    fun `a transport this build cannot carry is refused instead of dialled as plain tcp`() {
        val applied = mutableListOf<HttpClient.ProxyConfig?>()
        val restored = mutableListOf<Unit>()
        val engine = FakeEngine()
        val quic = node.copy(transport = "quic", raw = "vless://uuid@example.com:443?type=quic#n")

        val state = controller(engine, applied, restored).enable(quic, emptyList())

        // Not a silent downgrade: the engine is never even asked to start, because a config whose
        // transport block was dropped reports "running" and then fails every request through it.
        assertTrue(state is TunnelState.Failed)
        assertTrue((state as TunnelState.Failed).reason.contains("quic"))
        assertEquals(0, engine.starts)
        assertTrue(applied.isEmpty())
        assertEquals(1, restored.size)
    }
}
