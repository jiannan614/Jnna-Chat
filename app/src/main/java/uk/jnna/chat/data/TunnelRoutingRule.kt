package uk.jnna.chat.data

import kotlinx.serialization.Serializable

/**
 * One user-visible routing rule (决定 Z / T-E5).
 *
 * A rule is deliberately dumb: one matcher, one action. Anything smarter (rule groups, geoip
 * databases, rule sets) belongs to the engine, and pulling it into the app would mean shipping and
 * updating data files this project has no business maintaining.
 */
@Serializable
data class TunnelRoutingRule(
    val id: String,
    val kind: RoutingMatchKind,
    /** The domain suffix / keyword, the CIDR, or the port as text — see [RoutingMatchKind]. */
    val value: String,
    val action: RoutingAction,
    val enabled: Boolean = true,
    /** Built-in rules can be disabled but never deleted (T-E5: 私网 DIRECT 强制不可删). */
    val locked: Boolean = false,
)

@Serializable
enum class RoutingMatchKind {
    /** `example.com` also matches `a.example.com`. */
    DOMAIN_SUFFIX,

    /** Substring match anywhere in the host. */
    DOMAIN_KEYWORD,

    /** IPv4/IPv6 CIDR, e.g. `10.0.0.0/8`. */
    IP_CIDR,

    /** A single port, or a range like `8000-9000`. */
    PORT,
}

@Serializable
enum class RoutingAction {
    /** Through the selected tunnel node. */
    PROXY,

    /** Straight out of the device. */
    DIRECT,

    /** Refused locally — no request leaves the app. */
    BLOCK,
}
