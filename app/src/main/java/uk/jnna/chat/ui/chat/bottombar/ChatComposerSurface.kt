package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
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
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Transparent,
    ) {
        Column {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = contentMaxWidth)
                    .fillMaxWidth()
                    .onSizeChanged {
                        onBarHeightChanged(it.height.toFloat())
                    }
                    // The keyboard inset already covers the navigation bar while it is up, so adding
                    // the two tried to lift the composer by one extra nav-bar height and dropped it
                    // back once the animation settled. The union is the single inset that applies.
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.ime),
                    )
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
                        ),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
