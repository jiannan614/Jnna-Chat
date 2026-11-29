package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface

/** Original chat bar surface and inset ownership, shared by both transports. */
@Composable
internal fun ChatComposerSurface(
    onBarHeightChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: @Composable () -> Unit = {},
    contentMaxWidth: Dp = Dp.Unspecified,
    /** The function drawer sits below the composer and pushes it up, like a keyboard. */
    drawerOpen: Boolean = false,
    drawer: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // The drawer takes the keyboard's place. Hiding the IME here (rather than in the chat screen)
    // keeps the rule with the component that owns both; clearing focus also stops the input from
    // immediately reclaiming the keyboard a frame later.
    LaunchedEffect(drawerOpen) {
        if (drawerOpen) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // While the drawer is open the IME is being dismissed, so reading its stale inset
                // would lift the drawer off the bottom and let it fill the keyboard's old space.
                // Outside that window, the union is the single inset that applies: the keyboard
                // inset already covers the navigation bar.
                .windowInsetsPadding(
                    if (drawerOpen) WindowInsets.navigationBars
                    else WindowInsets.navigationBars.union(WindowInsets.ime),
                ),
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = contentMaxWidth)
                    .fillMaxWidth()
                    .onSizeChanged {
                        onBarHeightChanged(it.height.toFloat())
                    }
                    .padding(8.dp),
            ) {
                backdrop()

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    // The single pane for the whole composer. Painting the shell here and a second
                    // pane inside the layout stacked two cards on top of each other; input field
                    // and button row now share this one.
                    color = Color.Transparent,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    shape = CHAT_BOTTOM_BAR_OUTER_SHAPE,
                ) {
                    Box(
                        modifier = Modifier.glassSurface(
                            shape = CHAT_BOTTOM_BAR_OUTER_SHAPE,
                            weight = GlassWeight.THIN,
                            interactive = true,
                            backdrop = true,
                        ),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        content()
                    }
                }
            }

            // Expand/shrink (not slide) is what makes the composer above move up with the panel:
            // the drawer occupies real layout space, exactly like the keyboard it replaces.
            AnimatedVisibility(
                visible = drawerOpen,
                enter = expandVertically(
                    expandFrom = Alignment.Bottom,
                    animationSpec = tween(durationMillis = 220),
                ) + fadeIn(tween(durationMillis = 160)),
                exit = shrinkVertically(
                    shrinkTowards = Alignment.Bottom,
                    animationSpec = tween(durationMillis = 180),
                ) + fadeOut(tween(durationMillis = 120)),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = contentMaxWidth)
                            .fillMaxWidth(),
                    ) {
                        drawer()
                    }
                }
            }
        }
    }
}
