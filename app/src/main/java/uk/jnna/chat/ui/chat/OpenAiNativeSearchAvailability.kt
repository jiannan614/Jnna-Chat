package uk.jnna.chat.ui.chat

import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.isResponsesApiEnabledForProvider
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel

internal fun resolveOpenAiNativeSearchAvailability(
    providerName: String,
    builtInOpenAiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): Boolean = isResponsesApiEnabledForProvider(
    providerName = providerName,
    builtInOpenAiEnabled = builtInOpenAiEnabled,
    customProviders = customProviders,
)

internal fun updateOpenAiNativeSearch(
    viewModel: ChatViewModel,
    conversationId: String?,
    haptics: AgoraHaptics,
    enabled: Boolean,
) {
    haptics.toggle(enabled)
    viewModel.updateConversationSetting(conversationId) {
        it.copy(openAiWebSearchEnabled = enabled)
    }
}
