package uk.jnna.chat.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.viewmodel.ImageBridgeHolder
import uk.jnna.chat.viewmodel.ImageGenerationRequest

/**
 * §19: the permission ask for a bridged image request, as a dialog.
 *
 * It used to be a card inside the assistant row, and that card was written into columns the UI
 * reads through a structural-only projection — so it stayed invisible until the next send rebuilt
 * the list, which is exactly the "it only appears after I send another message" report. A dialog
 * rendered from a process-wide [kotlinx.coroutines.flow.StateFlow] has no such dependency: the
 * moment the dispatcher publishes a request, this composes.
 *
 * Only the first request is shown; confirming or ignoring it advances the queue. Back press or a
 * tap outside dismisses it as [忽略] — nothing has been spent yet, so dismissing must never cost
 * the user a request.
 */
@Composable
internal fun ImageGenerationRequestHost() {
    val requests by ImageBridgeHolder.pendingRequests.collectAsState()
    val request = requests.firstOrNull() ?: return
    ImageGenerationRequestDialog(
        request = request,
        onConfirm = { ImageBridgeHolder.dispatcher?.confirm(request.jobId) },
        onIgnore = { ImageBridgeHolder.dispatcher?.ignore(request.jobId) },
    )
}

@Composable
private fun ImageGenerationRequestDialog(
    request: ImageGenerationRequest,
    onConfirm: () -> Unit,
    onIgnore: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onIgnore,
        title = {
            Text(
                text = stringResource(R.string.image_gen_confirm_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column {
                // The prompt is model-authored and unbounded: a long one must not push the buttons
                // off the dialog.
                Text(
                    text = request.prompt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                val meta = listOfNotNull(
                    request.modelName.takeIf(String::isNotBlank),
                    request.size?.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.image_gen_confirm_generate))
            }
        },
        dismissButton = {
            TextButton(onClick = onIgnore) {
                Text(stringResource(R.string.image_gen_confirm_ignore))
            }
        },
    )
}
