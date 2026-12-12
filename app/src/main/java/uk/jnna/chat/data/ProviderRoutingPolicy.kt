package uk.jnna.chat.data

/** Which way a provider's traffic leaves the device. */
enum class ProviderRoute {
    DIRECT,
    TUNNEL,
    LOCAL_PROXY,
}

/**
 * Why a provider's chosen exit cannot be used right now.
 *
 * The page labels a row with it; [ProviderRoutingPolicy.resolve] raises from the same answer. The
 * codes are deliberately few: each one is a sentence the user can act on, not an error taxonomy.
 */
enum class EgressBlock {
    NONE,
    TUNNEL_NOT_RUNNING,
    LOCAL_PROXY_OFF,
    LOCAL_PROXY_INCOMPLETE,
}

/** Raised when a provider is set to the tunnel but the tunnel cannot carry its traffic. */
class TunnelRouteUnavailableException(message: String) : IllegalStateException(message)

/** Raised when a provider is set to a local proxy that is not configured or not usable. */
class LocalProxyUnavailableException(message: String) : IllegalStateException(message)

/** The kind of proxy a user's own SOCKS5 / HTTP proxy speaks. */
@kotlinx.serialization.Serializable
enum class LocalProxyKind {
    SOCKS5,
    HTTP,
}

/**
 * A proxy the user already runs (on the phone, or on the LAN), used as the third egress.
 *
 * [host] is kept unresolved on the wire exactly like the tunnel endpoint: the proxy resolves the
 * destination, so a provider's DNS never happens on this device while this route is in use.
 */
@kotlinx.serialization.Serializable
data class LocalProxyConfig(
    val kind: LocalProxyKind,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
) {
    val isUsable: Boolean
        get() = host.isNotBlank() && port in 1..65535

    /** Stable identity for client caching: same endpoint and credentials → same client. */
    val cacheKey: String
        get() = "$kind|$host|$port|$username|$password"
}

/**
 * What one provider will actually do, and why — the sentence the diagnostics export prints.
 *
 * [explicit] separates "the user chose this" from "this is what happens when nobody chose", which is
 * the difference between a setting that is broken and a default that is doing its job.
 *
 * 52 added the three fields a 隧道选过却不生效 report needs: the **storage key** the runtime name was
 * mapped to, the **mode stored under that key**, and whether the name is registered at all. When the
 * page wrote `preset:Gemini (Google)` and the request looked up `custom:custom-provider-<uuid>`, the
 * export could only say "直连" — the two keys were never both in one line.
 */
data class EgressDecision(
    val provider: String,
    val route: ProviderRoute,
    val explicit: Boolean,
    val detail: String,
    val key: String = "",
    val storedMode: ProviderRoute? = null,
    val identityFound: Boolean = false,
)

/**
 * The single place that answers "how does this provider leave the device?".
 *
 * **48: explicit choices are absolute, and the default is no longer "whatever the global proxy slot
 * happens to hold".** Until 47 the tunnel installed itself into `HttpClient`'s one proxy slot, so
 * every request whose provider was set to 直连 still left through the tunnel — the setting looked
 * accepted and did nothing. Now:
 *
 *  - a provider the user gave a route to uses exactly that route, and an unavailable route raises
 *    instead of silently going direct;
 *  - a provider with no stored choice is **direct**, always. 51 removed the "follow the default
 *    exit" rule: turning the tunnel on used to reroute every provider the user never touched, so the
 *    same untouched provider reached the internet three different ways depending on two switches two
 *    screens away. Nothing here changes when the tunnel starts, stops or switches nodes — the only
 *    thing that changes a provider's route is that provider's own three-way choice;
 *  - local endpoints (loopback, private ranges, `.local` style LAN names) never leave the device.
 *
 * Modes are stored by **provider identity**, not by display name: a custom provider keeps its choice
 * across a rename and across an endpoint change, because the runtime name is mapped onto the same key
 * by [updateIdentities]. Built-in and preset providers use a `preset:` key, custom ones `custom:<id>`.
 */
object ProviderRoutingPolicy {

    @Volatile private var modes: Map<String, ProviderRoute> = emptyMap()

    /** runtime provider name → routing key (stable for the life of the provider). */
    @Volatile private var identities: Map<String, String> = emptyMap()

    @Volatile private var tunnelReadyFlag: Boolean = false

    @Volatile private var localProxy: LocalProxyConfig? = null

    /** The "使用本地代理" master switch. Off means the third egress is not available at all. */
    @Volatile private var localProxyEnabledFlag: Boolean = false

    @Volatile private var localProxyBypass: List<String> = emptyList()

    fun updateModes(next: Map<String, ProviderRoute>) {
        modes = next
    }

    fun updateIdentities(next: Map<String, String>) {
        identities = next
    }

    /** Called by the tunnel controller: true once a node is up and its local SOCKS port answers. */
    fun updateTunnelReady(ready: Boolean) {
        tunnelReadyFlag = ready
    }

    fun isTunnelReady(): Boolean = tunnelReadyFlag

    fun updateLocalProxy(config: LocalProxyConfig?) {
        localProxy = config?.takeIf { it.isUsable }
    }

    /** 48: the network page's master switch, the same one that gates the default route. */
    fun updateLocalProxyEnabled(enabled: Boolean) {
        localProxyEnabledFlag = enabled
    }

    fun isLocalProxyEnabled(): Boolean = localProxyEnabledFlag

    /** 48: the addresses that must not go through the local proxy (loopback/LAN always included). */
    fun updateLocalProxyBypass(entries: List<String>) {
        localProxyBypass = entries
    }

    fun localProxyBypassEntries(): List<String> = localProxyBypass

    fun localProxyConfig(): LocalProxyConfig? = localProxy

    /** The routing key a runtime provider name resolves to. */
    fun keyOf(providerId: String): String = identities[providerId] ?: providerId

    /** True when this runtime name is registered, i.e. its key came from [updateIdentities]. */
    fun isRegistered(providerId: String?): Boolean =
        !providerId.isNullOrBlank() && identities.containsKey(providerId)

    /**
     * Every running provider as `runtime name → routing key`, in registration order.
     *
     * 52: this — not a table of presets — is what the connection section lists. The page used to
     * draw one row per preset with a `preset:<display name>` key, while a provider created from that
     * preset runs under `custom:custom-provider-<uuid>`; the row and the request never shared a key,
     * so the choice was written where nothing reads it.
     */
    fun identityEntries(): Map<String, String> = identities.toMap()

    /**
     * Stored choices that no running provider points at — a choice that exists but can never be read.
     *
     * Printed in the diagnostics export, because an orphaned key is exactly what "I selected the
     * tunnel and it still goes direct" looks like from the inside.
     */
    fun orphanModeKeys(): Set<String> {
        val live = identities.values.toSet()
        return modes.keys.filterNot { it in live }.toSet()
    }

    /** Stable key for a custom provider, so its mode survives renames and endpoint edits. */
    fun customKey(stableId: String): String = "custom:$stableId"

    fun presetKey(displayName: String): String = "preset:$displayName"

    /** The user's stored choice for this provider, or null when nobody chose. */
    fun explicitModeOf(providerId: String?): ProviderRoute? {
        if (providerId.isNullOrBlank()) return null
        return modes[keyOf(providerId)]
    }

    fun modeOf(providerId: String?): ProviderRoute {
        if (providerId.isNullOrBlank()) return ProviderRoute.DIRECT
        return explicitModeOf(providerId) ?: ProviderRoute.DIRECT
    }

    /**
     * Why the provider's own choice cannot be carried out right now, or [EgressBlock.NONE].
     *
     * The page asks this per row so a chosen-but-unavailable exit is visible on the card before a
     * request is ever made, and [resolve] raises from the same answer — one rule, two readers.
     */
    fun blockOf(providerId: String?, baseUrl: String? = null): EgressBlock {
        if (providerId.isNullOrBlank()) return EgressBlock.NONE
        if (isLocalEndpoint(baseUrl)) return EgressBlock.NONE
        return when (explicitModeOf(providerId) ?: ProviderRoute.DIRECT) {
            ProviderRoute.DIRECT -> EgressBlock.NONE
            ProviderRoute.TUNNEL -> if (tunnelReadyFlag) EgressBlock.NONE else EgressBlock.TUNNEL_NOT_RUNNING
            ProviderRoute.LOCAL_PROXY -> when {
                !localProxyEnabledFlag -> EgressBlock.LOCAL_PROXY_OFF
                localProxy?.isUsable != true -> EgressBlock.LOCAL_PROXY_INCOMPLETE
                else -> EgressBlock.NONE
            }
        }
    }

    fun isSwitchedOn(providerId: String): Boolean = modeOf(providerId) == ProviderRoute.TUNNEL

    fun switchedOnProviderIds(): Set<String> =
        modes.filterValues { it == ProviderRoute.TUNNEL }.keys

    /**
     * Resolve the route for one provider. [baseUrl] is used only to keep loopback and private-range
     * endpoints on the device; it never decides the route for a public endpoint.
     */
    fun resolve(providerId: String?, baseUrl: String? = null): ProviderRoute {
        if (providerId.isNullOrBlank()) return ProviderRoute.DIRECT
        if (isLocalEndpoint(baseUrl)) return ProviderRoute.DIRECT
        return when (explicitModeOf(providerId) ?: ProviderRoute.DIRECT) {
            ProviderRoute.DIRECT -> ProviderRoute.DIRECT
            ProviderRoute.TUNNEL -> {
                if (!tunnelReadyFlag) {
                    throw TunnelRouteUnavailableException(
                        "「$providerId」已设为走隧道，但隧道当前不可用。启用一个可用节点，或把这家供应商改回直连。"
                    )
                }
                ProviderRoute.TUNNEL
            }
            ProviderRoute.LOCAL_PROXY -> {
                val config = localProxy
                if (!localProxyEnabledFlag || config == null || !config.isUsable) {
                    throw LocalProxyUnavailableException(
                        "「$providerId」已设为走本地代理，但本地代理没有开启或还没填好地址和端口。" +
                            "在「网络与代理」里打开它并填好地址，或把这家供应商改回直连。"
                    )
                }
                ProviderRoute.LOCAL_PROXY
            }
        }
    }

    /**
     * The same decision as [resolve], in a form the diagnostics export can print: the provider's own
     * choice is reported as such, a defaulted route says so, and an unavailable route keeps its
     * reason instead of throwing.
     */
    fun explain(providerId: String?, baseUrl: String? = null): EgressDecision {
        val name = providerId ?: "(未命名请求)"
        if (providerId.isNullOrBlank()) {
            return EgressDecision(
                provider = name,
                route = ProviderRoute.DIRECT,
                explicit = false,
                detail = "没有供应商身份，按直连",
                key = "",
                storedMode = null,
                identityFound = false,
            )
        }
        val key = keyOf(providerId)
        val registered = identities.containsKey(providerId)
        val stored = modes[key]
        if (isLocalEndpoint(baseUrl)) {
            return EgressDecision(
                provider = name,
                route = ProviderRoute.DIRECT,
                explicit = false,
                detail = "本机或局域网地址，始终直连",
                key = key,
                storedMode = stored,
                identityFound = registered,
            )
        }
        val explicit = stored
        return try {
            val route = resolve(providerId, baseUrl)
            EgressDecision(
                provider = name,
                route = route,
                explicit = explicit != null,
                detail = when {
                    explicit != null -> "按这家供应商的选择"
                    !registered -> "未登记的分流键：没有选择记在这个名字上，按直连"
                    else -> "未单独设置，默认直连"
                },
                key = key,
                storedMode = stored,
                identityFound = registered,
            )
        } catch (failure: IllegalStateException) {
            EgressDecision(
                provider = name,
                route = explicit ?: ProviderRoute.DIRECT,
                explicit = true,
                detail = "无法按设置出去：" + (failure.message ?: "原因未知"),
                key = key,
                storedMode = stored,
                identityFound = registered,
            )
        }
    }

    /**
     * True when [baseUrl] points at this device or the local network, which is why that provider can
     * never leave the device. Exposed so the connection page can label such a row instead of
     * offering a choice that would do nothing.
     */
    fun isLocalBaseUrl(baseUrl: String?): Boolean = isLocalEndpoint(baseUrl)

    private fun isLocalEndpoint(baseUrl: String?): Boolean {
        val host = hostOf(baseUrl) ?: return false
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h == "0.0.0.0") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal")) return true
        if (!h.contains('.')) return true
        if (h.startsWith("127.")) return true
        if (h.startsWith("10.") || h.startsWith("192.168.")) return true
        if (h.startsWith("172.")) {
            val second = h.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            return second in 16..31
        }
        return false
    }

    private fun hostOf(baseUrl: String?): String? {
        val raw = baseUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val withoutScheme = raw.substringAfter("://", raw)
        val authority = withoutScheme.substringBefore('/')
        val hostPort = authority.substringAfter('@')
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
        return host.ifBlank { null }
    }
}
