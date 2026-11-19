package uk.jnna.chat.ui.chat.message

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.model.ChatMessage
import java.util.Locale

/**
 * The optional per-reply token/latency line.
 *
 * Shows first-token latency, average generation speed (output tokens / generation interval),
 * total tokens and input tokens. A provider that did not report a category leaves that segment
 * out rather than printing a fabricated zero.
 */
@Composable
internal fun TokenStatsFooter(
    message: ChatMessage,
    modifier: Modifier = Modifier,
) {
    val usage = message.tokenUsage ?: return
    val firstToken = usage.firstTokenLatencyMs
    val total = usage.totalTokenCount.takeIf { it > 0 }
    val input = usage.inputTokenCount
    val speed = tokenUsagePresentation(usage).generationTokensPerSecond
    if (firstToken == null && total == null && input == null && speed == null) return

    val separator = " · "
    Row(modifier = modifier.padding(top = 4.dp, bottom = 2.dp)) {
        val labels = buildList {
            firstToken?.let {
                add(
                    "${stringResource(R.string.token_stats_first_token)} " +
                        formatLatency(it),
                )
            }
            speed?.let {
                add(
                    "${formatSpeed(it)} ${stringResource(R.string.token_stats_speed)}",
                )
            }
            total?.let {
                add("${stringResource(R.string.token_stats_total)} $it")
            }
            input?.let {
                add("${stringResource(R.string.token_stats_input)} $it")
            }
        }
        Text(
            text = labels.joinToString(separator),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
    }
}

private fun formatLatency(ms: Long): String =
    if (ms < 1000) "${ms}ms" else String.format(Locale.US, "%.1fs", ms / 1000.0)

private fun formatSpeed(tokensPerSecond: Double): String =
    if (tokensPerSecond >= 100) {
        String.format(Locale.US, "%.0f", tokensPerSecond)
    } else if (tokensPerSecond >= 10) {
        String.format(Locale.US, "%.1f", tokensPerSecond)
    } else {
        String.format(Locale.US, "%.2f", tokensPerSecond)
    }
