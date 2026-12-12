package uk.jnna.chat.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelType

/**
 * What leaves the device when the user taps "复制诊断信息" (43, §一.1/§一.2).
 *
 * The export exists to make a device-only failure debuggable, and the only thing that can make it
 * worse than useless is carrying the node's credentials out with it.
 */
class TunnelDiagnosticsTest {

    private val host = "node.example.net"
    private val uuid = "3f3a1b2c-9d4e-4f50-8a6b-1c2d3e4f5a6b"
    private val publicKey = "SbVKO5dl2Aq0lMShXuK1c8v2T6N9wJbPdYq3xR7aE0k="
    private val shortId = "ab12cd34"

    @Test
    fun `the node host and uuid never survive redaction`() {
        val line = "outbound/vless[proxy]: dial $host:443 uuid=$uuid failed"
        val redacted = TunnelLogRedactor.redact(line, listOf(host, uuid, publicKey, shortId))
        assertFalse(redacted.contains(host))
        assertFalse(redacted.contains(uuid))
        assertTrue(redacted.contains("dial"))
        assertTrue(redacted.contains("failed"))
    }

    @Test
    fun `credentials are masked even when no secret list was registered`() {
        val line = "tls: reality public_key=$publicKey short_id=$shortId"
        val redacted = TunnelLogRedactor.redact(line)
        assertFalse(redacted.contains(publicKey))
        assertFalse(redacted.contains(shortId))
        assertTrue(redacted.contains("public_key"))
    }

    @Test
    fun `remote addresses are masked but loopback stays readable`() {
        val redacted = TunnelLogRedactor.redact("listen 127.0.0.1:20808 -> dial 45.32.10.7:443")
        assertTrue(redacted.contains("127.0.0.1:20808"))
        assertFalse(redacted.contains("45.32.10.7"))
    }

    @Test
    fun `the buffer redacts on the way in and forgets on stop`() {
        TunnelLogBuffer.clear()
        TunnelLogBuffer.setSecrets(listOf(host, uuid))
        TunnelLogBuffer.record("dial $host uuid=$uuid")
        val lines = TunnelLogBuffer.snapshot()
        assertEquals(1, lines.size)
        assertFalse(lines.first().contains(host))
        assertFalse(lines.first().contains(uuid))

        TunnelLogBuffer.clear()
        assertEquals(0, TunnelLogBuffer.size())
    }

    @Test
    fun `the buffer keeps only the most recent lines`() {
        TunnelLogBuffer.clear()
        repeat(450) { index -> TunnelLogBuffer.record("line-$index") }
        val lines = TunnelLogBuffer.snapshot()
        assertEquals(400, lines.size)
        assertEquals("line-449", lines.last())
        assertFalse(lines.any { it == "line-0" })
    }

    @Test
    fun `the config export keeps every field name and hides every value`() {
        val config = """
            {"outbounds":[{"type":"vless","tag":"proxy","server":"$host","server_port":443,
            "uuid":"$uuid","flow":"xtls-rprx-vision","tls":{"enabled":true,"server_name":"www.example.com",
            "utls":{"enabled":true,"fingerprint":"chrome"},
            "reality":{"enabled":true,"public_key":"$publicKey","short_id":"$shortId"}}}],
            "route":{"final":"proxy"}}
        """.trimIndent()
        val redacted = TunnelConfigRedactor.redact(config)
        assertFalse(redacted.contains(uuid))
        assertFalse(redacted.contains(publicKey))
        assertFalse(redacted.contains(shortId))
        assertFalse(redacted.contains(host))
        // Presence and length stay visible: that is the whole diagnostic value.
        assertTrue(redacted.contains("\"uuid\""))
        assertTrue(redacted.contains("已隐去:36"))
        assertTrue(redacted.contains("\"flow\""))
        assertTrue(redacted.contains("xtls-rprx-vision"))
        assertTrue(redacted.contains("\"fingerprint\""))
        assertTrue(redacted.contains("chrome"))
        assertTrue(redacted.contains("\"server_port\": 443"))
    }

    // --- 44: the export itself, assembled the way the button assembles it -------------------------

    private val remoteIp = "203.0.113.7"

    private fun node(host: String = remoteIp) = TunnelNode(
        type = TunnelType.VLESS,
        name = "东京 01",
        host = host,
        port = 443,
        credential = uuid,
        security = "reality",
        sni = "www.example.com",
        publicKey = publicKey,
        shortId = shortId,
        uTLSFingerprint = "chrome",
        raw = "vless://$uuid@$host:443?security=reality&pbk=$publicKey&sid=$shortId#node",
    )

    private fun running(engine: TunnelEngine = object : TunnelEngine {
        override fun start(config: String) = Unit
        override fun stop() = Unit
        override var isRunning: Boolean = true
            private set
    }) = TunnelEngineController(
        engineFactory = { engine },
        applyProxy = {},
        restoreProxy = {},
    ).also { it.enable(node(), emptyList()) }

    /**
     * The 43 defect, verbatim: `state=$state` printed a `Running` state whose key is
     * `VLESS|host:port|uuid`, so the first line of an "已脱敏" export carried both the server
     * address and the credential. Composition is what broke here, not the redaction rules.
     */
    @Test
    fun `the state line of a running node carries neither its address nor its uuid`() {
        TunnelLogBuffer.clear()
        val text = running().diagnosticsText()

        assertTrue(text.startsWith("Jnna 隧道诊断信息"))
        assertTrue(text.contains("state=running"))
        assertFalse(text.contains(uuid))
        assertFalse(text.contains(remoteIp))
        // Every surface, not just the state line: config block and log block are in the same text.
        assertFalse(text.contains(publicKey))
        assertFalse(text.contains(shortId))
        assertTrue(text.contains("== 实际下发的配置（已脱敏）=="))
        assertTrue(text.contains("== 引擎日志（已脱敏"))
        TunnelLogBuffer.clear()
    }

    @Test
    fun `a failing state reason is filtered like any other line`() {
        TunnelLogBuffer.clear()
        val engine = object : TunnelEngine {
            override fun start(config: String) {
                throw IllegalStateException("dial $remoteIp:443 uuid=$uuid: i/o timeout")
            }

            override fun stop() = Unit
            override var isRunning: Boolean = false
            private set
        }
        val controller = TunnelEngineController(engineFactory = { engine }, applyProxy = {}, restoreProxy = {})
        controller.enable(node(), emptyList())

        val text = controller.diagnosticsText()

        assertTrue(text.contains("state=failed"))
        assertTrue(text.contains("i/o timeout"))
        assertFalse(text.contains(uuid))
        assertFalse(text.contains(remoteIp))
        TunnelLogBuffer.clear()
    }

    @Test
    fun `a log line recorded straight into the buffer is masked in the export`() {
        TunnelLogBuffer.clear()
        val controller = running()
        TunnelLogBuffer.record("outbound/vless[proxy]: dial tcp $remoteIp:443: i/o timeout")

        val text = controller.diagnosticsText()

        assertTrue(text.contains("dial tcp"))
        assertFalse(text.contains(remoteIp))
        assertFalse(text.contains(uuid))
        TunnelLogBuffer.clear()
    }
}
