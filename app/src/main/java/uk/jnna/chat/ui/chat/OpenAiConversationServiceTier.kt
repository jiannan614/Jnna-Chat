package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.isResponsesApiEnabledForProvider
import uk.jnna.chat.model.OpenAiServiceTiers
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel

internal data class OpenAiConversationServiceTierState(
    val available: Boolean,
    val enabled: Boolean,
    val tier: String,
)

internal fun resolveOpenAiConversationServiceTier(
    globalEnabled: Boolean,
    globalTier: String,
    conversationOverride: ConversationSettings?,
    providerName: String,
    builtInOpenAiResponsesEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): OpenAiConversationServiceTierState = OpenAiConversationServiceTierState(
    available = isResponsesApiEnabledForProvider(
        providerName = providerName,
        builtInOpenAiEnabled = builtInOpenAiResponsesEnabled,
        customProviders = customProviders,
    ),
    enabled = conversationOverride?.openAiServiceTierEnabled ?: globalEnabled,
    tier = OpenAiServiceTiers.normalize(
        conversationOverride?.openAiServiceTier ?: globalTier,
    ),
)

@Composable
internal fun openAiConversationServiceTierState(
    viewModel: ChatViewModel,
    conversationOverride: ConversationSettings?,
    providerName: String,
    builtInOpenAiResponsesEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): OpenAiConversationServiceTierState {
    val globalEnabled by viewModel.settings.openAiServiceTierEnabled.collectAsState()
    val globalTier by viewModel.settings.openAiServiceTier.collectAsState()
    return resolveOpenAiConversationServiceTier(
        globalEnabled = globalEnabled,
        globalTier = globalTier,
        conversationOverride = conversationOverride,
        providerName = providerName,
        builtInOpenAiResponsesEnabled = builtInOpenAiResponsesEnabled,
        customProviders = customProviders,
    )
}

internal fun updateOpenAiConversationServiceTierEnabled(
    viewModel: ChatViewModel,
    conversationId: String?,
    haptics: AgoraHaptics,
    enabled: Boolean,
) {
    haptics.toggle(enabled)
    viewModel.updateConversationSetting(conversationId) {
        it.copy(openAiServiceTierEnabled = enabled)
    }
}

internal fun updateOpenAiConversationServiceTier(
    viewModel: ChatViewModel,
    conversationId: String?,
    haptics: AgoraHaptics,
    tier: String,
) {
    haptics.selection()
    viewModel.updateConversationSetting(conversationId) {
        it.copy(openAiServiceTier = OpenAiServiceTiers.normalize(tier))
    }
}
