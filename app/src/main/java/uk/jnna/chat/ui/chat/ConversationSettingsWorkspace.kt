package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.model.ContextBudget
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
     * Whether the selected model can actually carry the hosted tool. DeepSeek serves
     * `deepseek_web_search` on the Flash family only, so the control stays visible for any
     * DeepSeek endpoint but is disabled with a hint when the model cannot use it.
     */
    val deepseekWebSearchModelSupported: Boolean,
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
): Boolean {
    if (providerName.equals(Constants.PROVIDER_DEEPSEEK, ignoreCase = true) ||
        modelId.contains("deepseek", ignoreCase = true)
    ) return true
    // Domestic vendors whose web-search switch lives on plain Chat Completions: the availability
    // comes from the provider's flavor (preset-created ones persist it) or the model id, and the
    // model-level gate (which vendor accepts the switch for which model) mirrors
    // [uk.jnna.chat.api.DomesticRequestAdapter.webSearchModelSupported].
    val custom = customProviders.firstOrNull {
        it.name == providerName || it.ownsIdentity(providerName)
    }
    val explicit = custom?.vendorFlavor?.takeIf { it != VendorFlavor.AUTO }
    val flavor = explicit ?: VendorFlavorResolver.infer(baseUrl = null, modelId = modelId)
    // MiniMax searches through the Responses transport rather than a Chat field, but the switch
    // is just as real: the request is simply routed to /v1/responses while it is on.
    if (!flavor.supportsHostedWebSearch) return false
    return uk.jnna.chat.api.DomesticRequestAdapter.webSearchModelSupported(
        explicit = explicit ?: VendorFlavor.AUTO,
        baseUrl = null,
        modelId = modelId,
    )
}

/**
 * `deepseek-flash` is the only model that accepts `deepseek_web_search`; the Pro model rejects the
 * declaration. When this is false the control stays visible but disabled, with an explanation,
 * instead of silently disappearing or failing a request server-side.
 */
/**
 * DeepSeek: only `flash` models accept `deepseek_web_search`; the Pro model rejects it.
 * Other vendors' model gates live in [uk.jnna.chat.api.DomesticRequestAdapter.webSearchModelSupported]
 * and are already folded into [resolveDeepSeekWebSearchAvailability] via the flavor, so this
 * legacy gate only shapes the DeepSeek UI copy ("该模型不支持联网搜索").
 */
internal fun resolveDeepSeekWebSearchModelSupport(modelId: String): Boolean =
    modelId.contains("flash", ignoreCase = true)

/** Pure projection shared by Compose and a connection-local WebUI composer. */
internal fun resolveEffectiveConversationControls(
    settingsOwnerId: String?,
    conversationOverride: ConversationSettings?,
    global: ConversationSettings,
    selectedProviderName: String,
    openAiResponsesApiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
    selectedModel: String = "",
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
        ),
        deepseekWebSearchEnabled = conversationOverride?.deepseekWebSearchEnabled ?: false,
        deepseekWebSearchModelSupported = resolveDeepSeekWebSearchModelSupport(selectedModel),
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
