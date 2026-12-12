package uk.jnna.chat.viewmodel
import uk.jnna.chat.data.repository.replaceConfiguredModelReferences

import uk.jnna.chat.data.CustomEndpointProtocol
import uk.jnna.chat.data.providerRequiresApiKey
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.ModelId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns custom Provider configuration and serialized custom-model reference migrations. */
internal class CustomModelConfigurationController(
    private val providers: ProviderRegistry,
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val onModelReferenceReplaced: (oldModelId: String, newModelId: String?) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutationMutex = Mutex()

    fun addProvider(
        name: String,
        baseUrl: String,
        protocol: CustomEndpointProtocol = CustomEndpointProtocol.OPENAI,
        thinkingDialect: uk.jnna.chat.data.ThinkingDialect =
            uk.jnna.chat.data.ThinkingDialect.AUTO,
        vendorFlavor: uk.jnna.chat.data.VendorFlavor = uk.jnna.chat.data.VendorFlavor.AUTO,
        responsesApiEnabled: Boolean = false,
    ) = providers.addCustom(
        name,
        baseUrl,
        protocol,
        thinkingDialect,
        vendorFlavor,
        responsesApiEnabled,
    )

    /**
     * Seeds a preset provider's model list with the vendor's current text models so the picker is
     * usable before the first `/models` sync. The sync replaces these with the live list.
     *
     * Seeding is gated on credentials: tapping a preset row creates the provider record *before*
     * any key exists, so an unconditional seed put model IDs in the picker that the endpoint
     * rejects with 401 — the list looked like a real catalogue while every selection failed. Only
     * a keyless local endpoint (Ollama, loopback) still seeds without a key, because there the
     * list is usable as-is. A provider that gains a key later is covered by the `/models` sync,
     * which overwrites this list wholesale (so a seed the vendor no longer serves cannot linger).
     */
    suspend fun seedDefaultModels(providerName: String, models: List<String>) {
        if (models.isEmpty()) return
        val existing = settings.availableModels.value[providerName].orEmpty()
        if (existing.isNotEmpty()) return
        if (!providerIsUsableWithoutKey(providerName)) return
        settings.saveAvailableModels(providerName, models)
    }

    /** Whether [providerName] may legitimately offer a model list before any key is stored. */
    private fun providerIsUsableWithoutKey(providerName: String): Boolean {
        val baseUrl = settings.providerBaseUrls.value[providerName]
        if (!providerRequiresApiKey(providerName, baseUrl)) return true
        val activeKey = settings.resolveActiveKey(providerName)
        return !activeKey.isNullOrBlank() ||
            settings.apiKeys.value.any { it.provider == providerName && it.key.isNotBlank() }
    }

    fun renameProvider(oldName: String, newName: String) {
        providers.renameCustom(oldName, newName)
    }

    fun updateProviderProtocol(name: String, protocol: CustomEndpointProtocol) =
        providers.updateCustomProtocol(name, protocol)

    fun deleteProvider(name: String) = providers.deleteCustom(name)

    fun updateModel(
        oldModelId: String,
        provider: String,
        modelId: String,
        alias: String,
        showProviderName: Boolean? = null,
    ) {
        val normalizedProvider = settings.stableProviderReference(provider)
        val normalizedModelId = modelId.trim()
        if (normalizedProvider.isEmpty() || normalizedModelId.isEmpty()) return
        val newModelId = ModelId(normalizedProvider, normalizedModelId).prefixed

        scope.launch(ioDispatcher) {
            mutationMutex.withLock {
                val customModels = settings.customModels.value
                if (oldModelId !in customModels) return@withLock
                if (newModelId != oldModelId && newModelId in customModels) return@withLock

                settings.replaceCustomModel(oldModelId, newModelId, alias, showProviderName)
                conversations.replaceConfiguredModelReferences(oldModelId, newModelId)
                onModelReferenceReplaced(oldModelId, newModelId)
            }
        }
    }

    fun deleteModel(modelId: String) {
        scope.launch(ioDispatcher) {
            mutationMutex.withLock {
                if (modelId !in settings.customModels.value) return@withLock

                settings.replaceCustomModel(modelId, null, "")
                conversations.replaceConfiguredModelReferences(modelId, null)
                onModelReferenceReplaced(modelId, null)
            }
        }
    }
}
