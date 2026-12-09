package uk.jnna.chat.ui.chat.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.ToolExecutionStates

/**
 * One generated video (`type = "video"`).
 *
 * There is no thumbnail on purpose: the app never decodes a video frame to draw a preview, and a
 * black rectangle with a play glyph would look like a rendering bug rather than a missing preview.
 * What the card does show is exactly what is known — the job state, the vendor status word while it
 * polls, and the clip's own duration and size once it lands. Playback happens in the existing
 * fullscreen viewer, which already recognises video files and offers the save-to-gallery action.
 */
@Composable
internal fun GeneratedVideoCard(
    segment: MessageSegment,
    onMediaClick: (List<String>, Int) -> Unit,
    runActive: Boolean,
) {
    val attachment = segment.toolVideos.firstOrNull()
    val state = segment.toolState
    // A RUNNING row whose run is over can never finish; showing "still generating" forever would be
    // a lie, so the card falls back to whatever exists.
    val isRunning = state == ToolExecutionStates.RUNNING && runActive
    // Design decision: the vendor is still rendering after the local pass gave up. That is a real state with
    // a real job id behind it, not a stalled run — the card says so and keeps waiting, because the
    // clip may still arrive on the next visit.
    val isBackground = state == ToolExecutionStates.BACKGROUND_RUNNING
    val isFailed = state == ToolExecutionStates.FAILED
    val path = attachment?.path

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (path != null && !isRunning) {
                    Modifier.clickable { onMediaClick(listOf(path), 0) }
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                isRunning || isBackground -> CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )

                isFailed -> Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )

                else -> Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.video_gen_play),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isRunning -> stringResource(R.string.video_gen_waiting_hint)
                        isBackground -> stringResource(R.string.video_gen_still_generating)
                        isFailed -> stringResource(R.string.video_gen_failed)
                        attachment == null -> stringResource(R.string.video_gen_missing)
                        else -> stringResource(R.string.video_gen_card_label)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = when {
                    isRunning || isBackground -> segment.toolResultText
                    attachment != null -> videoDetailLine(attachment.durationSeconds, attachment.sizeBytes)
                    else -> null
                }
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** `12 s · 8.4 MB` — only the parts that are actually known. */
private fun videoDetailLine(durationSeconds: Double?, sizeBytes: Long): String? {
    val parts = mutableListOf<String>()
    durationSeconds?.takeIf { it > 0.0 }?.let { parts += "${it.toString().removeSuffix(".0")} s" }
    sizeBytes.takeIf { it > 0L }?.let { parts += "%.1f MB".format(it / (1024.0 * 1024.0)) }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}
