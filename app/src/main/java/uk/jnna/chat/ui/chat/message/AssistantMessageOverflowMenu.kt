package uk.jnna.chat.ui.chat.message

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageStatus
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import java.util.Locale

/**
 * Wall-clock cost of one answer, kept for the life of the process.
 *
 * The message row carries no completion timestamp — only the moment the answer row was created — so
 * the elapsed time cannot be derived from persisted data. What this tracker does instead is record
 * the moment a message is *seen* leaving the generating state, and remember it outside the
 * composition: the list recycles rows, and a `remember` inside the row would forget the answer the
 * first time the user scrolled away. A message that was already finished when it was first shown
 * (history, or a restart mid-generation) has no start of its own to measure from and reports
 * nothing rather than a wrong number.
 */
internal object AssistantElapsedTracker {
    private val generating = mutableSetOf<String>()
    private val finishedAt = mutableMapOf<String, Long>()

    /** Call on every state change: marks the message as generating, then stamps its finish once. */
    fun observe(messageId: String, terminal: Boolean, now: Long = System.currentTimeMillis()) {
        if (!terminal) {
            generating += messageId
        } else if (messageId in generating && messageId !in finishedAt) {
            finishedAt[messageId] = now
        }
    }

    /** Null when this process never saw the answer being generated. */
    fun elapsedMs(messageId: String, startedAt: Long): Long? =
        finishedAt[messageId]?.let { (it - startedAt).takeIf { ms -> ms > 0L } }
}

private val terminalStatuses = setOf(
    MessageStatus.SUCCESS,
    MessageStatus.STOPPED,
    MessageStatus.ERROR,
)

/**
 * The answer's own elapsed time, or null when it was not measured.
 *
 * The clock starts at the message's own timestamp — the moment the answer row was created, i.e. the
 * request is out — and stops when the answer reaches a terminal status.
 */
@Composable
internal fun rememberAssistantElapsed(message: ChatMessage, isStreaming: Boolean): Long? {
    val terminal = !isStreaming && message.status in terminalStatuses
    LaunchedEffect(message.id, terminal) {
        AssistantElapsedTracker.observe(message.id, terminal)
    }
    return AssistantElapsedTracker.elapsedMs(message.id, message.timestamp)
}

/** One decimal of seconds; the unit itself is a resource so every locale reads naturally. */
internal fun formatElapsedSeconds(elapsedMs: Long): String =
    String.format(Locale.US, "%.1f", elapsedMs / 1000.0)

/**
 * The overflow menu of an assistant turn.
 *
 * Regenerate and fork moved in here from the action row: they are rare, destructive-adjacent
 * actions, and three icons plus a disclaimer left the row wide enough to crowd the answer itself.
 * Copy and share stay on the row because they are the ones people reach for.
 */
@Composable
internal fun AssistantOverflowMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    elapsedMs: Long?,
    terminalEnabled: Boolean,
    informationEnabled: Boolean,
    destructiveActionTint: Color,
    onRegenerate: () -> Unit,
    onFork: () -> Unit,
    onShowInfo: () -> Unit,
    onShowDelete: () -> Unit,
) {
    AgoraDropdownMenu(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 16.dp,
        expanded = expanded,
        onDismissRequest = onDismissRequest,
    ) {
        AgoraDropdownMenuItem(
            text = { Text(stringResource(R.string.message_regenerate)) },
            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
            enabled = terminalEnabled,
            onClick = onRegenerate,
        )
        AgoraDropdownMenuItem(
            text = { Text(stringResource(R.string.conversation_fork_from_here)) },
            leadingIcon = { Icon(Icons.Default.CallSplit, contentDescription = null) },
            enabled = terminalEnabled,
            onClick = onFork,
        )
        // A reading, not an action: the row is disabled so it cannot be tapped, but it is not
        // dimmed away either — the value is the whole point of the entry.
        AgoraDropdownMenuItem(
            text = { Text(stringResource(R.string.message_elapsed)) },
            leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null) },
            trailingIcon = {
                Text(
                    text = elapsedMs
                        ?.let { stringResource(R.string.message_elapsed_value, formatElapsedSeconds(it)) }
                        ?: stringResource(R.string.message_elapsed_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            enabled = false,
            onClick = {},
        )
        AgoraDropdownMenuItem(
            text = { Text(stringResource(R.string.info)) },
            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
            enabled = informationEnabled,
            onClick = onShowInfo,
        )
        AgoraDropdownMenuItem(
            text = {
                Text(stringResource(R.string.delete), color = destructiveActionTint)
            },
            leadingIcon = {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = destructiveActionTint,
                )
            },
            enabled = terminalEnabled,
            onClick = onShowDelete,
        )
    }
}
