package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal val Context.providerRoutingDataStore by preferencesDataStore(name = "provider_routing")

/**
 * How each provider leaves the device: direct, through the tunnel, or through the user's own proxy.
 *
 * Default is "nothing stored" = every provider direct, which is also what an upgraded install sees.
 * Only the user's explicit choices are stored, keyed by **provider identity** (2026-12-11, §二):
 * `custom:<stable id>` for a self-added provider, `preset:<display name>` for a built-in or preset
 * one. That is what makes a custom provider's choice survive a rename — the key does not move — and
 * makes it disappear with the provider instead of leaking onto whatever is created next.
 *
 * The 42 build stored `switches` as a boolean map keyed by display name; [RoutingModeCodec.decode]
 * folds that map into the new one (`true` → tunnel) so an upgraded install keeps its choices, and the
 * first write drops the old key.
 */
class ProviderRoutingStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    val modes: Flow<Map<String, ProviderRoute>> = context.providerRoutingDataStore.data.map { preferences ->
        RoutingModeCodec.decode(preferences[MODES_KEY], preferences[LEGACY_SWITCHES_KEY])
    }

    val localProxy: Flow<LocalProxyConfig?> = context.providerRoutingDataStore.data.map { preferences ->
        decodeLocalProxy(preferences[LOCAL_PROXY_KEY])
    }

    /** True once the one-time explanation of this page has been shown and dismissed. */
    val hintSeen: Flow<Boolean> = context.providerRoutingDataStore.data.map { preferences ->
        preferences[HINT_SEEN_KEY] == true
    }

    suspend fun modesNow(): Map<String, ProviderRoute> = modes.first()

    suspend fun localProxyNow(): LocalProxyConfig? = localProxy.first()

    suspend fun hintSeenNow(): Boolean = hintSeen.first()

    suspend fun markHintSeen() {
        context.providerRoutingDataStore.edit { preferences ->
            preferences[HINT_SEEN_KEY] = true
        }
    }

    suspend fun setMode(key: String, route: ProviderRoute) {
        if (key.isBlank()) return
        context.providerRoutingDataStore.edit { preferences ->
            val current = RoutingModeCodec.decode(preferences[MODES_KEY], preferences[LEGACY_SWITCHES_KEY])
            preferences[MODES_KEY] = RoutingModeCodec.encode(RoutingModeCodec.withMode(current, key, route))
            // The legacy map is folded into `modes` above; keeping it would re-apply old choices after
            // the user has changed them.
            preferences.remove(LEGACY_SWITCHES_KEY)
        }
    }

    /** Keeps a preset provider's choice when its key moves (custom providers keep theirs by id). */
    suspend fun renameProvider(oldKey: String, newKey: String) {
        if (oldKey.isBlank() || newKey.isBlank() || oldKey == newKey) return
        context.providerRoutingDataStore.edit { preferences ->
            val current = RoutingModeCodec.decode(preferences[MODES_KEY], preferences[LEGACY_SWITCHES_KEY])
            preferences[MODES_KEY] = RoutingModeCodec.encode(RoutingModeCodec.rename(current, oldKey, newKey))
            preferences.remove(LEGACY_SWITCHES_KEY)
        }
    }

    /**
     * Forgets every custom provider key that no longer exists (§二: 删除供应商时开关记录一并清除).
     */
    suspend fun retainCustomKeys(existingIds: Set<String>) {
        context.providerRoutingDataStore.edit { preferences ->
            val current = RoutingModeCodec.decode(preferences[MODES_KEY], preferences[LEGACY_SWITCHES_KEY])
            val next = RoutingModeCodec.retainCustom(current, existingIds)
            if (next.size != current.size) {
                preferences[MODES_KEY] = RoutingModeCodec.encode(next)
            }
        }
    }

    /**
     * 52: moves a choice stored under a preset key onto the key that provider actually runs under.
     *
     * Called right after the identity map is published, so a selection made against the old preset
     * row starts being read by the request path instead of sitting in the table unread.
     */
    suspend fun adoptPresetKeys(identities: Map<String, String>) {
        if (identities.isEmpty()) return
        context.providerRoutingDataStore.edit { preferences ->
            val current = RoutingModeCodec.decode(preferences[MODES_KEY], preferences[LEGACY_SWITCHES_KEY])
            val next = RoutingModeCodec.adoptPresetKeys(current, identities)
            if (next != current) {
                preferences[MODES_KEY] = RoutingModeCodec.encode(next)
                preferences.remove(LEGACY_SWITCHES_KEY)
            }
        }
    }

    suspend fun setLocalProxy(config: LocalProxyConfig?) {
        context.providerRoutingDataStore.edit { preferences ->
            if (config == null || !config.isUsable) {
                preferences.remove(LOCAL_PROXY_KEY)
            } else {
                preferences[LOCAL_PROXY_KEY] = json.encodeToString(LocalProxyConfig.serializer(), config)
            }
        }
    }

    /**
     * 48: drops the old routing-page endpoint after it has been copied into the network page's
     * settings.
     *
     * The two copies could only drift apart — the routing page wrote this one, the network page wrote
     * `settings.proxy*`, and the request path read whichever had been published last. One parameter
     * set means one place to look, so this key goes away once its contents are carried over.
     */
    suspend fun clearLocalProxy() {
        context.providerRoutingDataStore.edit { preferences -> preferences.remove(LOCAL_PROXY_KEY) }
    }

    private fun decodeLocalProxy(raw: String?): LocalProxyConfig? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(LocalProxyConfig.serializer(), raw) }
            .getOrNull()
            ?.takeIf { it.isUsable }
    }

    private companion object {
        val MODES_KEY = stringPreferencesKey("modes")
        val LEGACY_SWITCHES_KEY = stringPreferencesKey("switches")
        val LOCAL_PROXY_KEY = stringPreferencesKey("local_proxy")
        val HINT_SEEN_KEY = booleanPreferencesKey("hint_seen")
    }
}
