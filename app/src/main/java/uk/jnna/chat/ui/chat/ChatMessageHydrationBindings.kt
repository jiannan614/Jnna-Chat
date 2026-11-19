package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.forDisplay
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.viewmodel.ChatViewModel
import kotlinx.coroutines.flow.Flow

internal data class ChatMessageHydrationBindings(
    val observeMessage: (String) -> Flow<ChatMessage?>,
    val searchMessages: suspend (String, List<String>) -> List<ChatMessage>,
)

@Composable
internal fun rememberChatMessageHydrationBindings(
    viewModel: ChatViewModel,
    customProviders: List<CustomProviderConfig>,
): ChatMessageHydrationBindings = remember(viewModel, customProviders) {
    ChatMessageHydrationBindings(
        observeMessage = { messageId ->
            viewModel.messagePayloadHydration.observeMessage(messageId) { message ->
                message.forDisplay(customProviders)
            }
        },
        searchMessages = { conversationId, messageIds ->
            viewModel.messagePayloadHydration.loadMessages(conversationId, messageIds) { message ->
                message.forDisplay(customProviders)
            }
        },
    )
}
