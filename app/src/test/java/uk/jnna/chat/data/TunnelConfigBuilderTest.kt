package uk.jnna.chat.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-E2: the configuration the engine is handed, asserted field by field.
 *
 * These are golden assertions rather than "the JSON parses": a config that is well-formed and wrong
 * produces a tunnel that never connects and an error the user cannot act on, so the shape itself is
 * the contract.
 */
class TunnelConfigBuilderTest {

    private fun build(node: TunnelNode, rules: List<TunnelRoutingRule> = emptyList()): JsonObject =
        Json.parseToJsonElement(
            TunnelConfigBuilder.build(node, listenPort = 20808, rules = rules),
        ).jsonObject

    private fun proxy(json: JsonObject): JsonObject =
        json["outbounds"]!!.jsonArray.first { it.jsonObject["tag"]?.jsonPrimitive?.content == TunnelConfigBuilder.PROXY_TAG }
            .jsonObject

    private fun routeRules(json: JsonObject): List<JsonObject> =
        json["route"]!!.jsonObject["rules"]!!.jsonArray.map { it.jsonObject }

    private fun node(
        type: TunnelType = TunnelType.VLESS,
        host: String = "example.com",
        port: Int = 443,
        credential: String = "secret",
        security: String = "",
        sni: String = "",
        transport: String = "",
        path: String = "",
        method: String = "",
        flow: String = "",
        publicKey: String = "",
        shortId: String = "",
        fingerprint: String = "",
        alpn: String = "",
        wsHost: String = "",
        grpcServiceName: String = "",
        allowInsecure: Boolean = false,
    ) = TunnelNode(
        type = type, name = "n", host = host, port = port, credential = credential,
        security = security, sni = sni, transport = transport, path = path, method = method,
        flow = flow, publicKey = publicKey, shortId = shortId, uTLSFingerprint = fingerprint,
        alpn = alpn, wsHost = wsHost, grpcServiceName = grpcServiceName,
        allowInsecure = allowInsecure, raw = "raw",
    )

    @Test
    fun `inbound is a local socks listener only`() {
        val json = build(node())
        val inbound = json["inbounds"]!!.jsonArray.single().jsonObject
        assertEquals("socks", inbound["type"]!!.jsonPrimitive.content)
        assertEquals("127.0.0.1", inbound["listen"]!!.jsonPrimitive.content)
        assertEquals("20808", inbound["listen_port"]!!.jsonPrimitive.content)
        // A TUN inbound would need VpnService; the whole point of 决定 Z is that it does not.
        assertFalse(json["inbounds"]!!.jsonArray.any { it.jsonObject["type"]?.jsonPrimitive?.content == "tun" })
    }

    @Test
    fun `route final points at the proxy and direct plus block exist`() {
        val json = build(node())
        assertEquals(TunnelConfigBuilder.PROXY_TAG, json["route"]!!.jsonObject["final"]!!.jsonPrimitive.content)
        val tags = json["outbounds"]!!.jsonArray.map { it.jsonObject["tag"]!!.jsonPrimitive.content }
        assertEquals(listOf(TunnelConfigBuilder.PROXY_TAG, TunnelConfigBuilder.DIRECT_TAG, TunnelConfigBuilder.BLOCK_TAG), tags)
    }

    @Test
    fun `loopback and private ranges are forced direct before any user rule`() {
        val json = build(node(), rules = listOf(
            TunnelRoutingRule("u1", RoutingMatchKind.IP_CIDR, "10.0.0.0/8", RoutingAction.PROXY),
        ))
        val rules = routeRules(json)
        val first = rules.first()
        val cidrs = first["ip_cidr"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(cidrs.contains("127.0.0.0/8"))
        assertTrue(cidrs.contains("10.0.0.0/8"))
        assertTrue(cidrs.contains("172.16.0.0/12"))
        assertTrue(cidrs.contains("192.168.0.0/16"))
        assertEquals(TunnelConfigBuilder.DIRECT_TAG, first["outbound"]!!.jsonPrimitive.content)
        // The user's PROXY rule on the same range comes later and therefore never wins.
        assertEquals(TunnelConfigBuilder.PROXY_TAG, rules.last()["outbound"]!!.jsonPrimitive.content)
    }

    @Test
    fun `vless reality node carries tls utls and reality blocks`() {
        val json = build(node(
            security = "reality", sni = "www.microsoft.com", publicKey = "PBK", shortId = "ab12",
            fingerprint = "chrome",
        ))
        val p = proxy(json)
        assertEquals("vless", p["type"]!!.jsonPrimitive.content)
        assertEquals("secret", p["uuid"]!!.jsonPrimitive.content)
        assertEquals("example.com", p["server"]!!.jsonPrimitive.content)
        assertEquals("443", p["server_port"]!!.jsonPrimitive.content)
        val tls = p["tls"]!!.jsonObject
        assertEquals("true", tls["enabled"]!!.jsonPrimitive.content)
        assertEquals("www.microsoft.com", tls["server_name"]!!.jsonPrimitive.content)
        assertEquals("chrome", tls["utls"]!!.jsonObject["fingerprint"]!!.jsonPrimitive.content)
        val reality = tls["reality"]!!.jsonObject
        assertEquals("true", reality["enabled"]!!.jsonPrimitive.content)
        assertEquals("PBK", reality["public_key"]!!.jsonPrimitive.content)
        assertEquals("ab12", reality["short_id"]!!.jsonPrimitive.content)
        // 44: the core's 5 s default connect budget is too short for a cross-border REALITY handshake.
        assertEquals("10s", p["connect_timeout"]!!.jsonPrimitive.content)
    }

    @Test
    fun `reality without a public key is emitted as-is so the engine reports it`() {
        // Silently dropping `reality` would turn a REALITY node into a plain TLS dial that cannot
        // connect; emitting it lets the engine reject the config with a message we can show.
        val json = build(node(security = "reality", sni = "a.com"))
        val tls = proxy(json)["tls"]!!.jsonObject
        assertEquals("", tls["reality"]!!.jsonObject["public_key"]!!.jsonPrimitive.content)
    }

    @Test
    fun `reality without an fp still switches uTLS on`() {
        // The core refuses a reality outbound on the standard TLS stack ("uTLS is required by
        // reality"), so a share link that omits `fp` must not produce a config without `utls`.
        val json = build(node(security = "reality", sni = "a.com", publicKey = "PBK"))
        val utls = proxy(json)["tls"]!!.jsonObject["utls"]!!.jsonObject
        assertEquals("true", utls["enabled"]!!.jsonPrimitive.content)
        assertEquals("chrome", utls["fingerprint"]!!.jsonPrimitive.content)
    }

    @Test
    fun `plain tls without an fp stays on the standard stack`() {
        // uTLS is only forced for reality; a plain TLS node keeps the cheaper default handshake.
        val json = build(node(security = "tls", sni = "a.com"))
        assertEquals(null, proxy(json)["tls"]!!.jsonObject["utls"])
    }

    @Test
    fun `ws transport carries path and host header`() {
        val json = build(node(security = "tls", sni = "a.com", transport = "ws", path = "/ray", wsHost = "a.com"))
        val t = proxy(json)["transport"]!!.jsonObject
        assertEquals("ws", t["type"]!!.jsonPrimitive.content)
        assertEquals("/ray", t["path"]!!.jsonPrimitive.content)
        assertEquals("a.com", t["headers"]!!.jsonObject["Host"]!!.jsonPrimitive.content)
    }

    @Test
    fun `grpc transport carries the service name`() {
        val json = build(node(security = "tls", transport = "grpc", grpcServiceName = "grpcTun"))
        val t = proxy(json)["transport"]!!.jsonObject
        assertEquals("grpc", t["type"]!!.jsonPrimitive.content)
        assertEquals("grpcTun", t["service_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `trojan uses password and never uuid`() {
        val p = proxy(build(node(type = TunnelType.TROJAN, credential = "pw", security = "tls", sni = "a.com")))
        assertEquals("trojan", p["type"]!!.jsonPrimitive.content)
        assertEquals("pw", p["password"]!!.jsonPrimitive.content)
        assertFalse(p.containsKey("uuid"))
    }

    @Test
    fun `shadowsocks uses method and password and drops an unsupported plugin`() {
        val json = build(node(type = TunnelType.SHADOWSOCKS, method = "aes-256-gcm", credential = "pw"))
        val p = proxy(json)
        assertEquals("shadowsocks", p["type"]!!.jsonPrimitive.content)
        assertEquals("aes-256-gcm", p["method"]!!.jsonPrimitive.content)
        assertEquals("pw", p["password"]!!.jsonPrimitive.content)
        assertFalse(p.toString().contains("plugin"))
    }

    @Test
    fun `plain node without tls or transport emits neither block`() {
        val p = proxy(build(node()))
        assertFalse(p.containsKey("tls"))
        assertFalse(p.containsKey("transport"))
    }

    @Test
    fun `allowInsecure and alpn are honoured`() {
        val tls = proxy(build(node(security = "tls", sni = "a.com", allowInsecure = true, alpn = "h2,http/1.1")))
            .getValue("tls").jsonObject
        assertEquals("true", tls["insecure"]!!.jsonPrimitive.content)
        assertEquals(listOf("h2", "http/1.1"), tls["alpn"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `user rules map to the right matcher and action`() {
        val json = build(node(), rules = listOf(
            TunnelRoutingRule("a", RoutingMatchKind.DOMAIN_SUFFIX, ".example.com", RoutingAction.DIRECT),
            TunnelRoutingRule("b", RoutingMatchKind.DOMAIN_KEYWORD, "openai", RoutingAction.PROXY),
            TunnelRoutingRule("c", RoutingMatchKind.IP_CIDR, "8.8.8.0/24", RoutingAction.BLOCK),
            TunnelRoutingRule("d", RoutingMatchKind.PORT, "8000-9000", RoutingAction.PROXY),
        ))
        val rules = routeRules(json).drop(2) // the two forced rules
        assertEquals("example.com", rules[0]["domain_suffix"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(TunnelConfigBuilder.DIRECT_TAG, rules[0]["outbound"]!!.jsonPrimitive.content)
        assertEquals("openai", rules[1]["domain_keyword"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(TunnelConfigBuilder.PROXY_TAG, rules[1]["outbound"]!!.jsonPrimitive.content)
        assertEquals("8.8.8.0/24", rules[2]["ip_cidr"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(TunnelConfigBuilder.BLOCK_TAG, rules[2]["outbound"]!!.jsonPrimitive.content)
        assertEquals("8000:9000", rules[3]["port_range"]!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `disabled rules are not emitted`() {
        val json = build(node(), rules = listOf(
            TunnelRoutingRule("a", RoutingMatchKind.DOMAIN_KEYWORD, "x", RoutingAction.BLOCK, enabled = false),
        ))
        assertEquals(2, routeRules(json).size)
    }

    @Test
    fun `a single port goes to port and never to port_range`() {
        // `port_range: ["443"]` is a configuration the engine refuses to load ("bad port range"),
        // which took the whole tunnel down for one rule.
        val json = build(node(), rules = listOf(
            TunnelRoutingRule("a", RoutingMatchKind.PORT, "443", RoutingAction.DIRECT),
        ))
        val rule = routeRules(json).last()
        assertEquals("443", rule["port"]!!.jsonArray.single().jsonPrimitive.content)
        assertFalse(rule.containsKey("port_range"))
    }

    @Test
    fun `an unparsable or out-of-range port rule is skipped rather than emitted as garbage`() {
        val json = build(node(), rules = listOf(
            TunnelRoutingRule("a", RoutingMatchKind.PORT, "not-a-port", RoutingAction.DIRECT),
            TunnelRoutingRule("b", RoutingMatchKind.PORT, "70000", RoutingAction.DIRECT),
            TunnelRoutingRule("c", RoutingMatchKind.PORT, "9000-8000", RoutingAction.DIRECT),
            TunnelRoutingRule("d", RoutingMatchKind.PORT, "1-2-3", RoutingAction.DIRECT),
        ))
        // Only the two forced rules survive: a rule with no matcher would read as "match all".
        assertEquals(2, routeRules(json).size)
        assertTrue(routeRules(json).none { it.containsKey("port_range") || it.containsKey("port") })
    }

    @Test
    fun `default rules send every adapted vendor endpoint direct`() {
        val rules = TunnelConfigBuilder.defaultRules()
        assertTrue(rules.all { it.action == RoutingAction.DIRECT })
        assertTrue(rules.all { it.kind == RoutingMatchKind.DOMAIN_SUFFIX })
        assertTrue(rules.any { it.value == "api.deepseek.com" })
        assertTrue(rules.any { it.value == "dashscope.aliyuncs.com" })
        assertTrue(rules.none { it.value.startsWith(".") })
    }

    @Test
    fun `carried transports are exactly the ones this build can emit`() {
        // P0-2: a transport outside this set is refused by the controller rather than dropped from
        // the outbound, because a dropped transport is a tunnel that starts and then fails silently.
        listOf("", "tcp", "ws", "grpc", "http", "h2", " WS ").forEach {
            assertTrue("expected carried: '$it'", TunnelConfigBuilder.carriesTransport(it))
        }
        listOf("quic", "httpupgrade", "xhttp", "kcp").forEach {
            assertFalse("expected refused: '$it'", TunnelConfigBuilder.carriesTransport(it))
        }
    }

    @Test
    fun `the engine is never told to bind outbound sockets to an interface`() {
        // `auto_detect_interface` makes the core bind every dial to the default interface, which on
        // Android needs a socket `VpnService.protect` this app never has: every provider then failed
        // with "SOCKS server general failure" while the node worked in other clients (43, §一).
        val route = build(node()).getValue("route").jsonObject
        assertFalse(route.containsKey("auto_detect_interface"))
        assertFalse(route.containsKey("default_interface"))
    }

    @Test
    fun `generated config round-trips through the parser that the engine uses`() {
        // The engine parses this JSON; a config that our own reader cannot read is a config that
        // will be rejected at start with no way to tell the user why.
        val text = TunnelConfigBuilder.build(node(security = "tls", sni = "a.com"), 1080)
        assertTrue(Json.parseToJsonElement(text) is JsonObject)
    }
}
