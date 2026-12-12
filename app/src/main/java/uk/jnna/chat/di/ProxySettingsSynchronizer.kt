package uk.jnna.chat.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.data.LocalProxyConfig
import uk.jnna.chat.data.LocalProxyKind
import uk.jnna.chat.data.ProviderRoutingPolicy
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.util.DebugLog

/**
 * G18 / 48: the one bridge between the network page's proxy fields and the live routing layer.
 *
 * **48 merged two proxies into one.** There used to be two independent configurations: seven
 * `settings.proxy*` keys that were applied to every request through a global proxy slot, and a
 * separate `ProviderRoutingStore.local_proxy` used only by the per-provider 走本地代理 option. Two
 * parameters for one proxy meant the routing page could say "走本地代理" while the network page's
 * values were the ones actually in force — and neither page could see the other's answer.
 *
 * Now the network page owns the parameters, and this class feeds them into
 * [ProviderRoutingPolicy] (the decision layer) and [HttpClient.setLocalProxy] (the client), so the
 * three-way choice and the endpoint can never disagree.
 *
 * Two rules it must never break:
 *
 *  - **Invalid means unavailable, not broken.** A blank host or a port outside `1..65535` makes the
 *    local proxy unusable; the policy then refuses 走本地代理 with a sentence the user can act on
 *    instead of dialing something that cannot answer.
 *  - **Bypass is additive safety.** Loopback and the private ranges are always kept (决定 F): a user
 *    who points a provider at their own proxy must still reach a local Ollama.
 */
class ProxySettingsSynchronizer(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val apply: (LocalProxyConfig?, List<String>) -> Unit = { config, bypass ->
        HttpClient.setLocalProxy(config, bypass)
    },
) {

    fun start() {
        scope.launch {
            // Seven flows means the vararg overload of `combine`; the array is read positionally
            // rather than destructured, because the element type is the common supertype.
            combine(*flows()) { values: Array<Any?> ->
                resolve(
                    enabled = values[0] as Boolean,
                    type = values[1] as String,
                    host = values[2] as String,
                    port = values[3] as String,
                    username = values[4] as String,
                    password = values[5] as String,
                    bypass = values[6] as String,
                )
            }.collect { resolved -> publish(resolved) }
        }
    }

    /**
     * Applies the stored settings right now, outside the flow.
     *
     * Kept for callers that have just written a value and need the engine in step before the next
     * request, without waiting for the DataStore emission.
     */
    fun reapply() {
        scope.launch {
            val values = combine(*flows()) { it: Array<Any?> -> it }.first()
            publish(
                resolve(
                    enabled = values[0] as Boolean,
                    type = values[1] as String,
                    host = values[2] as String,
                    port = values[3] as String,
                    username = values[4] as String,
                    password = values[5] as String,
                    bypass = values[6] as String,
                ),
            )
        }
    }

    private fun flows(): Array<Flow<Any?>> = arrayOf(
        settings.proxyEnabled,
        settings.proxyType,
        settings.proxyHost,
        settings.proxyPort,
        settings.proxyUsername,
        settings.proxyPassword,
        settings.proxyBypass,
    )

    private fun publish(resolved: Resolved) {
        ProviderRoutingPolicy.updateLocalProxyEnabled(resolved.enabled)
        ProviderRoutingPolicy.updateLocalProxy(resolved.config)
        ProviderRoutingPolicy.updateLocalProxyBypass(resolved.bypass)
        runCatching { apply(resolved.config, resolved.bypass) }
            .onFailure { failure ->
                // Never let a proxy apply failure take the process down: a request that goes out
                // direct is recoverable, a crashed app is not.
                DebugLog.e("ProxySettings", "Failed to apply local proxy configuration", failure)
            }
    }

    /** What the settings mean once parsed: a config (or null), the switch, and the bypass list. */
    data class Resolved(
        val enabled: Boolean,
        val config: LocalProxyConfig?,
        val bypass: List<String>,
    )

    companion object {
        /** Loopback and RFC1918 ranges, always bypassed (决定 F). */
        val MANDATORY_BYPASS = listOf(
            "localhost",
            "127.0.0.1",
            "::1",
            "10.0.0.0/8",
            "172.16.0.0/12",
            "192.168.0.0/16",
        )

        /**
         * Pure, so the whole decision table is unit-testable without a DataStore or a socket.
         *
         * The proxy *type* is parsed here rather than in the UI: the stored value is `socks`/`http`,
         * and anything unrecognised stays HTTP, which is what the old field meant.
         */
        fun resolve(
            enabled: Boolean,
            type: String,
            host: String,
            port: String,
            username: String,
            password: String,
            bypass: String,
        ): Resolved {
            val merged = mergeBypass(bypass)
            if (!enabled) return Resolved(false, null, merged)
            val cleanHost = host.trim()
            val cleanPort = port.trim().toIntOrNull()
            if (cleanHost.isEmpty() || cleanPort == null || cleanPort !in 1..65535) {
                return Resolved(true, null, merged)
            }
            val kind = if (type.trim().lowercase().startsWith("socks")) {
                LocalProxyKind.SOCKS5
            } else {
                LocalProxyKind.HTTP
            }
            return Resolved(
                enabled = true,
                config = LocalProxyConfig(
                    kind = kind,
                    host = cleanHost,
                    port = cleanPort,
                    username = username.trim(),
                    password = password,
                ),
                bypass = merged,
            )
        }

        /**
         * The user's entries first (so an explicit `*` style entry keeps its meaning), then the
         * mandatory ones. Blank lines and stray spaces are dropped; duplicates are harmless because
         * the engine returns on the first match.
         */
        fun mergeBypass(bypass: String): List<String> {
            val user = bypass.split(',', '\n', '\r', ';', ' ')
                .map(String::trim)
                .filter(String::isNotEmpty)
            return (user + MANDATORY_BYPASS).distinct()
        }
    }
}
