package uk.jnna.chat.data

/**
 * 48: the one-time hand-over of the routing page's proxy endpoint into the network page's settings.
 *
 * Until 48 two pages owned a copy of the same address: 分流页 wrote `ProviderRoutingStore.localProxy`
 * and 网络与代理 wrote `settings.proxy_*`, and the request path read whichever had been published last.
 * The settings copy is the one that survives — but only after anything the user typed on the routing
 * page has been carried across, because an address someone entered by hand is not ours to drop.
 *
 * The rule is deliberately conservative: the settings copy wins when it is already complete, and the
 * legacy value is only used to fill a gap. A half-migrated state (host from one, port from the other)
 * cannot be produced, since the hand-over is all-or-nothing.
 */
object LocalProxyMigration {

    /** The values to write into the settings copy. */
    data class Moved(
        val kind: String,
        val host: String,
        val port: Int,
        val username: String,
        val password: String,
    )

    fun plan(
        legacy: LocalProxyConfig?,
        currentHost: String,
        currentPort: String,
    ): Moved? {
        if (legacy == null || !legacy.isUsable) return null
        val hostFilled = currentHost.isNotBlank()
        val portFilled = currentPort.isNotBlank()
        if (hostFilled && portFilled) return null
        return Moved(
            kind = if (legacy.kind == LocalProxyKind.SOCKS5) "socks" else "http",
            host = legacy.host,
            port = legacy.port,
            username = legacy.username,
            password = legacy.password,
        )
    }
}
