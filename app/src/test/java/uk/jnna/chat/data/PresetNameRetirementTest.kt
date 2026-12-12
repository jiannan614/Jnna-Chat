package uk.jnna.chat.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uk.jnna.chat.util.SecretCrypto

/**
 * The startup rename that lifts a record saved under a retired preset name onto the name this build
 * shows.
 *
 * The risk it exists for is concrete: the preset rows were shortened from `Gemini (Google)` to
 * `Gemini`, and the display name is the key the record, its base URL, its model list and its keys are
 * stored under. Without the rename an upgrading install keeps a record no row recognises; with a
 * sloppy rename it loses a key or two records end up sharing one name.
 */
class PresetNameRetirementTest {

    /**
     * Keys are stored through [SecretCrypto], which needs the Android Keystore. Under a JVM test the
     * cipher is replaced by the identity so the rename is exercised on the plaintext list, exactly
     * as the archive test does.
     */
    @Before
    fun stubSecretCrypto() {
        mockkObject(SecretCrypto)
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>() }
    }

    @After
    fun restoreSecretCrypto() {
        unmockkObject(SecretCrypto)
    }

    @Test
    fun `a record under a retired preset name moves with every name-keyed setting`() = runTest {
        val dataStore = InMemoryPreferencesDataStore(
            emptyPreferences().toMutablePreferences().apply {
                this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(
                    listOf(CustomProviderConfig(name = "Gemini (Google)", protocol = CustomEndpointProtocol.GOOGLE, id = STABLE_ID)),
                )
                this[PROVIDER_BASE_URLS] = json.encodeToString(mapOf("Gemini (Google)" to BASE_URL))
                this[AVAILABLE_MODELS_JSON] = json.encodeToString(mapOf("Gemini (Google)" to MODELS))
                this[ACTIVE_API_KEY_IDS_JSON] = json.encodeToString(mapOf("Gemini (Google)" to "key-1"))
                this[API_KEYS_JSON] = json.encodeToString(
                    listOf(ApiKeyEntry(id = "key-1", name = "work", key = "sk-test", provider = "Gemini (Google)")),
                )
                this[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] = json.encodeToString(
                    mapOf(
                        "Gemini (Google)" to CustomEndpointResolution(
                            protocol = CustomEndpointProtocol.GOOGLE,
                            configuredBaseUrl = BASE_URL,
                            effectiveBaseUrl = "$BASE_URL/v1beta",
                        ),
                    ),
                )
            },
        )

        val store = SettingsModelPreferenceStore(dataStore, json)
        val migrations = store.retireLegacyPresetNames()

        assertEquals(listOf(CustomProviderIdentityMigration("Gemini (Google)", STABLE_ID)), migrations)
        val provider = store.customProviders.first().single()
        assertEquals("Gemini", provider.name)
        assertEquals(STABLE_ID, provider.id)
        assertTrue("the old name must keep old model references resolving", "Gemini (Google)" in provider.legacyNames)
        assertEquals(mapOf("Gemini" to BASE_URL), store.providerBaseUrls.first())
        assertEquals(mapOf("Gemini" to MODELS), store.availableModels.first())
        assertEquals(mapOf("Gemini" to "key-1"), store.activeApiKeyIds.first())
        assertEquals(listOf("Gemini"), store.apiKeys.first().map { it.provider })
        assertEquals("/v1beta", store.customEndpointResolutions.first().getValue("Gemini").effectiveBaseUrl.takeLast(7))
    }

    @Test
    fun `a second launch has nothing left to do`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, json)
        store.saveCustomProviders(
            listOf(CustomProviderConfig(name = "Claude (Anthropic)", protocol = CustomEndpointProtocol.ANTHROPIC)),
        )

        assertTrue(store.retireLegacyPresetNames().isNotEmpty())
        val before = dataStore.data.first()
        assertTrue(store.retireLegacyPresetNames().isEmpty())
        assertEquals(before, dataStore.data.first())
    }

    @Test
    fun `a record already under the new name wins and keeps its own keys`() = runTest {
        val dataStore = InMemoryPreferencesDataStore(
            emptyPreferences().toMutablePreferences().apply {
                this[CUSTOM_PROVIDERS_JSON] = json.encodeToString(
                    listOf(
                        CustomProviderConfig(name = "Claude (Anthropic)", protocol = CustomEndpointProtocol.ANTHROPIC, id = OLD_ID),
                        CustomProviderConfig(name = "Claude", protocol = CustomEndpointProtocol.ANTHROPIC, id = NEW_ID),
                    ),
                )
                this[AVAILABLE_MODELS_JSON] = json.encodeToString(
                    mapOf("Claude (Anthropic)" to listOf("stale-model"), "Claude" to listOf("fresh-model")),
                )
            },
        )

        val store = SettingsModelPreferenceStore(dataStore, json)
        val migrations = store.retireLegacyPresetNames()

        // The old name's references follow the survivor, which is the record the row displays.
        assertEquals(listOf(CustomProviderIdentityMigration("Claude (Anthropic)", NEW_ID)), migrations)
        val providers = store.customProviders.first()
        assertEquals(listOf("Claude"), providers.map { it.name })
        assertEquals(NEW_ID, providers.single().id)
        assertTrue("Claude (Anthropic)" in providers.single().legacyNames)
        assertEquals(listOf("fresh-model"), store.availableModels.first().getValue("Claude"))
    }

    @Test
    fun `a hand-named provider that happens to use a vendor suffix is left alone`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, json)
        // A name the user typed themselves is their own choice; only the built-in presets are renamed.
        store.saveCustomProviders(listOf(CustomProviderConfig(name = "Gemini (Google)")))
        assertTrue(store.retireLegacyPresetNames().isNotEmpty())

        val remaining = store.customProviders.first().single()
        assertEquals("Gemini", remaining.name)
        assertNull(
            "a name this build never shipped must not be treated as a preset alias",
            CustomProviderNamePolicy.legacyPresetReplacement("My Gemini (Google)"),
        )
    }

    @Test
    fun `the retired name no longer blocks creating the new one`() {
        // Before the rename commits, the old record still exists: creating the new preset row must
        // not be refused because of it.
        assertTrue(
            CustomProviderNamePolicy.hasConflict(
                name = "Gemini",
                existingNames = listOf("Gemini (Google)"),
            ).not(),
        )
        // A genuinely different duplicate is still a conflict.
        assertTrue(
            CustomProviderNamePolicy.hasConflict(
                name = "Gemini",
                existingNames = listOf("gemini"),
            ),
        )
    }

    @Test
    fun `every shipped preset name is unique and has a replacement that is itself a preset`() {
        val names = ProtocolProviderPresets.displayNames + ProtocolProviderPresets.renamedFrom.keys
        assertEquals(names.size, names.distinctBy { it.lowercase() }.size)
        ProtocolProviderPresets.renamedFrom.forEach { (retired, current) ->
            assertTrue("$retired must point at a live preset name", current in ProtocolProviderPresets.displayNames)
        }
        assertEquals("Gemini", ProtocolProviderPresets.renamedFrom["Gemini (Google)"])
        assertEquals("Claude", ProtocolProviderPresets.renamedFrom["Claude (Anthropic)"])
        assertEquals("Grok", ProtocolProviderPresets.renamedFrom["Grok (xAI)"])
        assertEquals("GPT", ProtocolProviderPresets.renamedFrom["OpenAI GPT"])
    }

    private companion object {
        const val STABLE_ID = "custom-provider-3f0d4a1e-9c5b-4a6d-8e2f-1b7c9d0a5e34"
        const val OLD_ID = "custom-provider-11111111-2222-4333-8444-555555555555"
        const val NEW_ID = "custom-provider-66666666-7777-4888-8999-aaaaaaaaaaaa"
        const val BASE_URL = "https://generativelanguage.googleapis.com"
        val MODELS = listOf("gemini-3.8-flash")
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

/** Minimal in-memory DataStore, matching the one the model-preference tests already use. */
private class InMemoryPreferencesDataStore(
    initial: Preferences = emptyPreferences(),
) : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)

    override val data: Flow<Preferences> = state

    override suspend fun updateData(
        transform: suspend (t: Preferences) -> Preferences,
    ): Preferences = mutex.withLock {
        transform(state.value).also { state.value = it }
    }
}
