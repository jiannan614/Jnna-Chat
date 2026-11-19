package uk.jnna.chat.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import kotlin.math.roundToInt

/**
 * The card that drops out of the composer's thinking button.
 *
 * Gear count is not ours to choose: each vendor documents its own effort set (DeepSeek accepts
 * low/high/max, OpenAI adds minimal/medium/xhigh, some endpoints accept no effort at all), so the
 * scale is built from [availableEfforts] and - when the model can be switched off - a leading
 * "off" stop. Everything the user can reach is therefore something the endpoint will accept.
 *
 * The surrounding popup supplies the container: shape, colour and shadow all come from the
 * caller's surface, so this composable only lays out content. Painting a second surface here
 * produced a square-ish outer edge, because a popup container clips to its own corner radius.
 */
@Composable
internal fun ThinkingEffortCard(
    enabled: Boolean,
    level: String,
    availableEfforts: List<String>,
    canDisable: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onLevelChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Fall back to the current level so a model with no declared efforts still renders one stop.
    val steps = availableEfforts.ifEmpty { listOf(level) }
    val offOffset = if (canDisable) 1 else 0
    val maxIndex = (steps.size - 1 + offOffset).coerceAtLeast(0)

    fun stopFor(isEnabled: Boolean, value: String): Int {
        if (!isEnabled && canDisable) return 0
        val raw = steps.indexOfFirst { it.equals(value, ignoreCase = true) }
        return ((if (raw < 0) 0 else raw) + offOffset).coerceIn(0, maxIndex)
    }

    // The knob owns its position. It is seeded once per scale (model change or off-stop change)
    // and never re-seeded from [enabled]/[level] again: every attempt to follow the store echo
    // ended in a control that either snapped back or stopped accepting changes, because the write
    // is asynchronous and the first value to come back is always the pre-gesture one.
    var draft by remember(steps, canDisable) {
        mutableFloatStateOf(stopFor(enabled, level).toFloat())
    }
    // What this control last asked the caller to store. Compared locally instead of against the
    // incoming [level]/[enabled], which lag behind by a store round-trip: a stale prop made a
    // second gesture look like "no change" and the write was skipped.
    var lastSentEffort by remember(steps) { mutableStateOf<String?>(level) }
    var lastSentEnabled by remember(steps) { mutableStateOf<Boolean?>(enabled) }

    fun commit(index: Int) {
        if (canDisable && index == 0) {
            if (lastSentEnabled != false) {
                lastSentEnabled = false
                onEnabledChange(false)
            }
            return
        }
        val effort = steps[(index - offOffset).coerceIn(steps.indices)]
        if (lastSentEnabled != true) {
            lastSentEnabled = true
            onEnabledChange(true)
        }
        if (!effort.equals(lastSentEffort, ignoreCase = true)) {
            lastSentEffort = effort
            onLevelChange(effort)
        }
    }

    val activeStop = draft.roundToInt().coerceIn(0, maxIndex)
    val activeLabel = if (canDisable && activeStop == 0) {
        stringResource(R.string.thinking_off)
    } else {
        effortLabel(steps[(activeStop - offOffset).coerceIn(steps.indices)])
    }

    Column(
        // Fills the composer width: a fixed 280 dp column left a dead gap on the left.
        modifier = modifier
            .fillMaxWidth()
            // Bottom padding is zero so the closing hairline sits on the card's edge instead of
            // floating a gutter above the input.
            .padding(start = 18.dp, end = 18.dp, top = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.neurology_24),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.thinking_deep_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = activeLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (canDisable && activeStop == 0) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }

        Spacer(Modifier.height(10.dp))

        ThinkingParticleSlider(
            value = draft,
            maxValue = maxIndex,
            enabled = maxIndex > 0,
            onValueChange = { draft = it },
            onValueChangeFinished = {
                val index = draft.roundToInt().coerceIn(0, maxIndex)
                draft = index.toFloat()
                commit(index)
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (canDisable) {
                Text(
                    text = stringResource(R.string.thinking_off),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeStop == 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                )
            }
            steps.forEachIndexed { i, effort ->
                Text(
                    text = effortLabel(effort),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeStop == i + offOffset) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                )
            }
        }

        // A hairline instead of a border: the panel behind this card already has an edge, and
        // drawing a second outline around the slider read as two stacked frames.
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f),
        )
    }
}
