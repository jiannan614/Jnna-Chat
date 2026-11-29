package uk.jnna.chat.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.unit.dp
import uk.jnna.chat.ui.theme.LocalAppearanceEffects

/**
 * Frost the conversation behind the function drawer. Kept here so ChatApp only has to chain one
 * modifier; the material gate still lives with the appearance setting.
 */
@Composable
internal fun Modifier.functionDrawerBackdrop(): Modifier {
    val effects = LocalAppearanceEffects.current
    val canBlur = effects.glassEnabled &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    return if (canBlur) blur(18.dp, BlurredEdgeTreatment.Unbounded) else this
}

/**
 * The drawer must not be the only way to close itself: a tap anywhere outside and the system Back
 * gesture both dismiss it. The composer is a later sibling in the chat root, so its controls stay
 * above this scrim and remain tappable.
 *
 * The scrim exists only while [visible]: a full-screen clickable layer left in the tree would be
 * the topmost hit target for the whole screen, swallowing every tap meant for the top bar
 * (drawer menu, new chat, overflow) and every drag meant for the message list. The Back handler is
 * gated for the same reason — an unconditional one steals the system Back gesture from navigation.
 */
@Composable
internal fun FunctionDrawerDismissScrim(visible: Boolean, onDismiss: () -> Unit) {
    BackHandler(enabled = visible, onBack = onDismiss)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(120)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = null, indication = null, onClick = onDismiss)
                .background(MaterialThemeScrim),
        )
    }
}

private val MaterialThemeScrim
    @Composable get() = androidx.compose.material3.MaterialTheme.colorScheme.scrim.copy(alpha = 0.10f)
