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
 * [[TunnelNode] + routing rules → a sing-box configuration.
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
     * Builds the whole configuration.
     *
     * @param listenPort the local SOCKS port the engine binds (the controller picks a free one).
     * @param rules user rules, applied in order after the forced ones.
     */
    fun build(
        node: TunnelNode,
        listenPort: Int,
        rules: List<TunnelRoutingRule> = emptyList(),
    ): String {
        val root = buildJsonObject {
            putJsonObject("log") { put("level", "warn") }
            putJsonArray("inbounds") { add(socksInbound(listenPort)) }
            putJsonArray("outbounds") {
                add(proxyOutbound(node))
                add(directOutbound())
                add(blockOutbound())
            }
            putJsonObject("route") {
                put("final", PROXY_TAG)
                put("auto_detect_interface", true)
                putJsonArray("rules") {
                    forcedDirectRules().forEach(::add)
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
    private fun proxyOutbound(node: TunnelNode): JsonObject = buildJsonObject {
        put("tag", PROXY_TAG)
        put("server", node.host)
        put("server_port", node.port)
        when (node.type) {
            TunnelType.VLESS -> {
                put("type", "vless")
                put("uuid", node.credential)
                if (node.flow.isNotEmpty()) put("flow", node.flow)
                // VLESS has no encryption of its own; the URI's `encryption=none` is informational.
                put("packet_encoding", "xudp")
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
        tls(node)?.let { put("tls", it) }
        transport(node)?.let { put("transport", it) }
    }

    /** https://sing-box.sagernet.org/configuration/shared/tls/ */
    private fun tls(node: TunnelNode): JsonObject? {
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
            val fingerprint = node.uTLSFingerprint.ifEmpty {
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
        // tcp / quic / unknown: nothing to add, and an unknown transport must not be guessed at.
        else -> null
    }

    /**
     * The rules that are not the user's to remove (design decision, carried into design decision).
     *
     * Loopback and the three private ranges always go direct. The reason is unchanged from the HTTP
     * proxy bypass: a local Ollama endpoint reached through a remote node is a request that cannot
     * arrive, and the user would see it as "the app broke my local model".
     */
    private fun forcedDirectRules(): List<JsonObject> = listOf(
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
        buildJsonObject {
            putJsonArray("domain_suffix") { add(".local") }
            put("outbound", DIRECT_TAG)
        },
    )

    /** https://sing-box.sagernet.org/configuration/route/rule/ */
    private fun ruleJson(rule: TunnelRoutingRule): JsonObject = buildJsonObject {
        val value = rule.value.trim()
        var matched = true
        when (rule.kind) {
            RoutingMatchKind.DOMAIN_SUFFIX -> putJsonArray("domain_suffix") { add(value.removePrefix(".")) }
            RoutingMatchKind.DOMAIN_KEYWORD -> putJsonArray("domain_keyword") { add(value) }
            RoutingMatchKind.IP_CIDR -> putJsonArray("ip_cidr") { add(value) }
            RoutingMatchKind.PORT -> {
                // A port rule whose text is not a port is dropped rather than emitted as an empty
                // matcher: an empty `port_range` would match nothing and look like a rule that is
                // simply never hit, which is the one failure the user cannot see.
                val range = value.split('-').mapNotNull { it.trim().toIntOrNull() }
                when (range.size) {
                    1 -> putJsonArray("port_range") { add(range[0].toString()) }
                    2 -> putJsonArray("port_range") { add("${range[0]}-${range[1]}") }
                    else -> matched = false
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
     * The rules shipped out of the box: every vendor endpoint this app has already adapted
     * goes direct, because "国产直连、海外走隧道" is the whole point of in-app routing.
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
