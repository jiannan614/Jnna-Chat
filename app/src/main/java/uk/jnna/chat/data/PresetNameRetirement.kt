package uk.jnna.chat.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Startup rename for preset records an earlier build saved under a name this build no longer shows.
 *
 * A preset's display name is not just a label: choosing a preset stores a custom provider under that
 * name, and the base URL, endpoint resolution, model list and keys are all saved against it. When the
 * rows were shortened (`Gemini (Google)` → `Gemini`), an install that had already added the preset
 * would otherwise be left with a record no row recognises. [retire] moves such a record onto the new
 * name in a single edit, so an interrupted launch can never leave the record renamed but its keys
 * behind.
 *
 * The stable [CustomProviderConfig.id] never moves, so the record's model identity survives; the old
 * name is kept as a legacy name so references an earlier export wrote against it still resolve until
 * the Room rewrite in `ProviderRegistry.ensureStarted` succeeds.
 */
internal class PresetNameRetirement(
    private val json: Json,
) {

    private class Rename(
        val provider: CustomProviderConfig,
        val replacement: String,
        val survivor: CustomProviderConfig?,
    ) {
        /** True when a record this build keeps already owns [replacement]. */
        val collides: Boolean get() = survivor != null
    }

    /**
     * Rewrites [prefs] in place and returns the `old name → destination id` pairs the caller must
     * replay onto Room. An empty list means there was nothing to do and [prefs] was not touched.
     */
    fun retire(prefs: MutablePreferences): List<CustomProviderIdentityMigration> {
        val decoded = runCatching {
            json.decodeFromString<List<CustomProviderConfig>>(prefs[CUSTOM_PROVIDERS_JSON] ?: "[]")
        }.getOrNull() ?: return emptyList()

        val byName = decoded.associateByTo(linkedMapOf(), CustomProviderConfig::name)
        val renames = decoded.mapNotNull { provider ->
            val replacement = CustomProviderNamePolicy.legacyPresetReplacement(provider.name)
                ?: return@mapNotNull null
            Rename(provider, replacement, survivor = byName[replacement])
        }
        if (renames.isEmpty()) return emptyList()

        renames.filter { !it.collides }.forEach { rename ->
            byName[rename.replacement] = rename.provider.copy(name = rename.replacement)
        }
        val droppedNames = renames.filter { it.collides }
            .mapTo(linkedSetOf()) { it.provider.name }

        val completed = mutableListOf<CustomProviderIdentityMigration>()
        val renamedProviders = decoded.mapNotNull { provider ->
            val rename = renames.firstOrNull { it.provider.providerId == provider.providerId }
            if (rename == null) return@mapNotNull provider
            // Two records cannot share a name. The one the current row displays wins, and the old
            // one leaves its name on the survivor so its references still resolve.
            if (rename.collides) {
                completed += CustomProviderIdentityMigration(provider.name, rename.survivor!!.providerId)
                return@mapNotNull null
            }
            completed += CustomProviderIdentityMigration(provider.name, provider.providerId)
            provider.copy(
                name = rename.replacement,
                legacyNames = (provider.legacyNames + provider.name)
                    .filterNotTo(linkedSetOf()) { it == provider.providerId },
            )
        }
        val providers = renamedProviders.map { provider ->
            val inherited = renames.filter { it.collides && it.replacement == provider.name }
                .mapTo(linkedSetOf()) { it.provider.name }
            if (inherited.isEmpty()) {
                provider
            } else {
                provider.copy(
                    legacyNames = (provider.legacyNames + inherited)
                        .filterNotTo(linkedSetOf()) { it == provider.providerId },
                )
            }
        }
        if (providers != decoded) {
            prefs[CUSTOM_PROVIDERS_JSON] = json.encodeToString(providers)
        }

        renames.forEach { rename ->
            // A survivor's own settings win; a plain rename carries the old record's across.
            renameProviderKeyedPreferences(prefs, rename.provider.name, rename.replacement, rename.collides)
            if (!rename.collides) {
                renameApiKeys(prefs, rename.provider.name, rename.replacement)
            }
        }
        return completed.distinct()
    }

    /**
     * Moves every preference stored under a provider *name* from [oldName] to [newName].
     *
     * These are the keys the provider record itself is keyed by. Model ids inside the model
     * preferences are keyed by the stable id and are deliberately left alone. The old entries are
     * always removed; [onlyIfMissing] decides whether the new name receives them or keeps its own.
     */
    private fun renameProviderKeyedPreferences(
        prefs: MutablePreferences,
        oldName: String,
        newName: String,
        onlyIfMissing: Boolean,
    ) {
        renameInJsonMap<String>(prefs, PROVIDER_BASE_URLS, oldName, newName, onlyIfMissing)
        renameInJsonMap<CustomEndpointResolution>(
            prefs,
            CUSTOM_ENDPOINT_RESOLUTIONS_JSON,
            oldName,
            newName,
            onlyIfMissing,
        )
        renameInJsonMap<List<String>>(prefs, AVAILABLE_MODELS_JSON, oldName, newName, onlyIfMissing)
        renameInJsonMap<String>(prefs, ACTIVE_API_KEY_IDS_JSON, oldName, newName, onlyIfMissing)
    }

    /** One key of a JSON-encoded map moves to its new name; [onlyIfMissing] never overwrites. */
    private inline fun <reified T> renameInJsonMap(
        prefs: MutablePreferences,
        key: Preferences.Key<String>,
        oldName: String,
        newName: String,
        onlyIfMissing: Boolean,
    ) {
        val raw = prefs[key] ?: return
        val map = runCatching { json.decodeFromString<MutableMap<String, T>>(raw) }.getOrNull() ?: return
        if (oldName !in map) return
        val value = map.remove(oldName)!!
        if (!(onlyIfMissing && newName in map)) map[newName] = value
        prefs[key] = json.encodeToString(map)
    }

    /**
     * The keys themselves, rewritten inside the same edit as the record they belong to.
     *
     * A decryption or parse failure leaves the stored blob untouched (fail-preserving): a rename
     * must never wipe keys because the Keystore hiccuped once.
     */
    private fun renameApiKeys(prefs: MutablePreferences, oldName: String, newName: String) {
        val rawKeys = prefs[API_KEYS_JSON] ?: return
        val decrypted = runCatching { uk.jnna.chat.util.SecretCrypto.decrypt(rawKeys) }
            .getOrDefault(rawKeys)
        val keys = runCatching { json.decodeFromString<List<ApiKeyEntry>>(decrypted) }
            .getOrNull() ?: return
        val renamed = keys.map { entry ->
            if (entry.provider == oldName) entry.copy(provider = newName) else entry
        }
        if (renamed != keys) {
            prefs[API_KEYS_JSON] = uk.jnna.chat.util.SecretCrypto.encrypt(json.encodeToString(renamed))
        }
    }
}
