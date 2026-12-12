package uk.jnna.chat.viewmodel
import uk.jnna.chat.data.repository.renameConfiguredProviderModelReferences

import uk.jnna.chat.api.DebugProvider
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ModelFetchEmptyResultException
import uk.jnna.chat.api.ModelFetchTimeoutException
import uk.jnna.chat.api.anthropic.AnthropicMessagesProvider
import uk.jnna.chat.api.google.GeminiGenerateContentProvider
import uk.jnna.chat.api.openai.CustomOpenAiProvider
import uk.jnna.chat.api.openai.DeepSeekProvider
import uk.jnna.chat.data.CustomEndpointProtocol
import uk.jnna.chat.data.CustomEndpointResolution
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.CustomProviderIdentityPolicy
import uk.jnna.chat.data.CustomProviderNamePolicy
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.canonicalCustomModelId
import uk.jnna.chat.data.ProtocolProviderPresets
import uk.jnna.chat.data.ProviderPresets
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.data.providerRequiresApiKey
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.util.Constants
import uk.jnna.chat.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

internal fun createCustomProvider(
    config: CustomProviderConfig,
    baseUrl: String,
): LlmProvider? {
    if (!CustomProviderNamePolicy.isAllowed(config.name)) return null
    return when (config.protocol) {
        CustomEndpointProtocol.OPENAI -> CustomOpenAiProvider(config.name, baseUrl)
        // Native Anthropic Messages protocol. Its endpoint path, auth header and SSE framing
        // are its own, so it is a sibling provider rather than an OpenAI-compatible dialect.
        CustomEndpointProtocol.ANTHROPIC -> AnthropicMessagesProvider(config.name, baseUrl)
        // Native Gemini generateContent protocol: the model is part of the path, the key
        // travels in x-goog-api-key and every frame is a whole GenerateContentResponse.
        CustomEndpointProtocol.GOOGLE -> GeminiGenerateContentProvider(config.name, baseUrl)
        CustomEndpointProtocol.UNKNOWN -> null
    }
}

internal fun prefixFetchedModels(
    providerName: String,
    customConfig: CustomProviderConfig?,
    modelNames: List<String>,
): List<String> {
    val providerReference = customConfig?.providerId ?: providerName
    return modelNames.map { "$providerReference:${it.removePrefix("models/")}" }
}

internal fun customEndpointBaseUrlCandidates(
    protocol: CustomEndpointProtocol,
    baseUrl: String?,
): List<String?> {
    if (baseUrl.isNullOrBlank()) return listOf(baseUrl)
    val normalized = baseUrl.trim().trimEnd('/')
    val resolver = uk.jnna.chat.api.BaseUrlResolver
    val unversioned = resolver.withoutTrailingVersion(normalized)
    return when (protocol) {
        CustomEndpointProtocol.OPENAI -> buildList {
            add(normalized)
            if (!resolver.hasVersionSegment(normalized)) {
                add(0, resolver.withV1(normalized))
            } else if (unversioned != null) {
                add(resolver.withV1(unversioned))
                add(unversioned)
            }
        }.distinct()
        CustomEndpointProtocol.GOOGLE,
        CustomEndpointProtocol.ANTHROPIC,
        // The native protocols take the URL exactly as the user wrote it. Guessing a version
        // segment would be wrong for one of them: Gemini's is `v1beta`, Anthropic's messages path
        // is built by its own provider, and neither is the OpenAI `/v1` convention.
        -> listOf(normalized)
        CustomEndpointProtocol.UNKNOWN -> emptyList()
    }
}

internal fun CustomEndpointResolution.matches(
    protocol: CustomEndpointProtocol,
    configuredBaseUrl: String,
): Boolean =
    this.protocol == protocol &&
        this.configuredBaseUrl.trim().trimEnd('/') == configuredBaseUrl.trim().trimEnd('/') &&
        effectiveBaseUrl.isNotBlank()

/** Pure policy boundary used by both production code and JVM tests. Missing providers fail shut. */
internal fun providerConfigurationIsValid(
    providerName: String,
    activeKey: String,
    registered: Boolean,
    builtIn: Boolean,
    effectiveBaseUrl: String?,
    debugProviderEnabled: Boolean = false,
): Boolean = when {
    providerName == Constants.PROVIDER_UNKNOWN -> false
    !registered -> false
    providerName == DebugProvider.PROVIDER_NAME -> debugProviderEnabled
    !builtIn -> !effectiveBaseUrl.isNullOrBlank() &&
        (activeKey.isNotBlank() || !providerRequiresApiKey(providerName, effectiveBaseUrl))
    else -> activeKey.isNotBlank()
}

/**
 * Owns the set of LLM providers — built-in plus user-defined custom OpenAI-compatible
 * ones — and all logic for resolving a model/provider to a concrete [LlmProvider]
 * instance, its effective base URL, and its configured/credentialed status.
 *
 * Extracted from [ChatViewModel] so provider lifecycle (registration, rename, delete,
 * credential reconciliation) and model discovery live in one cohesive place. The live
 * [all] map is shared by reference with the generation pipeline, so it is a
 * [ConcurrentHashMap]: mutated by the sync collectors while read on `Dispatchers.IO`
 * during generation.
 */
class ProviderRegistry(
    private val settings: SettingsRepository,
    private val conversations: ConversationRepository,
    private val scope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") appVersion: String = "?",
    /** Per-provider connection mode; null in tests that never route through the tunnel. */
    private val providerRoutingStore: uk.jnna.chat.data.ProviderRoutingStore? = null,
) {
    private val builtInProviders: Map<String, LlmProvider> = mapOf(
        Constants.PROVIDER_DEEPSEEK to DeepSeekProvider()
    )

    private val debugProvider = DebugProvider()

    // Declared as MutableMap so `in`/`contains` keep Map (containsKey) semantics (KT-18053).
    private val providers: MutableMap<String, LlmProvider> = ConcurrentHashMap(builtInProviders)
    private val runtimeEndpointResolutions = ConcurrentHashMap<String, CustomEndpointResolution>()
    private val initialCustomProviderSync = CompletableDeferred<Unit>()
    @Volatile
    private var syncStarted = false

    /** Live, thread-safe read view shared with normal provider synchronization and settings UI. */
    val all: Map<String, LlmProvider> get() = providers

    /** Immutable provider set captured for one generation admission. */
    fun generationSnapshot(): Map<String, LlmProvider> =
        if (isDebugProviderEnabled()) {
            providers.toMap() + (DebugProvider.PROVIDER_NAME to debugProvider)
        } else {
            providers.toMap()
        }

    private fun isDebugProviderEnabled(): Boolean =
        settings.developerOptionsEnabled.value && settings.debugModelEnabled.value

    fun isBuiltIn(name: String): Boolean =
        name == DebugProvider.PROVIDER_NAME || name in builtInProviders

    /**
     * Drops preset model lists that no stored key can use, once per process start.
     *
     * `CustomModelConfigurationController.seedDefaultModels` only stops *new* seeds. A record seeded
     * by an older build keeps its list across the upgrade, so the picker went on offering "Claude
     * opus" for a provider with no key and every selection failed with 401 — the same symptom the
     * gate fixed for fresh installs. Clearing here is also what the `/models` sync already does for
     * a skipped provider ([ProviderModelSyncController]), just earlier and without a network call.
     *
     * A keyless local endpoint (Ollama, loopback) keeps its list: there the models really are
     * usable without a key, which is why the "requires a key" policy is the only test applied.
     */
    suspend fun pruneUnusableModelLists() {
        val stored = settings.getAvailableModels()
        if (stored.isEmpty()) return
        val baseUrls = settings.getProviderBaseUrls()
        var pruned = false
        stored.forEach { (name, models) ->
            if (models.isEmpty()) return@forEach
            if (!settings.awaitActiveKey(name).isNullOrBlank()) return@forEach
            if (!providerRequiresApiKey(name, baseUrls[name] ?: fallbackBaseUrl(name))) return@forEach
            settings.saveAvailableModels(name, emptyList())
            pruned = true
        }
        if (!pruned) return
        // A cleared list must not stay "enabled": the enabled set is what the picker offers, and a
        // model id left enabled would keep a dead entry alive after its provider lost its list.
        val known = settings.getAvailableModels().values.flatten().toSet() + settings.customModels.value
        settings.setEnabledModels(settings.enabledModels.value.intersect(known))
    }

    /** Endpoint to judge "does this need a key" when the stored record itself has no Base URL. */
    private fun fallbackBaseUrl(providerName: String): String? =
        providers[providerName]?.defaultBaseUrl
            ?: ProviderPresets.byDisplayName(providerName)?.baseUrl
            ?: ProtocolProviderPresets.all
                .firstOrNull { it.displayName.equals(providerName.trim(), ignoreCase = true) }
                ?.baseUrl

    fun getInstance(name: String): LlmProvider = requireNotNull(getInstanceOrNull(name)) {
        "Provider is not registered: $name"
    }

    /** Null-tolerant lookup for UI reads: a settings page can recompose one frame after
     *  its provider was deleted, which must render gracefully, not crash. */
    fun getInstanceOrNull(name: String): LlmProvider? =
        if (name == DebugProvider.PROVIDER_NAME) {
            debugProvider.takeIf { isDebugProviderEnabled() }
        } else {
            providers[name]
        }

    fun getEffectiveBaseUrl(providerName: String): String? {
        if (providerName == DebugProvider.PROVIDER_NAME) return null
        val configuredBaseUrl = settings.providerBaseUrls.value[providerName]?.takeIf { it.isNotBlank() }
            // Built-ins fall back to their own endpoint too: a built-in provider has no settings
            // entry to store one, and every consumer here wants the URL the request really goes to
            // (the provider itself does `config.baseUrl ?: defaultBaseUrl`). Returning null made a
            // host-based vendor lookup read the built-in DeepSeek API as an unknown relay, which
            // silently dropped its hosted-search tool and hid the composer switch.
            ?: return providers[providerName]?.defaultBaseUrl
        val customConfig = settings.customProviders.value.firstOrNull { it.name == providerName }
            ?: return configuredBaseUrl
        val resolution = sequenceOf(
            runtimeEndpointResolutions[providerName],
            settings.customEndpointResolutions.value[providerName],
        ).filterNotNull().firstOrNull {
            it.matches(customConfig.protocol, configuredBaseUrl)
        }
        return resolution?.effectiveBaseUrl ?: configuredBaseUrl
    }

    fun isConfigured(providerName: String, activeKey: String): Boolean =
        providerConfigurationIsValid(
            providerName = providerName,
            activeKey = activeKey,
            registered = getInstanceOrNull(providerName) != null,
            builtIn = isBuiltIn(providerName),
            effectiveBaseUrl = getEffectiveBaseUrl(providerName),
            debugProviderEnabled = isDebugProviderEnabled(),
        )

    fun providerForModel(modelId: String): String {
        if (modelId == DebugProvider.MODEL_ID) return DebugProvider.PROVIDER_NAME
        // Custom model IDs carry the provider's immutable ID. Resolve it to the mutable display
        // name only at the live connection boundary; renaming can no longer reclassify the model.
        if (modelId.contains(":")) {
            val reference = ModelId.parse(canonicalModelId(modelId)).providerName
            return providerDisplayName(reference, settings.customProviders.value)
        }
        // Unprefixed IDs: user-registered providers take priority over heuristics
        settings.availableModels.value.forEach { (providerName, models) ->
            if (models.contains(modelId)) return providerName
        }
        // Heuristic fallback for legacy unprefixed IDs
        return ModelId.parse(modelId).providerName
    }

    /** Canonicalizes legacy name-prefixed IDs, including historical names containing `:`. */
    fun canonicalModelId(modelId: String): String =
        canonicalCustomModelId(modelId, settings.customProviders.value)

    // ── Custom provider CRUD ──────────────────────────────────
    // Settings persists the config; the callbacks keep the live `providers` map in sync.

    fun addCustom(
        name: String,
        baseUrl: String,
        protocol: CustomEndpointProtocol = CustomEndpointProtocol.OPENAI,
        thinkingDialect: ThinkingDialect = ThinkingDialect.AUTO,
        vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
        responsesApiEnabled: Boolean = false,
    ) {
        val normalizedName = name.trim()
        if (
            CustomProviderNamePolicy.hasConflict(
                name = normalizedName,
                existingNames = settings.customProviders.value.map { it.name },
            )
        ) return
        val config = CustomProviderConfig(
            name = normalizedName,
            protocol = protocol,
            id = CustomProviderIdentityPolicy.newId(),
            thinkingDialect = thinkingDialect,
            vendorFlavor = vendorFlavor,
            // Only OpenAI-compatible endpoints have a Responses transport to switch to.
            responsesApiEnabled = responsesApiEnabled && protocol == CustomEndpointProtocol.OPENAI,
        )
        val provider = createCustomProvider(config, baseUrl) ?: return
        runtimeEndpointResolutions.remove(normalizedName)
        providers[normalizedName] = provider
        settings.addCustomProvider(config, baseUrl)
    }

    fun renameCustom(oldName: String, newName: String): Boolean {
        if (!CustomProviderNamePolicy.isAllowed(oldName)) return false
        val normalizedNewName = newName.trim()
        if (
            CustomProviderNamePolicy.hasConflict(
                name = normalizedNewName,
                existingNames = settings.customProviders.value.map { it.name },
                currentName = oldName,
            )
        ) return false
        val url = settings.providerBaseUrls.value[oldName].orEmpty()
        val oldConfig = settings.customProviders.value.firstOrNull { it.name == oldName }
            ?: return false
        val newConfig = oldConfig.copy(name = normalizedNewName)
        val provider = createCustomProvider(newConfig, url)
        // Keep the old connection key until the DataStore-backed collector observes the rename.
        // During that short handoff model IDs still resolve through the old config snapshot; eager
        // removal would create a transient "provider not registered" failure for an accepted Send.
        if (provider != null) providers[normalizedNewName] = provider
        runtimeEndpointResolutions.remove(oldName)?.let {
            runtimeEndpointResolutions[normalizedNewName] = it
        }
        settings.renameCustomProvider(oldName, normalizedNewName)
        // The routing key of a custom provider is its stable id, not its name, so a rename keeps the
        // choice without touching the store (2026-12-11, §二). Only the name→key map changes, and the
        // collector that publishes identities does that once the rename is observed.
        return true
    }

    fun updateCustomProtocol(name: String, protocol: CustomEndpointProtocol) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        val current = settings.customProviders.value.firstOrNull { it.name == name } ?: return
        val updated = current.copy(protocol = protocol)
        val url = settings.providerBaseUrls.value[name].orEmpty()
        val provider = createCustomProvider(updated, url)
        if (provider == null) providers.remove(name) else providers[name] = provider
        runtimeEndpointResolutions.remove(name)
        settings.updateCustomProviderProtocol(name, protocol)
    }

    fun deleteCustom(name: String) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        providers.remove(name)
        runtimeEndpointResolutions.remove(name)
        settings.deleteCustomProvider(name)
    }

    /** Registers any persisted custom provider not yet present in the live map. */
    fun ensureCustomProvidersRegistered() {
        settings.customProviders.value.forEach { config ->
            if (config.name !in providers) {
                createCustomProvider(
                    config,
                    settings.providerBaseUrls.value[config.name].orEmpty(),
                )?.let { providers[config.name] = it }
            }
        }
    }

    /** Starts and waits for the single identity-migration and live-map synchronization path. */
    suspend fun awaitInitialSync() {
        ensureStarted()
        initialCustomProviderSync.await()
    }

    /**
     * Fetches the live model list for a single provider and caches it. Unlike a full
     * sync this carries no global side effects (no snackbar, no syncing flag).
     */
    suspend fun fetchModelsForProvider(name: String): List<String> {
        ensureCustomProvidersRegistered()
        val provider = providers[name] ?: return emptyList()
        val activeKey = settings.apiKeys.value.find { it.id == settings.activeApiKeyIds.value[name] }?.key ?: ""
        if (!isConfigured(name, activeKey)) return emptyList()
        val baseUrl = if (!isBuiltIn(name)) {
            settings.providerBaseUrls.value[name]?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
        } else {
            // Built-in: a blank persisted entry is the same as absent (use the provider default).
            // Without this guard, "" flows straight to the provider, which only elvis-checks null
            // and would build a malformed relative endpoint.
            settings.providerBaseUrls.value[name]?.takeIf { it.isNotBlank() }
        }

        // Resolve protocol-specific versioning once during model sync. The successful
        // effective URL is cached separately from the user's Base URL and is only reusable
        // while both the configured URL and protocol still match.
        val customConfig = settings.customProviders.value.firstOrNull { it.name == name }
        val candidates: List<String?> = if (customConfig != null) {
            customEndpointBaseUrlCandidates(customConfig.protocol, baseUrl)
        } else {
            listOf(baseUrl)
        }

        var lastFailure: Exception? = null
        for (candidate in candidates) {
            try {
                val raw = withTimeout(Constants.MODEL_FETCH_TIMEOUT_MS) {
                    provider.fetchModels(activeKey, candidate)
                }
                if (raw.isEmpty()) throw ModelFetchEmptyResultException()
                if (customConfig != null && candidate != null && baseUrl != null) {
                    val resolution = CustomEndpointResolution(
                        protocol = customConfig.protocol,
                        configuredBaseUrl = baseUrl,
                        effectiveBaseUrl = candidate,
                    )
                    runtimeEndpointResolutions[name] = resolution
                    settings.saveCustomEndpointResolution(name, resolution)
                }
                val prefixed = prefixFetchedModels(name, customConfig, raw)
                settings.saveAvailableModels(name, prefixed)
                return prefixed
            } catch (error: TimeoutCancellationException) {
                lastFailure = ModelFetchTimeoutException()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        throw lastFailure ?: ModelFetchEmptyResultException()
    }

    /** Identity fingerprint of all providers' credentials/URLs — used to skip redundant syncs. */
    fun computeFingerprint(): String = providers.map { (name, _) ->
        val keyId = settings.activeApiKeyIds.value[name] ?: ""
        val url = settings.providerBaseUrls.value[name] ?: ""
        val protocol = settings.customProviders.value
            .firstOrNull { it.name == name }
            ?.protocol
            ?.wireValue
            .orEmpty()
        "$name|$keyId|$url|$protocol"
    }.sorted().joinToString(",").hashCode().toString()

    /** Starts the process-wide provider lifecycle once, from UI post-list or headless demand. */
    @Synchronized
    fun ensureStarted() {
        if (syncStarted) return
        syncStarted = true
        scope.launch {
            try {
                // Names retired by a preset redesign must move before identity normalization runs: the
                // rename carries the record's name-keyed settings across, and only then is the plain
                // name→stable-id rewrite (which never sees a provider name) correct.
                runCatching { settings.retireLegacyPresetNames() }.onFailure { error ->
                    DebugLog.e("ProviderRegistry", "Preset name rename failed; rows keep old names", error)
                }
                val pending = settings.normalizeCustomProviderIdentities()
                val migrationResults = pending.map { migration ->
                    migration to runCatching {
                        conversations.renameConfiguredProviderModelReferences(
                            migration.legacyReference,
                            migration.providerId,
                        )
                    }
                }
                settings.clearLegacyCustomProviderNames(
                    migrationResults.filter { (_, result) -> result.isSuccess }.map { it.first },
                )
                migrationResults.firstOrNull { (_, result) -> result.isFailure }
                    ?.second
                    ?.getOrThrow()
                settings.awaitInitialLoad()
                // Before the picker can be read: a list seeded by an older build must not survive
                // the upgrade as "selectable but always 401" (see pruneUnusableModelLists).
                pruneUnusableModelLists()
                settings.customProviders.first { custom ->
                    custom.all { CustomProviderIdentityPolicy.isStableId(it.id) }
                }
                settings.customProviders.collect { custom ->
                    providers.keys.filter { !isBuiltIn(it) }.forEach { providers.remove(it) }
                    val baseUrls = settings.getProviderBaseUrls()
                    custom.forEach { config ->
                        createCustomProvider(
                            config,
                            baseUrls[config.name] ?: "",
                        )?.let { providers[config.name] = it }
                    }
                    // §二: a custom provider's mode is keyed by its stable id, so a rename or an
                    // endpoint edit keeps the choice, and a deleted provider takes its key with it.
                    routingStore()?.retainCustomKeys(custom.map { it.providerId }.toSet())
                    publishRoutingIdentities(custom)
                    initialCustomProviderSync.complete(Unit)
                }
            } catch (error: Throwable) {
                initialCustomProviderSync.completeExceptionally(error)
                throw error
            }
        }
        scope.launch {
            initialCustomProviderSync.await()
            collectCredentialChanges()
        }
        scope.launch {
            // Per-provider connection mode. Default is "nothing stored" = every provider direct, so
            // an upgraded install behaves exactly as before until the user picks an egress.
            val store = routingStore() ?: return@launch
            store.modes.collect { modes ->
                uk.jnna.chat.data.ProviderRoutingPolicy.updateModes(modes)
            }
        }
        // 48: the local proxy endpoint is no longer read from the routing store — it lives in the
        // network page's settings and is published by ProxySettingsSynchronizer, so one set of
        // parameters serves both the page and the per-provider egress.
    }

    private fun routingStore(): uk.jnna.chat.data.ProviderRoutingStore? = providerRoutingStore

    /**
     * Runtime name → routing key, built from the providers that actually exist in the registry.
     *
     * 52: the map is the *only* source the connection page lists from, and it is published from
     * [providers] rather than from a table of presets. A preset-created provider runs under
     * `custom:custom-provider-<uuid>`; while the page drew preset rows, the choice was written under
     * `preset:<display name>` and no request ever read it.
     */
    private suspend fun publishRoutingIdentities(custom: List<uk.jnna.chat.data.CustomProviderConfig>) {
        val next = mutableMapOf<String, String>()
        builtInProviders.keys.forEach { name ->
            next[name] = uk.jnna.chat.data.ProviderRoutingPolicy.presetKey(name)
        }
        custom.forEach { config ->
            next[config.name] = uk.jnna.chat.data.ProviderRoutingPolicy.customKey(config.providerId)
        }
        uk.jnna.chat.data.ProviderRoutingPolicy.updateIdentities(next)
        // A choice an earlier build stored against a preset row follows the provider to its real key.
        routingStore()?.adoptPresetKeys(next)
    }

    private suspend fun collectCredentialChanges() {
        var prevConfigured = emptyMap<String, Boolean>()
        combine(
            settings.apiKeys,
            settings.activeApiKeyIds,
            settings.providerBaseUrls
        ) { keys, activeIds, baseUrls -> Triple(keys, activeIds, baseUrls) }
            .collect { (keys, activeIds, _) ->
                if (keys.isEmpty() && activeIds.isEmpty()) return@collect

                val current = mutableMapOf<String, Boolean>()
                providers.toMap().forEach { (name, _) ->
                    val activeKey = keys.find { it.id == activeIds[name] }?.key ?: ""
                    current[name] = isConfigured(name, activeKey)
                }

                var changed = false
                current.forEach { (name, configured) ->
                    if (prevConfigured[name] == true && !configured) {
                        val existing = settings.getAvailableModels()[name]
                        if (!existing.isNullOrEmpty()) {
                            settings.saveAvailableModels(name, emptyList())
                            changed = true
                        }
                    }
                }
                prevConfigured = current

                if (changed) {
                    val allKnownModels =
                        settings.getAvailableModels().values.flatten().toSet() +
                            settings.customModels.value
                    val newEnabled = settings.enabledModels.value.intersect(allKnownModels)
                    if (newEnabled != settings.enabledModels.value) {
                        settings.setEnabledModels(newEnabled)
                    }
                }
            }
    }
}
