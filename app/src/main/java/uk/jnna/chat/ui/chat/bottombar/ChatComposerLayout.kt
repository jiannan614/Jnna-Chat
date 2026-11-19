package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import uk.jnna.chat.R
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.util.noOpBringIntoView

/** Shared composer drawing; callers own drafts, attachment work and submission. */
@Composable
internal fun ChatComposerLayout(
    textFieldState: TextFieldState,
    focusRequester: FocusRequester,
    onInputFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    /**
     * Name of the model the next send goes to. Blank falls back to the app name, which is the
     * right prompt when nothing usable is selected yet.
     */
    placeholderModelName: String = "",
    statusContent: @Composable () -> Unit = {},
    attachmentContent: @Composable () -> Unit = {},
    controls: @Composable RowScope.() -> Unit,
) {
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    // A long draft used to push the conversation off the screen: the field grew without a ceiling
    // and the only way to scroll inside it was a separate full-screen mode. A third of the window
    // is now the most the composer may take; past that the draft scrolls inside the field, so a
    // long message still leaves the conversation readable above it.
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val maxInputHeight = with(LocalDensity.current) {
        (windowHeightPx / COMPOSER_MAX_SCREEN_FRACTION).toDp()
    }

    Box(modifier = modifier.fillMaxWidth().padding(start = COMPOSER_HOST_SIDE_PADDING, end = COMPOSER_HOST_SIDE_PADDING, top = COMPOSER_HOST_TOP_PADDING, bottom = COMPOSER_CONTROLS_INSET)) {
        Column(modifier = Modifier.fillMaxWidth()) {
            statusContent()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (allowSpatialTransitions) {
                            Modifier.animateContentSize(
                                animationSpec = tween(durationMillis = 400),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .zIndex(1f),
            ) {
        attachmentContent()

        Box(modifier = Modifier.fillMaxWidth().noOpBringIntoView()) {
            TextField(
                state = textFieldState,
                scrollState = scrollState,
                modifier = Modifier
                    // Any non-zero minimum replaces Material's 56 dp TextField minimum, which
                    // otherwise adds empty space under a single line; the content sets the height,
                    // and [maxInputHeight] stops it from eating the conversation.
                    .heightIn(min = TEXT_FIELD_MIN_HEIGHT, max = maxInputHeight)
                    .fillMaxWidth()
                    .then(inputModifier)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        onInputFocusChanged(focusState.isFocused)
                    }
                    .verticalScrollbar(
                        scrollState,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        topInset = COMPOSER_CORNER_CONTENT_INSET - COMPOSER_HOST_TOP_PADDING,
                    ),
                placeholder = {
                    Text(
                        // Naming the model makes the destination of the next send explicit; a
                        // bare "ask the app" prompt hid which endpoint was about to answer.
                        if (placeholderModelName.isBlank()) {
                            stringResource(R.string.ask_agora)
                        } else {
                            stringResource(R.string.ask_model, placeholderModelName)
                        },
                        style = ChatType.input,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        // Endpoint names run long ("deepseek-v4-flash-vision-exp"); a wrapping
                        // prompt would push the cursor line down before the user types.
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                // No line ceiling: the height constraint above is the ceiling. Limiting lines too
                // would clip the draft instead of letting it scroll inside the field.
                lineLimits = TextFieldLineLimits.MultiLine(1, Int.MAX_VALUE),
                contentPadding = PaddingValues(
                    start = COMPOSER_TEXT_START_INSET - COMPOSER_HOST_SIDE_PADDING,
                    top = COMPOSER_TEXT_TOP_INSET - COMPOSER_HOST_TOP_PADDING,
                    end = 16.dp,
                    bottom = COMPOSER_TEXT_CONTROLS_GAP - CONTROLS_ROW_TOP_PADDING,
                ),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    cursorColor = MaterialTheme.colorScheme.primary
                ),
                textStyle = ChatType.input.copy(color = MaterialTheme.colorScheme.onSurface)
            )
        }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = CONTROLS_ROW_TOP_PADDING, start = COMPOSER_CONTROLS_INSET - COMPOSER_HOST_SIDE_PADDING, end = COMPOSER_CONTROLS_INSET - COMPOSER_HOST_SIDE_PADDING), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            controls()
        }

        }
    }

}

/** Share of the window height the input field may occupy before it starts scrolling. */
private const val COMPOSER_MAX_SCREEN_FRACTION = 3

private val CONTROLS_ROW_TOP_PADDING = 4.dp
private val TEXT_FIELD_MIN_HEIGHT = 1.dp
