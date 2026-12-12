package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * G19: the tunnel URI grammar.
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
        // T-E1: the blob is split into name and options, and no longer parked in `path`.
        assertEquals("obfs-local", node.pluginMethod)
        assertEquals("obfs=http", node.pluginOpts)
        assertEquals("", node.path)
        assertTrue(node.unparsableFields.isEmpty())
    }

    // ---- T-E1: the fields an engine needs -------------------------------------------------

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
    fun `a base64 public key survives decoding byte for byte`() {
        // Real REALITY keys are base64, whose standard alphabet contains `+` and `/`. `URLDecoder`
        // turns a bare `+` into a space, which silently hands the core a different key — a node that
        // then fails every handshake with `reality verification failed` (44). The parsed value must
        // be the same bytes the link meant: decode-link == literal, hash equal.
        val key = java.util.Base64.getEncoder().encodeToString(
            ByteArray(32) { index -> (index * 7 + 0xFB).toByte() },
        )
        assertTrue("fixture must exercise the `+` of the base64 alphabet: $key", key.contains('+'))
        listOf(key, key.replace("+", "%2B")).forEach { candidate ->
            val node = parsed("vless://uuid@example.invalid:443?security=reality&pbk=$candidate&sid=ab12#R")
            assertEquals(key, node.publicKey)
            // Byte level: the decoded key is the same 32 bytes either way.
            val expected = java.util.Base64.getDecoder().decode(key)
            val actual = java.util.Base64.getDecoder().decode(node.publicKey)
            assertTrue(
                "public key bytes differ: ${expected.toList()} vs ${actual.toList()}",
                expected.contentEquals(actual),
            )
            assertEquals(expected.contentHashCode(), actual.contentHashCode())
        }
    }

    @Test
    fun `a literal plus in a query value is not turned into a space`() {
        val node = parsed(
            "vless://uuid@example.invalid:443?security=reality&pbk=a+b&sid=ab12#R",
        )
        assertEquals("a+b", node.publicKey)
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

    // ---- 45: identifiers are compared character for character -------------------------------

    /** A 32-byte key rendered in the base64url alphabet, asserting the fixture really has `-` and `_`. */
    private fun base64UrlKey(): String {
        val encoder = java.util.Base64.getUrlEncoder().withoutPadding()
        var attempt = 0
        while (true) {
            val bytes = ByteArray(32) { index -> (index * 31 + attempt * 11 + 0x80).toByte() }
            val key = encoder.encodeToString(bytes)
            if (key.contains('-') && key.contains('_')) return key
            attempt++
            check(attempt < 256) { "could not build a fixture with both - and _" }
        }
    }

    @Test
    fun `a base64url public key with dash and underscore survives character for character`() {
        // 45: the 44 fixture only exercised `+`, and Jane's key has none. Real REALITY keys generated by
        // Xray are base64url — `-` and `_` replace `+` and `/` — so the alphabetical corners that a
        // stray normalisation would eat are exactly these two characters.
        val key = base64UrlKey()
        assertEquals(43, key.length)
        assertTrue("fixture must contain -: $key", key.contains('-'))
        assertTrue("fixture must contain _: $key", key.contains('_'))
        val node = parsed(
            "vless://uuid@example.invalid:443?security=reality&pbk=$key&sid=0a1B2c3D#R",
        )
        assertEquals(key, node.publicKey)
        assertEquals(43, node.publicKey.length)
        assertEquals("0a1B2c3D", node.shortId)
        assertEquals(32, java.util.Base64.getUrlDecoder().decode(node.publicKey).size)
    }

    @Test
    fun `quotes and stray whitespace around an identifier are removed but its case is kept`() {
        // A key pasted out of a chat message can arrive quoted, wrapped or padded with spaces. None of
        // those characters are part of the key; the letter case always is (base64 is case-sensitive).
        val node = parsed(
            "vless://uuid@example.invalid:443?security=reality" +
                "&pbk=%22AbC-dEf_123%22&sid=%20AbCd%20#R",
        )
        assertEquals("AbC-dEf_123", node.publicKey)
        assertEquals("AbCd", node.shortId)
    }

    @Test
    fun `an identifier is never truncated or padded by the parser`() {
        val key = base64UrlKey()
        val node = parsed("vless://uuid@example.invalid:443?security=reality&pbk=$key&sid=ff00ff00#R")
        // No `=` padding is added and no tail is dropped: both would be a different key.
        assertFalse(node.publicKey.contains('='))
        assertEquals(key.last(), node.publicKey.last())
        assertEquals(key.first(), node.publicKey.first())
        assertEquals("ff00ff00", node.shortId)
    }
}
