package uk.jnna.chat.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy

/**
 * One expansion animation for the settings pages: the block fades in and out, and only travels its
 * height when the user has not asked for reduced motion.
 *
 * 53: 网络与代理 mixed three reveal behaviours — a hard switch for the compliance note and the proxy
 * credentials, `AnimatedVisibility`'s default expand+fade for a tunnel node — while the provider and
 * model pages used a plain fade. The pages are one settings surface, so they reveal the same way:
 * [SettingsFade] is the single implementation, and [LocalAgoraMotionPolicy] decides whether height
 * may travel at all. The `key` mirrors the provider groups: the block is re-laid-out for a new reveal
 * rather than animated up from its previous height.
 */
@Composable
internal fun SettingsFade(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val transitionState = remember { MutableTransitionState(visible) }
    transitionState.targetState = visible
    key(transitionState) {
        AnimatedVisibility(
            visibleState = transitionState,
            enter = if (allowSpatialTransitions) expandVertically() + fadeIn() else fadeIn(),
            exit = if (allowSpatialTransitions) shrinkVertically() + fadeOut() else fadeOut(),
            modifier = modifier,
        ) {
            content()
        }
    }
}
