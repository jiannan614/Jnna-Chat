package uk.jnna.chat.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import uk.jnna.chat.ui.motion.pressFeedback

/**
 * `IconButton` with iOS press feedback.
 *
 * Android's icon buttons answer a tap with a circular ripple that spills far outside the 24 dp
 * glyph; on a dense top bar or a composer row that reads as noise. The scale layer keeps the ripple
 * (it is still the platform contract, and it carries the focus/hover states) but adds the physical
 * give the finger expects.
 *
 * Signature mirrors `IconButton` for the parameter names the app actually uses, so call sites swap
 * by name and nothing else moves.
 */
@Composable
fun IosIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        modifier = modifier.pressFeedback(source),
        enabled = enabled,
        interactionSource = source,
        content = content,
    )
}
