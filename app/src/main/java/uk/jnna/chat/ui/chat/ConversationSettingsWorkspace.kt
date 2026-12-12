package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import uk.jnna.chat.api.VendorRequestAdapter
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.data.canonicalCustomModelId
import uk.jnna.chat.data.isAnthropicProtocolProvider
import uk.jnna.chat.data.isGoogleProtocolProvider
import uk.jnna.chat.model.ContextBudget
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.util.Constants
import uk.jnna.chat.viewmodel.ChatViewModel

internal data class EffectiveConversationControls(
    val settingsOwnerId: String?,
    val codeExecutionEnabled: Boolean,
    val googleSearchEnabled: Boolean,
    val thinkingEnabled: Boolean,
    val thinkingLevel: String,
    val thinkingBudgetEnabled: Boolean,
    val thinkingBudgetTokens: Int,
    val openAiWebSearchAvailable: Boolean,
    val openAiWebSearchEnabled: Boolean,
    val deepseekWebSearchAvailable: Boolean,
    val deepseekWebSearchEnabled: Boolean,
    /**
     * Whether the selected model can actually carry the hosted search switch — answered by the
     * same table the request layer consults
     * ([uk.jnna.chat.api.VendorRequestAdapter.webSearchModelSupported]), resolved from the same
     * inputs: the canonical API model id, the endpoint's effective base URL and the provider's
     * persisted flavor. Keeping a second opinion here is what greyed out `qwen-plus`.
     */
    val deepseekWebSearchModelSupported: Boolean,
    /**
     * Vendor flavor the searched endpoint resolves to. The enhanced-search warning belongs to
     * DeepSeek's own mechanism; every other vendor's search+thinking pairing means something
     * different, so the copy is selected from this instead of from the model name.
     */
    val webSearchVendorFlavor: VendorFlavor,
    /** 群聊：模型/联网/思考由成员各自配置，输入框里那三个开关要被隐藏。 */
    val isGroupChat: Boolean,
    val openAiServiceTierState: OpenAiConversationServiceTierState,
    val webSearchAvailable: Boolean,
    val webSearchEnabled: Boolean,
    val shellAvailable: Boolean,
    val shellEnabled: Boolean,
    val showLowContextMode: Boolean,
    val lowContextModeEnabled: Boolean,
    val contextWindow: Int,
)

/** New Chat owns its settings even while the previous conversation id remains under transition. */
internal fun conversationSettingsOwnerId(
    isNewChatMode: Boolean,
    currentConversationId: String?,
): String? = currentConversationId.takeUnless { isNewChatMode }

internal val advancedMaxTokensPresets = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 131072)

/** Applies only the editor's six fields to the current settings, not its opening tool snapshot. */
internal fun ConversationSettings.withGenerationParameters(draft: ConversationSettings) = copy(
    contextWindow = draft.contextWindow?.let(ContextBudget::normalize),
    temperature = draft.temperature,
    maxTokens = draft.maxTokens,
    topP = draft.topP,
    frequencyPenalty = draft.frequencyPenalty,
    presencePenalty = draft.presencePenalty,
)

internal fun validGenerationParameters(draft: ConversationSettings): Boolean =
    (draft.contextWindow == null || draft.contextWindow in ContextBudget.MIN_TOKENS..ContextBudget.MAX_TOKENS) &&
    (draft.maxTokens == null || draft.maxTokens > 0) &&
    listOf(draft.temperature to 0f..2f, draft.topP to 0f..1f,
        draft.frequencyPenalty to -2f..2f, draft.presencePenalty to -2f..2f).all { (value, range) ->
        value == null || (value.isFinite() && value in range)
    }

@Composable
internal fun effectiveConversationControls(
    viewModel: ChatViewModel,
    isNewChatMode: Boolean,
    currentConversationId: String?,
    selectedModel: String,
    customProviders: List<CustomProviderConfig>,
): EffectiveConversationControls {
    val conversationSettings by viewModel.settings.conversationSettings.collectAsState()
    val pendingSettings by viewModel.pendingConversationSettings.collectAsState()
    val settingsOwnerId = conversationSettingsOwnerId(isNewChatMode, currentConversationId)
    val conversationOverride: ConversationSettings? =
        if (isNewChatMode) pendingSettings else settingsOwnerId?.let(conversationSettings::get)
    val globalCodeExecution by viewModel.settings.codeExecutionEnabled.collectAsState()
    val globalGoogleSearch by viewModel.settings.googleSearchEnabled.collectAsState()
    val globalThinkingEnabled by viewModel.settings.thinkingEnabled.collectAsState()
    val globalThinkingLevel by viewModel.settings.thinkingLevel.collectAsState()
    val globalThinkingBudgetEnabled by viewModel.settings.thinkingBudgetEnabled.collectAsState()
    val globalThinkingBudgetTokens by viewModel.settings.thinkingBudgetTokens.collectAsState()
    val globalLocalLowContextModeEnabled by
        viewModel.settings.localLowContextModeEnabled.collectAsState()
    val openAiResponsesApiEnabled by viewModel.settings.openAiResponsesApiEnabled.collectAsState()
    val globalWebSearch by viewModel.settings.webSearchEnabled.collectAsState()
    val globalShell by viewModel.settings.shellEnabled.collectAsState()
    val maxContextWindow by viewModel.settings.maxContextWindow.collectAsState()
    val selectedProviderName = viewModel.getProviderForModel(selectedModel)
    val globalTierEnabled by viewModel.settings.openAiServiceTierEnabled.collectAsState()
    val globalTier by viewModel.settings.openAiServiceTier.collectAsState()
    // Search is sticky across chat windows: a conversation with no override of its own inherits
    // the last switch position instead of starting from "off" every time.
    val globalDeepseekWebSearch by viewModel.settings.deepseekWebSearchSticky.collectAsState()
    // Collected so an edit to the endpoint URL re-evaluates the switch below. The value itself
    // comes from the registry, which is the same source `GenerationRequestBuilder` reads.
    val groupIds by viewModel.groupConversationIds.collectAsState(initial = emptyList())
    val providerBaseUrls by viewModel.settings.providerBaseUrls.collectAsState()
    val selectedProviderBaseUrl = remember(providerBaseUrls, selectedModel) {
        viewModel.effectiveBaseUrlForModel(selectedModel)
    }
    return resolveEffectiveConversationControls(
        settingsOwnerId, conversationOverride,
        ConversationSettings(
            contextWindow = maxContextWindow, codeExecutionEnabled = globalCodeExecution,
            googleSearchEnabled = globalGoogleSearch, thinkingEnabled = globalThinkingEnabled,
            thinkingLevel = globalThinkingLevel, thinkingBudgetEnabled = globalThinkingBudgetEnabled,
            thinkingBudgetTokens = globalThinkingBudgetTokens, webSearchEnabled = globalWebSearch,
            shellEnabled = globalShell, lowContextModeEnabled = globalLocalLowContextModeEnabled,
            openAiServiceTierEnabled = globalTierEnabled, openAiServiceTier = globalTier,
        ),
        selectedProviderName, openAiResponsesApiEnabled, customProviders, selectedModel,
        deepseekWebSearchDefault = globalDeepseekWebSearch,
        selectedProviderBaseUrl = selectedProviderBaseUrl,
        groupConversationIds = groupIds.toSet(),
    )
}

/**
 * Detects a DeepSeek endpoint so the hosted-tool control can be offered at all.
 *
 * Provider identity is matched loosely on purpose: the built-in provider is named `DeepSeek`, but
 * the same API can also be reached through a custom OpenAI-compatible endpoint whose model ids
 * still carry the `deepseek-` prefix. Requiring an exact provider name previously hid the control
 * entirely, which made the feature undiscoverable. Availability and model support are therefore
 * two separate questions: availability decides whether to show the row, support decides whether
 * the switch can be turned on.
 */
internal fun resolveDeepSeekWebSearchAvailability(
    providerName: String,
    modelId: String,
    customProviders: List<CustomProviderConfig> = emptyList(),
    baseUrl: String? = null,
): Boolean {
    // A native Anthropic endpoint searches through its own server tool, which has nothing to do
    // with the OpenAI-shaped flavor gates below.
    if (isAnthropicProtocolProvider(providerName, customProviders)) return true
    // A native Gemini endpoint grounds through its own googleSearch tool.
    if (isGoogleProtocolProvider(providerName, customProviders)) return true
    if (providerName.equals(Constants.PROVIDER_DEEPSEEK, ignoreCase = true) ||
        modelId.contains("deepseek", ignoreCase = true)
    ) return true
    // OpenAI-compatible vendors whose web-search switch lives on plain Chat Completions: the availability
    // comes from the provider's flavor (preset-created ones persist it) or the endpoint/model pair,
    // and the model-level gate (which vendor accepts the switch for which model) mirrors
    // [uk.jnna.chat.api.VendorRequestAdapter.webSearchModelSupported].
    val flavor = resolveSearchFlavor(providerName, modelId, customProviders, baseUrl)
    // MiniMax searches through the Responses transport rather than a Chat field, but the switch
    // is just as real: the request is simply routed to /v1/responses while it is on.
    if (!flavor.supportsHostedWebSearch) return false
    return resolveDeepSeekWebSearchModelSupport(
        providerName = providerName,
        modelId = modelId,
        customProviders = customProviders,
        baseUrl = baseUrl,
    )
}

/**
 * `deepseek-flash` is the only official DeepSeek model that accepts `deepseek_web_search`; the Pro
 * model rejects the declaration. When this is false the control stays visible but disabled, with
 * an explanation, instead of silently disappearing or failing a request server-side.
 *
 * It is no longer a second opinion: the answer is the request layer's own model table, asked with
 * the resolved flavor (host first, then model id) and the bare API model id. That is what lets
 * `qwen-plus` and DashScope-hosted DeepSeek models through while leaving official DeepSeek Pro
 * disabled exactly as before.
 */
internal fun resolveDeepSeekWebSearchModelSupport(
    providerName: String,
    modelId: String,
    customProviders: List<CustomProviderConfig> = emptyList(),
    baseUrl: String? = null,
): Boolean {
    // The Anthropic server tool is model-independent: any Messages model accepts the declaration.
    if (isAnthropicProtocolProvider(providerName, customProviders)) return true
    // So is Gemini's googleSearch grounding tool.
    if (isGoogleProtocolProvider(providerName, customProviders)) return true
    return VendorRequestAdapter.webSearchModelSupported(
        explicit = explicitFlavorFor(providerName, customProviders),
        baseUrl = baseUrl,
        modelId = canonicalApiModelId(modelId, customProviders),
    )
}

/** Flavor the endpoint resolves to, decided exactly as [uk.jnna.chat.data.VendorFlavorResolver.resolve] does for a request. */
internal fun resolveSearchFlavor(
    providerName: String,
    modelId: String,
    customProviders: List<CustomProviderConfig> = emptyList(),
    baseUrl: String? = null,
): VendorFlavor = VendorFlavorResolver.resolve(
    explicit = explicitFlavorFor(providerName, customProviders),
    baseUrl = baseUrl,
    modelId = canonicalApiModelId(modelId, customProviders),
)

/** The flavor a preset-created provider persisted; built-in providers and hand-added endpoints stay AUTO. */
private fun explicitFlavorFor(
    providerName: String,
    customProviders: List<CustomProviderConfig>,
): VendorFlavor = customProviders.firstOrNull {
    it.name == providerName || it.ownsIdentity(providerName)
}?.vendorFlavor ?: VendorFlavor.AUTO

/**
 * Bare API model name — what `ProviderConfig.modelId` carries into the request layer. The UI's
 * selected model is a persisted `providerId:model` reference, so a vendor gate reading it directly
 * would see the namespace, not the model.
 */
private fun canonicalApiModelId(
    modelId: String,
    customProviders: List<CustomProviderConfig>,
): String = ModelId.parse(canonicalCustomModelId(modelId, customProviders)).modelName

/** Pure projection shared by Compose and a connection-local WebUI composer. */
internal fun resolveEffectiveConversationControls(
    settingsOwnerId: String?,
    conversationOverride: ConversationSettings?,
    global: ConversationSettings,
    selectedProviderName: String,
    openAiResponsesApiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
    selectedModel: String = "",
    /**
     * App-wide last position of the hosted-search switch. Only consulted when the conversation
     * itself has no opinion, which is exactly the New Chat case: the user turns search on, sends a
     * message, opens another new window, and the switch is still on.
     */
    deepseekWebSearchDefault: Boolean = false,
    /** Group conversations hide the model/thinking/search controls from the composer. */
    groupConversationIds: Set<String> = emptySet(),
    /**
     * Effective base URL of the selected model's provider — the same value the request builder
     * puts in `ProviderConfig.baseUrl`. Without it a self-added endpoint pointed at a vendor host
     * would be classified by model name here and by host in the request, and the two answers
     * disagree exactly when it matters (DashScope plus a `deepseek-…` model id).
     */
    selectedProviderBaseUrl: String? = null,
): EffectiveConversationControls {
    // 低上下文模式原本仅对本机嵌入模型显示；本机推理移除后不再展示，
    // 会话级开关保持惰性，设置管道原样保留。
    val isEmbeddedLocalModel = false

    return EffectiveConversationControls(
        settingsOwnerId = settingsOwnerId,
        codeExecutionEnabled = conversationOverride?.codeExecutionEnabled ?: requireNotNull(global.codeExecutionEnabled),
        googleSearchEnabled = conversationOverride?.googleSearchEnabled ?: requireNotNull(global.googleSearchEnabled),
        thinkingEnabled = conversationOverride?.thinkingEnabled ?: requireNotNull(global.thinkingEnabled),
        thinkingLevel = conversationOverride?.thinkingLevel ?: requireNotNull(global.thinkingLevel),
        thinkingBudgetEnabled =
            conversationOverride?.thinkingBudgetEnabled ?: requireNotNull(global.thinkingBudgetEnabled),
        thinkingBudgetTokens =
            conversationOverride?.thinkingBudgetTokens ?: requireNotNull(global.thinkingBudgetTokens),
        openAiWebSearchAvailable = resolveOpenAiNativeSearchAvailability(
            selectedProviderName,
            openAiResponsesApiEnabled,
            customProviders,
        ),
        openAiWebSearchEnabled = conversationOverride?.openAiWebSearchEnabled ?: true,
        deepseekWebSearchAvailable = resolveDeepSeekWebSearchAvailability(
            selectedProviderName,
            selectedModel,
            customProviders,
            selectedProviderBaseUrl,
        ),
        deepseekWebSearchEnabled = conversationOverride?.deepseekWebSearchEnabled
            ?: deepseekWebSearchDefault,
        deepseekWebSearchModelSupported = resolveDeepSeekWebSearchModelSupport(
            providerName = selectedProviderName,
            modelId = selectedModel,
            customProviders = customProviders,
            baseUrl = selectedProviderBaseUrl,
        ),
        isGroupChat = settingsOwnerId != null && settingsOwnerId in groupConversationIds,
        webSearchVendorFlavor = resolveSearchFlavor(
            selectedProviderName,
            selectedModel,
            customProviders,
            selectedProviderBaseUrl,
        ),
        openAiServiceTierState = resolveOpenAiConversationServiceTier(
            requireNotNull(global.openAiServiceTierEnabled),
            requireNotNull(global.openAiServiceTier),
            conversationOverride,
            selectedProviderName,
            openAiResponsesApiEnabled,
            customProviders,
        ),
        webSearchAvailable = requireNotNull(global.webSearchEnabled),
        webSearchEnabled = requireNotNull(global.webSearchEnabled) && (conversationOverride?.webSearchEnabled ?: true),
        shellAvailable = requireNotNull(global.shellEnabled),
        shellEnabled = requireNotNull(global.shellEnabled) && (conversationOverride?.shellEnabled ?: true),
        showLowContextMode = isEmbeddedLocalModel,
        lowContextModeEnabled = isEmbeddedLocalModel &&
            (conversationOverride?.lowContextModeEnabled ?: requireNotNull(global.lowContextModeEnabled)),
        contextWindow = ContextBudget.normalize(conversationOverride?.contextWindow ?: requireNotNull(global.contextWindow)),
    )
}
