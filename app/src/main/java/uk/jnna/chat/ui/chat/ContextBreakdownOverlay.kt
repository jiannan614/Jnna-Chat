package uk.jnna.chat.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.chat.bottombar.ContextUsageCard
import uk.jnna.chat.ui.theme.agoraDialogGlass

/**
 * The context breakdown used to be page one of the plus drawer, which forced every action onto a
 * second page. It is an overlay now: the ring above the composer opens it, the table gets the width
 * a five-row legend needs, and the drawer is free to be a single sheet of shortcuts.
 *
 * It is deliberately **not** an `AlertDialog`. A dialog owns its own window, takes focus, and
 * Android then dismisses the IME — tapping the ring while typing closed the keyboard. This overlay
 * lives in the chat window, so the keyboard stays exactly where it was and the card just centres in
 * the space above it.
 */
@Composable
internal fun ContextBreakdownOverlay(
    visible: Boolean,
    estimatedTokens: Int?,
    tokenBudget: Int?,
    systemPromptTokens: Int,
    toolTokens: Int,
    compactThresholdPercent: Int,
    compactEnabled: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    BackHandler(onBack = onDismiss)
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxSize()
            // The card has to centre in the part of the window the keyboard leaves free.
            .imePadding()
            .background(Color.Black.copy(alpha = 0.28f))
            .clickable(
                interactionSource = scrimInteraction,
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .agoraDialogGlass()
                // Swallows taps so touching the card itself never dismisses it through the scrim.
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.context_title),
                style = MaterialTheme.typography.titleMedium,
            )
            ContextUsageCard(
                estimatedTokens = estimatedTokens,
                tokenBudget = tokenBudget,
                compactThresholdPercent = compactThresholdPercent,
                compactEnabled = compactEnabled,
                systemPromptTokens = systemPromptTokens,
                toolTokens = toolTokens,
                exact = true,
            )
            if (compactEnabled) {
                Text(
                    text = stringResource(R.string.context_compact_auto) +
                        " · " + compactThresholdPercent + "%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.ok))
                }
            }
        }
    }
}
