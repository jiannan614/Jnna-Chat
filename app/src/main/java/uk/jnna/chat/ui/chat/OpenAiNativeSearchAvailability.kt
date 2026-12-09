package uk.jnna.chat.ui.chat

import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.isResponsesApiEnabledForProvider
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Whether the composer may show OpenAI's own hosted-search switch.
 *
 * Two conditions, both about "can this request actually search":
 *  - the endpoint has the Responses transport open — search for these vendors exists nowhere else;
 *  - the provider's pinned dialect does not declare a different (or no) search transport. MiMo
 *    documents no verified search field, so its switch stays hidden instead of showing a control
 *    that silently does nothing.
 *
 * A provider with no pinned dialect (the built-in OpenAI provider, hand-added relays) is not
 * silenced by the second condition: nothing about it is known, so the OpenAI-native switch stays.
 */
internal fun resolveOpenAiNativeSearchAvailability(
    providerName: String,
    builtInOpenAiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): Boolean {
    if (!isResponsesApiEnabledForProvider(
            providerName = providerName,
            builtInOpenAiEnabled = builtInOpenAiEnabled,
            customProviders = customProviders,
        )
    ) {
        return false
    }
    val flavor = customProviders
        .firstOrNull { it.name == providerName || it.ownsIdentity(providerName) }
        ?.vendorFlavor
    return flavor?.supportsResponsesWebSearch != false
}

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
