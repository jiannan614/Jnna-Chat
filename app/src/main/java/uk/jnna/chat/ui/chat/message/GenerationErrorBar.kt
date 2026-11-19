package uk.jnna.chat.ui.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.chat.StreamingTailAnchorHeight
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.util.NoAutoScrollSelectionContainer
import uk.jnna.chat.viewmodel.normalizePersistedGenerationErrorText

/** Shared neutral text presentation for terminal generation information. */
@Composable
internal fun GenerationTerminalText(
    text: String,
    modifier: Modifier = Modifier,
    selectable: Boolean = false,
    fillWidth: Boolean = false,
    normalizeError: Boolean = false,
) {
    val context = LocalContext.current
    val displayText = if (normalizeError) {
        normalizePersistedGenerationErrorText(context, text)
    } else {
        text
    }
    val textContent: @Composable () -> Unit = {
        Text(
            text = displayText,
            style = ChatType.body,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
    }
    Box(
        modifier = Modifier
            .heightIn(min = StreamingTailAnchorHeight)
            .then(modifier)
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
    ) {
        if (selectable) {
            NoAutoScrollSelectionContainer {
                textContent()
            }
        } else {
            textContent()
        }
    }
}

/** Shared presentation for a caller-owned generation error value. */
@Composable
internal fun GenerationErrorBar(
    errorText: String,
    modifier: Modifier = Modifier,
    precededByCard: Boolean = false,
    topPadding: Dp = if (precededByCard) 12.dp else 8.dp,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = topPadding,
                bottom = 4.dp,
            ),
    ) {
        GenerationTerminalText(
            text = errorText,
            selectable = true,
            fillWidth = true,
            normalizeError = true,
        )
    }
}

@Composable
internal fun StoppedGenerationBar(
    precededByCard: Boolean = false,
) {
    GenerationTerminalText(
        text = stringResource(R.string.generation_stopped),
        modifier = Modifier.padding(
            top = if (precededByCard) 12.dp else 8.dp,
        ),
    )
}
