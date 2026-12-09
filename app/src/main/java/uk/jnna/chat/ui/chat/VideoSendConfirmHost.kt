package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Design decision: the confirmation every video submission passes through.
 *
 * It lives in its own host so the chat screen itself stays under the source-size cap, and so the
 * dialog is owned by exactly one place no matter which surface triggered the send. Confirming
 * re-submits the exact request the user already typed — same text, same attachments.
 */
@Composable
internal fun VideoSendConfirmHost(viewModel: ChatViewModel) {
    val submission = viewModel.conversationComposerSubmission
    val pending by submission.videoConfirmation.pending.collectAsState()
    val request = pending ?: return
    VideoSendConfirmDialog(
        modelId = request.modelId,
        onConfirm = {
            submission.videoConfirmation.confirm()?.let { confirmed ->
                submission.submit(confirmed.ownerId, confirmed.text, confirmed.attachmentIds)
            }
        },
        onDismiss = { submission.videoConfirmation.dismiss() },
    )
}
