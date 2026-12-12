package uk.jnna.chat.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * T-E2: [TunnelNode] + routing rules → a sing-box configuration.
 *
 * Pure function on purpose: the engine is a native `.so` that no JVM test can load, so everything
 * that decides *what the engine is told* lives here where it can be asserted field by field. A
 * config that is wrong is a connection that fails with no error the user can read, which is exactly
 * the kind of bug a golden test catches and a device test discovers weeks later.
 *
 * Field names follow the sing-box configuration schema (https://sing-box.sagernet.org/configuration/);
 * each block notes the page it comes from. Only the shape this app can actually produce is emitted —
 * nothing is invented for a node whose URI did not carry it.
 */
object TunnelConfigBuilder {

    /** The tag every proxy outbound carries, and the tag the route's `final` points at. */
    const val PROXY_TAG = "proxy"
    const val DIRECT_TAG = "direct"
    const val BLOCK_TAG = "block"

    private val json = kotlinx.serialization.json.Json {
        prettyPrint = false
        encodeDefaults = true
    }

    /**
     * The `type=` values this build can carry end to end: the four it emits (`ws`, `grpc`, `http`,
     * plus the explicit `"http"`-family `h2`) and `tcp`/empty, which need no transport block at all.
     *
     * Anything else — `quic`, `httpupgrade`, `xhttp`, `kcp` — needs an engine feature the bundled
     * AAR does not compile in. Dropping it from the outbound does not fail the engine: it dials
     * plain TCP over the same TLS, so the tunnel reports "running" and every request through it
     * fails, which is the failure the user cannot attribute. [carriesTransport] is therefore the
     * single place both this generator and the controller consult before a node is used.
     */
    private val CARRIED_TRANSPORTS = setOf("", "tcp", "ws", "grpc", "http", "h2")

    /** Whether [transport] (a share link's `type=` value) is one this build can actually carry. */
    fun carriesTransport(transport: String): Boolean = transport.trim().lowercase() in CARRIED_TRANSPORTS

    /**
     * Builds the whole configuration.
     *
     * @param listenPort the local SOCKS port the engine binds (T-E4 picks a free one).
     * @param rules user rules, applied in order after the forced ones.
     */
    fun build(
        node: TunnelNode,
        listenPort: Int,
        rules: List<TunnelRoutingRule> = emptyList(),
        /**
         * 45: the combination to dial with, when the user is testing or has kept one. Null keeps the
         * node's own `fp` and the default packet encoding, i.e. exactly the 44 behaviour.
         */
        compat: TunnelCompatCombo? = null,
        /** 45: domains the user marked "直达" — they must bypass the tunnel as well as the proxy. */
        directDomains: List<String> = emptyList(),
    ): String {
        val root = buildJsonObject {
            putJsonObject("log") { put("level", "warn") }
            putJsonArray("inbounds") { add(socksInbound(listenPort)) }
            putJsonArray("outbounds") {
                add(proxyOutbound(node, compat))
                add(directOutbound())
                add(blockOutbound())
            }
            putJsonObject("route") {
                put("final", PROXY_TAG)
                // No `auto_detect_interface` on purpose (2026-12-11, 43).
                //
                // That flag makes the core bind every outbound socket to the default network
                // interface (`control.BindToInterfaceFunc`, see sing-box `route/network.go`), and on
                // Android binding to an interface needs the socket handed to `VpnService.protect` —
                // which this app never has, because it opens no TUN device. The platform hook
                // `usePlatformAutoDetectInterfaceControl` is consequently false here, so the core
                // takes the native-bind path, every dial fails with a permission error, and the only
                // thing the user sees is the SOCKS reply "general failure" on every provider at once.
                // A non-VPN in-app tunnel must dial through the OS default route instead.
                putJsonArray("rules") {
                    forcedDirectRules(directDomains).forEach(::add)
                    rules.filter { it.enabled }.forEach { rule ->
                        val json = ruleJson(rule)
                        if (json.isNotEmpty()) add(json)
                    }
                }
            }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    /** https://sing-box.sagernet.org/configuration/inbound/socks/ */
    private fun socksInbound(port: Int): JsonObject = buildJsonObject {
        put("type", "socks")
        put("tag", "socks-in")
        put("listen", "127.0.0.1")
        put("listen_port", port)
    }

    private fun directOutbound(): JsonObject = buildJsonObject {
        put("type", "direct")
        put("tag", DIRECT_TAG)
    }

    private fun blockOutbound(): JsonObject = buildJsonObject {
        put("type", "block")
        put("tag", BLOCK_TAG)
    }

    /**
     * https://sing-box.sagernet.org/configuration/outbound/vless/ · /shadowsocks/ · /trojan/
     *
     * The three protocols differ in credential and in which TLS knobs they accept, so each is
     * written from its own branch rather than from a shared template with optional fields: a
     * `uuid` on a Trojan outbound is a config the engine rejects at load.
     */
    private fun proxyOutbound(node: TunnelNode, compat: TunnelCompatCombo?): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("server", node.host)
        put("server_port", node.port)
        // The core's own default is 5 s per TCP connect. A cross-border node's handshake — REALITY
        // plus Vision on top of a lossy link — routinely needs longer, and a dial killed at 5 s looks
        // exactly like "the node is broken" (`dial tcp i/o timeout`) even though a retry would work.
        // 10 s is the value every client in this ecosystem ships as its connect budget; it is still
        // short enough that a genuinely dead node reports itself within one model-refresh attempt.
        put("connect_timeout", "10s")
        when (node.type) {
            TunnelType.VLESS -> {
                put("type", "vless")
                put("uuid", node.credential)
                if (node.flow.isNotEmpty()) put("flow", node.flow)
                // VLESS has no encryption of its own; the URI's `encryption=none` is informational.
                // 45: the value is a knob of the compatibility matrix, so a combination that leaves
                // it out really leaves the field out instead of sending the same config twice.
                val packet = compat?.packet?.value ?: "xudp"
                if (packet.isNotEmpty()) put("packet_encoding", packet)
            }
            TunnelType.TROJAN -> {
                put("type", "trojan")
                put("password", node.credential)
            }
            TunnelType.SHADOWSOCKS -> {
                put("type", "shadowsocks")
                put("method", node.method)
                put("password", node.credential)
                // SS plugins (obfs / v2ray-plugin) need an external binary the engine does not ship,
                // so the plugin is deliberately not emitted: a config that names a missing plugin
                // fails at start, while one that ignores it is at least an honest plain-SS tunnel.
            }
        }
        tls(node, compat)?.let { put("tls", it) }
        transport(node)?.let { put("transport", it) }
    }

    /** https://sing-box.sagernet.org/configuration/shared/tls/ */
    private fun tls(node: TunnelNode, compat: TunnelCompatCombo?): JsonObject? {
        val security = node.security.lowercase()
        val wantsTls = security == "tls" || security == "reality" || node.sni.isNotEmpty()
        if (!wantsTls) return null
        return buildJsonObject {
            put("enabled", true)
            if (node.sni.isNotEmpty()) put("server_name", node.sni)
            if (node.allowInsecure) put("insecure", true)
            if (node.alpn.isNotEmpty()) {
                putJsonArray("alpn") {
                    node.alpn.split(',').map(String::trim).filter(String::isNotEmpty).forEach(::add)
                }
            }
            // REALITY is layered on uTLS: the core refuses to dial a reality outbound whose TLS stack
            // is the standard one, so a node that omits `fp` still needs uTLS switched on. `chrome`
            // is what every client in this ecosystem falls back to when the share link is silent.
            // 45: an explicitly chosen combination wins over the link, which is the whole point of the
            // six-way test — the URI cannot express "the same node, but pretending to be Firefox".
            val fingerprint = compat?.fingerprint?.value ?: node.uTLSFingerprint.ifEmpty {
                if (security == "reality") "chrome" else ""
            }
            if (fingerprint.isNotEmpty()) {
                putJsonObject("utls") {
                    put("enabled", true)
                    put("fingerprint", fingerprint)
                }
            }
            if (security == "reality") {
                // https://sing-box.sagernet.org/configuration/shared/tls/#reality
                putJsonObject("reality") {
                    put("enabled", true)
                    put("public_key", node.publicKey)
                    if (node.shortId.isNotEmpty()) put("short_id", node.shortId)
                }
            }
        }
    }

    /** https://sing-box.sagernet.org/configuration/shared/v2ray-transport/ */
    private fun transport(node: TunnelNode): JsonObject? = when (node.transport.lowercase()) {
        "ws" -> buildJsonObject {
            put("type", "ws")
            if (node.path.isNotEmpty()) put("path", node.path)
            if (node.wsHost.isNotEmpty()) {
                putJsonObject("headers") { put("Host", node.wsHost) }
            }
        }
        "grpc" -> buildJsonObject {
            put("type", "grpc")
            if (node.grpcServiceName.isNotEmpty()) put("service_name", node.grpcServiceName)
        }
        "http", "h2" -> buildJsonObject {
            put("type", "http")
            if (node.path.isNotEmpty()) put("path", node.path)
            if (node.wsHost.isNotEmpty()) {
                putJsonArray("host") { add(node.wsHost) }
            }
        }
        // tcp / unknown: nothing to add, and an unknown transport must not be guessed at. A `type=`
        // outside CARRIED_TRANSPORTS never reaches this point in a running tunnel: the controller
        // refuses the node instead of dialling it as plain TCP (P0-2).
        else -> null
    }

    /**
     * The rules that are not the user's to remove (决定 F, carried into 决定 Z).
     *
     * Loopback and the three private ranges always go direct. The reason is unchanged from the HTTP
     * proxy bypass: a local Ollama endpoint reached through a remote node is a request that cannot
     * arrive, and the user would see it as "the app broke my local model".
     */
    private fun forcedDirectRules(directDomains: List<String>): List<JsonObject> = buildList {
        add(
            buildJsonObject {
                putJsonArray("ip_cidr") {
                    add("127.0.0.0/8")
                    add("10.0.0.0/8")
                    add("172.16.0.0/12")
                    add("192.168.0.0/16")
                    add("::1/128")
                    add("fc00::/7")
                }
                put("outbound", DIRECT_TAG)
            },
        )
        add(
            buildJsonObject {
                putJsonArray("domain_suffix") { add(".local") }
                put("outbound", DIRECT_TAG)
            },
        )
        // 45: the user's own "直达" domains. A suffix rule is the only kind that survives a provider
        // that resolves through a CDN — matching the exact host would miss api.example.com's siblings.
        directDomains.map(String::trim).filter(String::isNotEmpty).distinct().forEach { domain ->
            add(
                buildJsonObject {
                    putJsonArray("domain_suffix") { add(domain.removePrefix("*.")) }
                    put("outbound", DIRECT_TAG)
                },
            )
        }
    }

    /** https://sing-box.sagernet.org/configuration/route/rule/ */
    private fun ruleJson(rule: TunnelRoutingRule): JsonObject = buildJsonObject {
        val value = rule.value.trim()
        var matched = true
        when (rule.kind) {
            RoutingMatchKind.DOMAIN_SUFFIX -> putJsonArray("domain_suffix") { add(value.removePrefix(".")) }
            RoutingMatchKind.DOMAIN_KEYWORD -> putJsonArray("domain_keyword") { add(value) }
            RoutingMatchKind.IP_CIDR -> putJsonArray("ip_cidr") { add(value) }
            RoutingMatchKind.PORT -> {
                // sing-box has two fields here and neither of them is `port_range` with a bare
                // port: the range parser rejects any string without a `:` ("bad port range: 8080")
                // and the whole configuration is refused at start, so one mistyped rule took the
                // tunnel down. A single port goes to `port`, and the `8000-9000` the UI shows is
                // rewritten to the `8000:9000` the engine expects.
                val bounds = value.split('-').mapNotNull { it.trim().toIntOrNull() }
                val usable = bounds.size in 1..2 &&
                    bounds.all { it in 1..65535 } &&
                    (bounds.size == 1 || bounds[0] <= bounds[1])
                when {
                    // A rule whose text is not a port is dropped rather than emitted as an empty
                    // matcher: an empty matcher would match everything, the opposite of what the
                    // user wrote, and is the one failure the user cannot see.
                    !usable -> matched = false
                    bounds.size == 1 -> putJsonArray("port") { add(bounds[0]) }
                    else -> putJsonArray("port_range") { add("${bounds[0]}:${bounds[1]}") }
                }
            }
        }
        // An unmatched rule would still be emitted with its outbound and no matcher, which the
        // engine reads as "match everything" — the opposite of what the user wrote.
        if (!matched) return@buildJsonObject
        put("outbound", actionTag(rule.action))
    }

    private fun actionTag(action: RoutingAction): String = when (action) {
        RoutingAction.PROXY -> PROXY_TAG
        RoutingAction.DIRECT -> DIRECT_TAG
        RoutingAction.BLOCK -> BLOCK_TAG
    }

    /**
     * The rules shipped out of the box (T-E5): every vendor endpoint this app has already adapted
     * goes direct, because "OpenAI 兼容供应商直连、协议原生供应商走隧道" is the whole point of in-app routing.
     */
    fun defaultRules(): List<TunnelRoutingRule> = listOf(
        "api.deepseek.com",
        "api.hunyuan.cloud.tencent.com",
        "tokenhub.tencentmaas.com",
        "dashscope.aliyuncs.com",
        "ark.cn-beijing.volces.com",
        "api.moonshot.cn",
        "open.bigmodel.cn",
        "qianfan.baidubce.com",
        "spark-api-open.xf-yun.com",
        "api.minimaxi.com",
        "api.stepfun.com",
        "api.siliconflow.cn",
    ).mapIndexed { index, domain ->
        TunnelRoutingRule(
            id = "builtin-$index",
            kind = RoutingMatchKind.DOMAIN_SUFFIX,
            value = domain,
            action = RoutingAction.DIRECT,
        )
    }
}
