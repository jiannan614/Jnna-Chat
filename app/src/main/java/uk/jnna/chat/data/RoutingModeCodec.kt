package uk.jnna.chat.data

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The persisted shape of the per-provider egress choice, kept pure so it can be asserted (43).
 *
 * Three things live here instead of in the DataStore wrapper because each of them has a failure mode
 * only a test can keep honest: folding the 42 build's boolean `switches` into the three-way `modes`
 * without losing a choice, keeping a custom provider's key alive across a rename, and dropping a
 * deleted provider's key instead of letting it be inherited by the next one created.
 */
internal object RoutingModeCodec {

    private val json = Json { ignoreUnknownKeys = true }
    private val modeMap = MapSerializer(String.serializer(), String.serializer())
    private val boolMap = MapSerializer(String.serializer(), Boolean.serializer())

    fun decode(modesRaw: String?, legacyRaw: String?): Map<String, ProviderRoute> {
        val stored = if (modesRaw.isNullOrBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString(modeMap, modesRaw) }
                .getOrDefault(emptyMap())
                .mapNotNull { (key, value) ->
                    runCatching { ProviderRoute.valueOf(value) }.getOrNull()?.let { key to it }
                }
                .toMap()
        }
        if (stored.isNotEmpty()) return stored
        // 42 stored `{"DeepSeek": true}` keyed by display name; true meant the tunnel.
        val legacy = if (legacyRaw.isNullOrBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString(boolMap, legacyRaw) }.getOrDefault(emptyMap())
        }
        return legacy.filterValues { it }.mapValues { ProviderRoute.TUNNEL }
    }

    fun encode(modes: Map<String, ProviderRoute>): String =
        json.encodeToString(modeMap, modes.mapValues { it.value.name })

    fun withMode(modes: Map<String, ProviderRoute>, key: String, route: ProviderRoute): Map<String, ProviderRoute> {
        val next = modes.toMutableMap()
        if (route == ProviderRoute.DIRECT) next.remove(key) else next[key] = route
        return next
    }

    fun rename(modes: Map<String, ProviderRoute>, oldKey: String, newKey: String): Map<String, ProviderRoute> {
        if (oldKey == newKey) return modes
        val next = modes.toMutableMap()
        next.remove(oldKey)?.let { next[newKey] = it }
        return next
    }

    /** Drops `custom:` keys whose provider no longer exists; preset keys are left alone. */
    fun retainCustom(modes: Map<String, ProviderRoute>, existingIds: Set<String>): Map<String, ProviderRoute> {
        val allowed = existingIds.mapTo(mutableSetOf()) { ProviderRoutingPolicy.customKey(it) }
        return modes.filterKeys { key -> !key.startsWith("custom:") || key in allowed }
    }
}
