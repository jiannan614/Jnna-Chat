package uk.jnna.chat.ui.motion

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

/**
 * iOS-style touch feedback: the surface itself shrinks a little under the finger and springs back
 * on release. Android's answer to "did I tap that?" is a ripple; iOS's is the element giving way.
 * The app uses both — the ripple stays because it is the platform contract, the scale is what makes
 * the touch feel physical.
 *
 * The scale is applied in a `graphicsLayer`, so it never triggers relayout: a pressed row inside a
 * `LazyColumn` does not re-measure the list.
 */
internal object IosPress {
    /** How far a tappable surface sinks. Deeper than the pane-level press give, still subtle. */
    const val SCALE = 0.965f

    /**
     * Fast on the way down, slightly bouncy on the way back. Damping below 1 is what separates a
     * "physical" button from a linear tween.
     */
    val Spring = spring<Float>(dampingRatio = 0.62f, stiffness = 1200f)

    /** Dialog entrance: rises from 92% scale while fading in, the way an iOS alert appears. */
    const val ENTER_SCALE_FROM = 0.92f
}

/**
 * Scale for a surface whose press state is already tracked by [interactionSource].
 *
 * Use this on components that own their own pointer handling (`IconButton`, `DropdownMenuItem`,
 * `Surface(onClick = …)`) and therefore cannot go through [iosClickable]: pass the same source the
 * component uses and the layer will follow the real pressed state.
 */
@Composable
internal fun Modifier.pressFeedback(
    interactionSource: MutableInteractionSource,
    scale: Float = IosPress.SCALE,
): Modifier {
    val reduceMotion = LocalAgoraMotionPolicy.current.reduceMotion
    val pressed by interactionSource.collectIsPressedAsState()
    val current by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) scale else 1f,
        animationSpec = IosPress.Spring,
        label = "iosPress",
    )
    return this.graphicsLayer {
        scaleX = current
        scaleY = current
    }
}

/**
 * `clickable` with iOS press feedback, for rows and cards that do not already own an
 * interaction source. Creates one, so the ripple and the scale always agree.
 *
 * Kept as an extension rather than a wrapper composable so it drops into the 40-odd places that
 * already call `.clickable { }` without disturbing their layout.
 */
internal fun Modifier.iosClickable(
    enabled: Boolean = true,
    scale: Float = IosPress.SCALE,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val reduceMotion = LocalAgoraMotionPolicy.current.reduceMotion
    val pressed by source.collectIsPressedAsState()
    val current by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) scale else 1f,
        animationSpec = IosPress.Spring,
        label = "iosClickablePress",
    )
    this
        .graphicsLayer {
            scaleX = current
            scaleY = current
        }
        .clickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}

/**
 * The spring used for scale-driven entrances (dialogs). Opacity is usually a tween on top of this:
 * a fade that overshoots looks like a flicker, a scale that overshoots looks alive.
 */
internal val IosEnterSpring = spring<Float>(
    dampingRatio = 0.82f,
    stiffness = Spring.StiffnessMediumLow,
)
