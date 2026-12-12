package uk.jnna.chat.data

import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.util.Base64

/** Which tunnel protocol a URI speaks. */
@Serializable
enum class TunnelType { VLESS, SHADOWSOCKS, TROJAN }

/**
 * One parsed tunnel node (G19).
 *
 * [raw] is always kept: it is the only thing that can be copied back out byte-for-byte, and a node
 * whose fields we could not fully understand must still be exportable to an external client.
 * [unparsableFields] is what makes "we could not read this part" visible instead of silently
 * dropping it (决定 E).
 */
@Serializable
data class TunnelNode(
    val type: TunnelType,
    val name: String,
    val host: String,
    val port: Int,
    /** UUID for VLESS, password for Trojan / Shadowsocks. */
    val credential: String,
    val security: String = "",
    val sni: String = "",
    val transport: String = "",
    val path: String = "",
    val flow: String = "",
    /** Shadowsocks method, or the VLESS/Trojan `encryption` value when present. */
    val method: String = "",
    /**
     * REALITY public key (`pbk`) — without it a REALITY node cannot be dialled at all, which is
     * why it is a field of its own and not a note in [unparsableFields] (T-E1).
     */
    val publicKey: String = "",
    /** REALITY short id (`sid`); empty is legal and means "no short id". */
    val shortId: String = "",
    /** uTLS fingerprint (`fp`), e.g. `chrome` — the TLS ClientHello disguise. */
    val uTLSFingerprint: String = "",
    /** ALPN list exactly as written in the URI (comma separated). */
    val alpn: String = "",
    /** WS/HTTP Host header (`host`), distinct from [sni]. */
    val wsHost: String = "",
    /** gRPC service name (`serviceName`). */
    val grpcServiceName: String = "",
    /** Shadowsocks plugin name (`plugin` before the first `;`). */
    val pluginMethod: String = "",
    /** Shadowsocks plugin options (everything after the first `;`). */
    val pluginOpts: String = "",
    /** `allowInsecure=1` / `insecure=1` — a node that must skip certificate verification. */
    val allowInsecure: Boolean = false,
    /** Everything the parser could not make sense of; empty means fully understood. */
    val unparsableFields: List<String> = emptyList(),
    val raw: String,
) {
    /** Same node, for import de-duplication: endpoint plus the secret that proves it is ours. */
    val dedupeKey: String get() = "${type.name}|${host.lowercase()}:$port|$credential"
}

/** The result of parsing one line: a node, or the reason it is not one. */
sealed interface TunnelParseResult {
    data class Parsed(val node: TunnelNode) : TunnelParseResult

    /** Never thrown: a malformed URI is a value, not an exception (决定 E). */
    data class Failed(val raw: String, val reason: String) : TunnelParseResult
}

/**
 * G19: VLESS / Shadowsocks / Trojan URI parsing.
 *
 * Scope is deliberately parsing and management only (决定 B): the app never carries this traffic
 * itself — that would need an embedded Xray/sing-box core, i.e. native `.so` code, which the
 * architecture forbids. What the user gets is a node list they can copy into an external client.
 *
 * Parsing is **lenient** on purpose: the ecosystem is full of relay-generated URIs with missing or
 * odd parameters, and a parser that refuses them would lose a node the user just pasted. Anything
 * unreadable is reported in [TunnelNode.unparsableFields] with the raw text preserved, rather than
 * thrown away or guessed at.
 */
object TunnelUriParser {

    /** Parses one URI. Blank input is not a node and never throws. */
    fun parse(input: String): TunnelParseResult {
        val raw = input.trim()
        if (raw.isEmpty()) return TunnelParseResult.Failed(raw, "Empty line")
        val scheme = raw.substringBefore("://", "").lowercase()
        return when (scheme) {
            "vless" -> parseUserInfoForm(raw, TunnelType.VLESS)
            "trojan" -> parseUserInfoForm(raw, TunnelType.TROJAN)
            "ss" -> parseShadowsocks(raw)
            else -> TunnelParseResult.Failed(raw, "Unsupported scheme: ${scheme.ifEmpty { "none" }}")
        }
    }

    /** Parses many lines (paste / share text); blank lines and comments are skipped. */
    fun parseAll(text: String): List<TunnelParseResult> =
        text.lines()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .map(::parse)

    // vless://uuid@host:port?params#name  and  trojan://password@host:port?params#name
    private fun parseUserInfoForm(raw: String, type: TunnelType): TunnelParseResult {
        val unparsable = mutableListOf<String>()
        val withoutScheme = raw.substringAfter("://")
        val fragment = withoutScheme.substringAfter('#', "")
        val beforeFragment = withoutScheme.substringBefore('#')
        val authority = beforeFragment.substringBefore('?')
        val query = beforeFragment.substringAfter('?', "")

        val userInfo = authority.substringBefore('@', "")
        val hostPort = authority.substringAfter('@', "")
        if (userInfo.isEmpty()) unparsable += "credential"
        // `host` alone and `host:port` must not be confused: a URI with no colon has a host and no
        // port at all, and reading the host as empty would report the wrong field as broken.
        val hasPort = hostPort.contains(':')
        val host = if (hasPort) hostPort.substringBeforeLast(':') else hostPort
        val portText = if (hasPort) hostPort.substringAfterLast(':') else ""
        val port = portText.toIntOrNull()
        if (port == null || port !in 1..65535) {
            // A port we cannot trust is the one thing we refuse outright: everything else can be
            // shown with a warning, but a wrong port silently produces a node that never connects.
            return TunnelParseResult.Failed(raw, "Unusable port: ${portText.ifEmpty { "missing" }}")
        }
        if (host.isEmpty()) return TunnelParseResult.Failed(raw, "No host")

        val params = parseQuery(query, unparsable)
        return TunnelParseResult.Parsed(
            TunnelNode(
                type = type,
                name = decode(fragment).ifEmpty { "$host:$port" },
                host = host.trim('[', ']'),
                port = port,
                credential = decode(userInfo),
                security = params["security"].orEmpty(),
                sni = params["sni"].orEmpty(),
                transport = params["type"].orEmpty(),
                path = params["path"].orEmpty(),
                flow = params["flow"].orEmpty(),
                method = params["encryption"].orEmpty(),
                publicKey = params["pbk"].orEmpty(),
                shortId = params["sid"].orEmpty(),
                uTLSFingerprint = params["fp"].orEmpty(),
                alpn = params["alpn"].orEmpty(),
                wsHost = params["host"].orEmpty(),
                grpcServiceName = params["serviceName"].orEmpty(),
                allowInsecure = params.isTruthy("allowInsecure") || params.isTruthy("insecure"),
                unparsableFields = unparsable,
                raw = raw,
            ),
        )
    }

    // ss://base64(method:password)@host:port?plugin=...#name   (SIP002)
    // ss://base64(method:password@host:port)#name              (legacy, whole payload encoded)
    private fun parseShadowsocks(raw: String): TunnelParseResult {
        val unparsable = mutableListOf<String>()
        val withoutScheme = raw.substringAfter("://")
        val fragment = withoutScheme.substringAfter('#', "")
        val beforeFragment = withoutScheme.substringBefore('#')
        val authority = beforeFragment.substringBefore('?')
        val query = beforeFragment.substringAfter('?', "")

        if (!authority.contains('@')) {
            // Legacy form: the entire payload is base64.
            val decoded = decodeBase64(authority)
            if (decoded == null) {
                return TunnelParseResult.Failed(raw, "Payload is not base64")
            }
            val userInfo = decoded.substringBefore('@', "")
            val hostPort = decoded.substringAfter('@', "")
            val host = hostPort.substringBeforeLast(':', "")
            val port = hostPort.substringAfterLast(':', "").toIntOrNull()
            if (host.isEmpty() || port == null || port !in 1..65535) {
                return TunnelParseResult.Failed(raw, "Unusable host or port in legacy payload")
            }
            val method = userInfo.substringBefore(':', "")
            val password = userInfo.substringAfter(':', "")
            if (method.isEmpty() || password.isEmpty()) unparsable += "method/password"
            return TunnelParseResult.Parsed(
                TunnelNode(
                    type = TunnelType.SHADOWSOCKS,
                    name = decode(fragment).ifEmpty { "$host:$port" },
                    host = host,
                    port = port,
                    credential = password,
                    method = method,
                    unparsableFields = unparsable,
                    raw = raw,
                ),
            )
        }

        val userInfoRaw = authority.substringBefore('@')
        val hostPort = authority.substringAfter('@')
        val host = hostPort.substringBeforeLast(':', "")
        val port = hostPort.substringAfterLast(':', "").toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) {
            return TunnelParseResult.Failed(raw, "Unusable host or port")
        }
        val userInfo = decodeBase64(userInfoRaw) ?: decode(userInfoRaw)
        val method = userInfo.substringBefore(':', "")
        val password = userInfo.substringAfter(':', "")
        if (method.isEmpty() || password.isEmpty()) unparsable += "method/password"

        // The plugin parameter is a nested `<name>;opt=val` blob (T-E1): split into name and options
        // so a config generator can decide what to do with it, instead of carrying it as a path.
        val params = parseQuery(query, unparsable)
        val plugin = params["plugin"].orEmpty()
        return TunnelParseResult.Parsed(
            TunnelNode(
                type = TunnelType.SHADOWSOCKS,
                name = decode(fragment).ifEmpty { "$host:$port" },
                host = host.trim('[', ']'),
                port = port,
                credential = password,
                method = method,
                pluginMethod = plugin.substringBefore(';', ""),
                pluginOpts = plugin.substringAfter(';', ""),
                unparsableFields = unparsable,
                raw = raw,
            ),
        )
    }

    /**
     * The query keys this parser understands (T-E1).
     *
     * Anything outside this set is reported in [TunnelNode.unparsableFields] instead of being
     * dropped in silence: with an engine in the picture a parameter we ignored is a connection that
     * fails for a reason the user cannot see, and "we did not understand this" is more useful than
     * a node that looks clean and does not work.
     */
    private val KNOWN_PARAMS = setOf(
        // identity / TLS
        "security", "sni", "fp", "alpn", "allowInsecure", "insecure", "encryption",
        // REALITY
        "pbk", "sid", "spx",
        // transport
        "type", "path", "host", "serviceName", "headerType", "mode", "seed",
        // VLESS / Trojan
        "flow", "extra",
        // Shadowsocks
        "plugin",
    )

    private fun Map<String, String>.isTruthy(key: String): Boolean =
        this[key]?.trim()?.lowercase() in setOf("1", "true", "yes")

    private fun parseQuery(query: String, unparsable: MutableList<String>): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val key = pair.substringBefore('=')
            val value = pair.substringAfter('=', "")
            if (key.isEmpty()) {
                unparsable += "query:$pair"
                continue
            }
            val decodedKey = decode(key)
            if (decodedKey !in KNOWN_PARAMS) {
                unparsable += "query:$decodedKey"
                continue
            }
            // 45: `pbk`/`sid` are opaque identifiers, not prose. Whitespace and quotes can be picked up
            // on the way through a chat client or a QR screenshot, and a single stray character is a
            // different REALITY key — so they are cleaned by rule instead of being trusted as typed.
            result[decodedKey] = if (decodedKey == "pbk" || decodedKey == "sid") {
                decodeIdentifier(value)
            } else {
                decode(value)
            }
        }
        return result
    }

    /**
     * URL-decoding is best effort: a stray `%` must not throw away a usable node.
     *
     * `+` is escaped first because a share link's `pbk` is base64, whose standard alphabet contains
     * `+`; `URLDecoder` would otherwise turn it into a space and hand the core a different REALITY
     * public key — a node that then fails every handshake with `reality verification failed` (44).
     */
    private fun decode(text: String): String = runCatching {
        URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
    }.getOrDefault(text)

    /**
     * 45: identifier cleanup for `pbk` / `sid`.
     *
     * Rule order matters: unquote first (a quoted value ends with `"` which is not part of the key),
     * then drop every whitespace (base64 and hex never contain any, and a wrapped paste inserts them),
     * then URL-decode. Case is never touched — base64 is case-sensitive, and lower-casing a key is
     * indistinguishable from a wrong key at the server.
     */
    internal fun decodeIdentifier(raw: String): String {
        val decoded = decode(raw.trim())
        return decoded.trim('"', '\'', '“', '”', '‘', '’').filterNot(Char::isWhitespace).trim()
    }

    private fun decodeBase64(text: String): String? {
        val cleaned = text.trim().replace('-', '+').replace('_', '/')
        if (cleaned.isEmpty()) return null
        val padded = when (cleaned.length % 4) {
            0 -> cleaned
            else -> cleaned + "=".repeat(4 - cleaned.length % 4)
        }
        return runCatching { String(Base64.getDecoder().decode(padded), Charsets.UTF_8) }.getOrNull()
    }
}
