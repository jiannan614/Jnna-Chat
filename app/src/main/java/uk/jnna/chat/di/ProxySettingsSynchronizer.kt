package uk.jnna.chat.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.util.DebugLog

/**
 * Tthe bridge between the stored proxy settings and the live HTTP engine.
 *
 * The engine ([HttpClient.setProxy]) and the persistence (seven `proxy*` keys, importable from an
 * old backup) both survived; what was deleted was this synchroniser and the settings page, which
 * left `setProxy()` with **zero callers** — a proxy that is configured, exported, restored and then
 * silently ignored. This class restores the missing link and nothing else: no engine change, no new
 * key, no migration.
 *
 * Two rules it must never break:
 *
 *  - **Invalid means direct, not broken.** A blank host, a port outside `1..65535` or the switch
 *    being off calls `setProxy(null)`. A half-configured proxy must not be applied, because a
 *    request that cannot reach the proxy looks exactly like a dead network.
 *  - **Bypass is additive safety.** The stored list is used as the user wrote it, and the loopback
 *    and private ranges are always kept (design decision): a user who turns on a proxy must still reach a
 *    local Ollama, and sending `127.0.0.1` through a remote proxy fails in a way that reads as
 *    "the app is broken".
 */
class ProxySettingsSynchronizer(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val apply: (HttpClient.ProxyConfig?) -> Unit = HttpClient::setProxy,
    /**
     * True while the in-app tunnel owns the single proxy slot (design decision).
     *
     * The engine and the manual proxy settings cannot both be in force — `HttpClient` has one proxy
     * configuration — so while a tunnel is running a settings change is recorded but not applied.
     * Applying it would silently knock the tunnel off, and the user would see "my node stopped"
     * with no action of theirs to explain it.
     */
    private val isSuspended: () -> Boolean = { false },
) {

    fun start() {
        scope.launch {
            // Seven flows means the vararg overload of `combine`; the array is read positionally
            // rather than destructured, because the element type is the common supertype.
            val flows: Array<Flow<Any?>> = arrayOf(
                settings.proxyEnabled,
                settings.proxyType,
                settings.proxyHost,
                settings.proxyPort,
                settings.proxyUsername,
                settings.proxyPassword,
                settings.proxyBypass,
            )
            combine(*flows) { values: Array<Any?> ->
                resolve(
                    enabled = values[0] as Boolean,
                    type = values[1] as String,
                    host = values[2] as String,
                    port = values[3] as String,
                    username = values[4] as String,
                    password = values[5] as String,
                    bypass = values[6] as String,
                )
            }.collect { config ->
                if (isSuspended()) return@collect
                runCatching { apply(config) }
                    .onFailure { failure ->
                        // Never let a proxy apply failure take the process down: a request that goes
                        // out direct is recoverable, a crashed app is not.
                        DebugLog.e("ProxySettings", "Failed to apply proxy configuration", failure)
                    }
            }
        }
    }

    /**
     * Applies the stored settings right now, outside the flow.
     *
     * Used when the tunnel hands the proxy slot back : nothing about the settings changed, so
     * the flow has no reason to emit again, and leaving the slot empty would drop a manual proxy the
     * user still has switched on.
     */
    fun reapply() {
        scope.launch {
            val flows: Array<Flow<Any?>> = arrayOf(
                settings.proxyEnabled,
                settings.proxyType,
                settings.proxyHost,
                settings.proxyPort,
                settings.proxyUsername,
                settings.proxyPassword,
                settings.proxyBypass,
            )
            val values = combine(*flows) { it: Array<Any?> -> it }.first()
            runCatching {
                apply(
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
            }.onFailure { failure ->
                DebugLog.e("ProxySettings", "Failed to re-apply proxy configuration", failure)
            }
        }
    }

    companion object {
        /** Loopback and RFC1918 ranges, always bypassed (design decision). */
        val MANDATORY_BYPASS = listOf(
            "localhost",
            "127.0.0.1",
            "::1",
            "10.0.0.0/8",
            "172.16.0.0/12",
            "192.168.0.0/16",
        )

        /** Pure, so the whole decision table is unit-testable without a DataStore or a socket. */
        fun resolve(
            enabled: Boolean,
            type: String,
            host: String,
            port: String,
            username: String,
            password: String,
            bypass: String,
        ): HttpClient.ProxyConfig? {
            if (!enabled) return null
            val cleanHost = host.trim()
            val cleanPort = port.trim().toIntOrNull()
            if (cleanHost.isEmpty() || cleanPort == null || cleanPort !in 1..65535) return null
            val proxyType = if (type.trim().lowercase().startsWith("socks")) {
                HttpClient.ProxyType.SOCKS
            } else {
                HttpClient.ProxyType.HTTP
            }
            return HttpClient.ProxyConfig(
                type = proxyType,
                host = cleanHost,
                port = cleanPort,
                username = username.trim(),
                password = password,
                bypass = mergeBypass(bypass),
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
