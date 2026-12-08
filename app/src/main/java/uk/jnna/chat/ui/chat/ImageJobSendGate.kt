package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uk.jnna.chat.viewmodel.ImageBridgeHolder

/**
 * §16: true while the open conversation has a bridged image request waiting or in flight.
 *
 * A bridged job outlives its Run, so sending the next message while one is still out races the
 * picture: the model answers as if it never drew anything, and the user sees a reply that
 * contradicts the card above it. The composer therefore holds the send button until the job
 * settles — the card's [取消] still releases it.
 */
@Composable
internal fun rememberImageJobSendBlocked(conversationId: String?): Boolean {
    if (conversationId.isNullOrBlank()) return false
    val busy by ImageBridgeHolder.busyConversations.collectAsState()
    return conversationId in busy
}
