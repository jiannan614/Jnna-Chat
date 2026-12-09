package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Tthe tunnel URI grammar.
 *
 * The fixtures are deliberately the shapes real relay software emits — SIP002 and legacy Shadowsocks,
 * VLESS with `reality` + `ws`, Trojan with an SNI — because the point of the parser is that a node
 * the user pasted from an external client survives the trip into the app and back out again.
 */
class TunnelUriParserTest {

    private fun parsed(input: String): TunnelNode {
        val result = TunnelUriParser.parse(input)
        assertTrue("expected a parsed node, got $result", result is TunnelParseResult.Parsed)
        return (result as TunnelParseResult.Parsed).node
    }

    private fun failed(input: String): TunnelParseResult.Failed {
        val result = TunnelUriParser.parse(input)
        assertTrue("expected a failure, got $result", result is TunnelParseResult.Failed)
        return result as TunnelParseResult.Failed
    }

    @Test
    fun `a vless uri with reality and ws is fully understood`() {
        val node = parsed(
            "vless://11111111-2222-3333-4444-555555555555@example.invalid:443" +
                "?encryption=none&security=reality&sni=cdn.example.invalid&fp=chrome" +
                "&type=ws&path=%2Fws&flow=xtls-rprx-vision#My%20Node",
        )
        assertEquals(TunnelType.VLESS, node.type)
        assertEquals("My Node", node.name)
        assertEquals("example.invalid", node.host)
        assertEquals(443, node.port)
        assertEquals("11111111-2222-3333-4444-555555555555", node.credential)
        assertEquals("reality", node.security)
        assertEquals("cdn.example.invalid", node.sni)
        assertEquals("ws", node.transport)
        assertEquals("/ws", node.path)
        assertEquals("xtls-rprx-vision", node.flow)
        assertTrue(node.unparsableFields.isEmpty())
    }

    @Test
    fun `a trojan uri keeps the password and the sni`() {
        val node = parsed("trojan://p%40ssword@example.invalid:8443?security=tls&sni=a.example#Trojan%20HK")
        assertEquals(TunnelType.TROJAN, node.type)
        assertEquals("Trojan HK", node.name)
        assertEquals("p@ssword", node.credential)
        assertEquals("tls", node.security)
        assertEquals("a.example", node.sni)
        assertEquals(8443, node.port)
    }

    @Test
    fun `a sip002 shadowsocks uri decodes method and password`() {
        val userInfo = Base64.getEncoder()
            .encodeToString("aes-256-gcm:secret".toByteArray(Charsets.UTF_8))
        val node = parsed("ss://$userInfo@example.invalid:8388#SS%20Node")
        assertEquals(TunnelType.SHADOWSOCKS, node.type)
        assertEquals("SS Node", node.name)
        assertEquals("aes-256-gcm", node.method)
        assertEquals("secret", node.credential)
        assertEquals(8388, node.port)
    }

    @Test
    fun `a legacy fully encoded shadowsocks uri still parses`() {
        val payload = Base64.getEncoder()
            .encodeToString("chacha20-ietf-poly1305:pw@example.invalid:1080".toByteArray(Charsets.UTF_8))
        val node = parsed("ss://$payload#Legacy")
        assertEquals(TunnelType.SHADOWSOCKS, node.type)
        assertEquals("chacha20-ietf-poly1305", node.method)
        assertEquals("pw", node.credential)
        assertEquals("example.invalid", node.host)
        assertEquals(1080, node.port)
        assertEquals("Legacy", node.name)
    }

    @Test
    fun `an unusable port is refused rather than guessed`() {
        assertTrue(failed("vless://uuid@example.invalid:99999").reason.contains("port"))
        assertTrue(failed("vless://uuid@example.invalid:abc").reason.contains("port"))
        assertTrue(failed("vless://uuid@example.invalid").reason.contains("port"))
    }

    @Test
    fun `an unsupported scheme fails without throwing`() {
        assertTrue(failed("vmess://eyJhIjoxfQ==").reason.contains("scheme"))
        assertTrue(failed("not-a-uri").reason.contains("scheme"))
        assertTrue(failed("").reason.isNotEmpty())
    }

    @Test
    fun `a missing credential is reported, not invented`() {
        val node = parsed("vless://@example.invalid:443#NoCred")
        assertTrue(node.unparsableFields.contains("credential"))
        assertEquals("", node.credential)
        assertEquals("NoCred", node.name)
    }

    @Test
    fun `the raw uri survives byte for byte so it can be copied back out`() {
        val raw = "vless://uuid@example.invalid:443?type=ws&path=%2Fws#Node"
        assertEquals(raw, parsed(raw).raw)
    }

    @Test
    fun `a node without a name falls back to its endpoint`() {
        assertEquals("example.invalid:443", parsed("vless://uuid@example.invalid:443").name)
    }

    @Test
    fun `two nodes differ only by secret are different nodes`() {
        val a = parsed("vless://uuid-a@example.invalid:443")
        val b = parsed("vless://uuid-b@example.invalid:443")
        assertFalse(a.dedupeKey == b.dedupeKey)
        val c = parsed("vless://uuid-a@EXAMPLE.invalid:443")
        assertEquals(a.dedupeKey, c.dedupeKey)
    }

    @Test
    fun `batch parsing skips blanks and comments`() {
        val results = TunnelUriParser.parseAll(
            """
            # a comment
            // another

            vless://uuid@example.invalid:443
            garbage
            """.trimIndent(),
        )
        assertEquals(2, results.size)
        assertTrue(results[0] is TunnelParseResult.Parsed)
        assertTrue(results[1] is TunnelParseResult.Failed)
    }

    @Test
    fun `a node survives a json round trip so the store can persist it`() {
        val node = parsed(
            "vless://uuid@example.invalid:443?security=reality&sni=a.example&type=ws#N",
        )
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(listOf(node))
        val decoded = json.decodeFromString<List<TunnelNode>>(encoded)
        assertEquals(listOf(node), decoded)
        assertEquals(node.dedupeKey, decoded.single().dedupeKey)
    }

    @Test
    fun `a shadowsocks plugin parameter is kept verbatim`() {
        val userInfo = Base64.getEncoder().encodeToString("aes-128-gcm:pw".toByteArray(Charsets.UTF_8))
        val node = parsed("ss://$userInfo@example.invalid:8388?plugin=obfs-local%3Bobfs%3Dhttp#P")
        // Tthe blob is split into name and options, and no longer parked in `path`.
        assertEquals("obfs-local", node.pluginMethod)
        assertEquals("obfs=http", node.pluginOpts)
        assertEquals("", node.path)
        assertTrue(node.unparsableFields.isEmpty())
    }

    // ---- Tthe fields an engine needs -------------------------------------------------

    @Test
    fun `a reality node keeps the public key, short id and fingerprint`() {
        val node = parsed(
            "vless://uuid@example.invalid:443?security=reality&pbk=PUBKEY&sid=ab12&fp=chrome" +
                "&sni=cdn.example.invalid&type=tcp&flow=xtls-rprx-vision#R",
        )
        assertEquals("PUBKEY", node.publicKey)
        assertEquals("ab12", node.shortId)
        assertEquals("chrome", node.uTLSFingerprint)
        assertEquals("reality", node.security)
        assertTrue(node.unparsableFields.isEmpty())
    }

    @Test
    fun `a websocket node keeps the host header and alpn`() {
        val node = parsed(
            "vless://uuid@example.invalid:443?security=tls&type=ws&path=%2Fws" +
                "&host=cdn.example.invalid&alpn=h2%2Chttp%2F1.1&sni=cdn.example.invalid#W",
        )
        assertEquals("ws", node.transport)
        assertEquals("/ws", node.path)
        assertEquals("cdn.example.invalid", node.wsHost)
        assertEquals("h2,http/1.1", node.alpn)
        assertTrue(node.unparsableFields.isEmpty())
    }

    @Test
    fun `a grpc node keeps the service name`() {
        val node = parsed(
            "vless://uuid@example.invalid:443?security=tls&type=grpc&serviceName=my.grpc.svc#G",
        )
        assertEquals("grpc", node.transport)
        assertEquals("my.grpc.svc", node.grpcServiceName)
        assertTrue(node.unparsableFields.isEmpty())
    }

    @Test
    fun `allowInsecure is read in its three spellings`() {
        assertTrue(parsed("vless://u@h.invalid:443?allowInsecure=1").allowInsecure)
        assertTrue(parsed("vless://u@h.invalid:443?insecure=true").allowInsecure)
        assertFalse(parsed("vless://u@h.invalid:443?allowInsecure=0").allowInsecure)
        assertFalse(parsed("vless://u@h.invalid:443").allowInsecure)
    }

    @Test
    fun `an unknown query parameter is reported instead of dropped`() {
        val node = parsed("vless://uuid@example.invalid:443?type=tcp&wat=1#N")
        assertEquals(listOf("query:wat"), node.unparsableFields)
    }

    @Test
    fun `a trojan node needs nothing beyond its password and tls`() {
        val node = parsed("trojan://pw@example.invalid:443?security=tls&sni=a.invalid#T")
        assertEquals(TunnelType.TROJAN, node.type)
        assertEquals("pw", node.credential)
        assertTrue(node.unparsableFields.isEmpty())
    }
}
