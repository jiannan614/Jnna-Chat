package uk.jnna.chat.data

import java.net.URI

/** Hosts that mean "this device": the only endpoints that may legitimately run without a key. */
private val KEYLESS_HOSTS = setOf(
    "127.0.0.1",
    "localhost",
    "::1",
    "[::1]",
    "0.0.0.0",
    "10.0.2.2", // host loopback as seen from the Android emulator
)

/** Best-effort host of an endpoint URL; null when it cannot be parsed. */
fun providerEndpointHost(baseUrl: String?): String? = runCatching {
    URI(baseUrl.orEmpty().trim()).host?.lowercase()
}.getOrNull()?.takeIf(String::isNotBlank)

/**
 * Whether this provider counts as configured only after an API key is stored.
 *
 * A Base URL alone is a *typed address*, not a usable provider: every cloud endpoint the app
 * ships with rejects requests without a key, so treating "URL filled in" as configured made the
 * list claim a provider was ready while every generation failed with 401. The one legitimate
 * exception is a keyless local endpoint — the "本地模型" group and loopback addresses, which is
 * how Ollama and an emulator-side server actually work.
 */
fun providerRequiresApiKey(providerName: String, baseUrl: String?): Boolean {
    if (providerName == LocalProviderPresets.ollama.displayName) return false
    val host = providerEndpointHost(baseUrl) ?: return true
    return host !in KEYLESS_HOSTS
}
