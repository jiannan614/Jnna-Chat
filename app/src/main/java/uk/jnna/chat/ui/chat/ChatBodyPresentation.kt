package uk.jnna.chat.ui.chat

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.ui.components.TypewriterMode
import uk.jnna.chat.ui.components.TypewriterText
import uk.jnna.chat.ui.motion.AgoraMotionPolicy
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator

internal fun AnimatedContentTransitionScope<Boolean>.chatMainContentTransition(
    motionPolicy: AgoraMotionPolicy,
    pivotY: Float,
): ContentTransform {
    val targetNewChat = targetState
    val initialNewChat = initialState

    return if (targetNewChat && targetNewChat != initialNewChat) {
        val fadeInSpec = tween<Float>(500)
        val enter = if (motionPolicy.allowSpatialTransitions) {
            val enterSpec = tween<Float>(
                700,
                easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1.0f),
            )
            fadeIn(animationSpec = fadeInSpec) +
                scaleIn(
                    initialScale = 0.6f,
                    transformOrigin = TransformOrigin(0.5f, pivotY),
                    animationSpec = enterSpec,
                )
        } else {
            fadeIn(animationSpec = fadeInSpec)
        }
        enter
            .togetherWith(fadeOut(animationSpec = tween(300)))
    } else if (!targetNewChat && !initialNewChat) {
        // Switching between existing conversations: no animation
        EnterTransition.None togetherWith ExitTransition.None
    } else {
        // Returning from new-chat to an existing conversation
        fadeIn(animationSpec = tween(300))
            .togetherWith(fadeOut(animationSpec = tween(300)))
    }
}

@Composable
internal fun ChatWelcomeContent(
    bottomBarHeight: Dp,
    topBarH: Dp,
    newChatEntryId: Long,
    newChatMotion: NewChatMotionPolicy,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            // The composer reports only its own bar height; with the keyboard up the IME inset is
            // extra, and without it the greeting centres in a region that runs under the keyboard.
            .imePadding()
            .padding(bottom = bottomBarHeight),
        contentAlignment = Alignment.TopCenter
    ) {
        // Measured outside the scroll container: a scrollable child receives infinite height
        // constraints, so a BoxWithConstraints inside one reports Infinity.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // Centre the greeting in the room that is actually left, not in the whole window.
            // The old formula aligned its top edge at half the window height, so when the keyboard
            // opened the composer grew upward and swallowed the text even though the conversation
            // was empty. A viewport-tall column keeps it centred and lets it scroll if it ever
            // gets taller than the room.
            val viewport = maxHeight
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = viewport),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // A new chat recomputes the clock; an existing empty one keeps the greeting it
                    // was composed with instead of silently changing text under the user mid-frame.
                    val hour = remember(newChatEntryId) { java.time.LocalTime.now().hour }
                    val welcomeText = stringResource(greetingResForHour(hour))
                    TypewriterText(
                        text = welcomeText,
                        animationKey = newChatEntryId,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        typeSpeedMs = 100,
                        animate = newChatMotion.animateWelcomeText,
                        mode = TypewriterMode.TEXT_GRADIENT,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.ChatSelectionOverlay(
    shareSelectionActive: Boolean,
    motionPolicy: AgoraMotionPolicy,
    bottomBarHeight: Dp,
    selectableShareMessageIds: Set<String>,
    selectedShareMessageIds: Set<String>,
    conversationInteraction: ConversationInteractionProjection,
    haptics: AgoraHaptics,
    onShareMessages: (Set<String>) -> Unit,
) {
    AnimatedVisibility(
        visible = shareSelectionActive,
        enter = if (motionPolicy.allowSpatialTransitions) {
            fadeIn(tween(220)) + scaleIn(
                initialScale = 0.86f,
                animationSpec = tween(220),
            )
        } else {
            fadeIn(tween(220))
        },
        exit = if (motionPolicy.allowSpatialTransitions) {
            fadeOut(tween(180)) + scaleOut(
                targetScale = 0.86f,
                animationSpec = tween(180),
            )
        } else {
            fadeOut(tween(180))
        },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottomBarHeight + 10.dp),
    ) {
        ShareSelectionFab(
            allSelected = selectableShareMessageIds.isNotEmpty() &&
                selectedShareMessageIds.containsAll(selectableShareMessageIds),
            hasSelection = selectedShareMessageIds.isNotEmpty(),
            onDismiss = {
                conversationInteraction.dismissShareSelection()
            },
            onToggleAll = {
                haptics.selection()
                conversationInteraction.toggleAllShareMessages()
            },
            onConfirm = {
                val selection = conversationInteraction.takeShareSelection()
                if (selection.isNotEmpty()) {
                    onShareMessages(selection)
                }
            },
        )
    }
}

@Composable
internal fun ChatSwitchingOverlay(
    isSwitching: Boolean,
    isTransitioningToNewChat: Boolean,
    topBarHeight: Dp,
    bottomBarHeight: Dp,
) {
    AnimatedVisibility(
        visible = isSwitching && !isTransitioningToNewChat,
        enter = fadeIn(animationSpec = tween(200)),
        exit = fadeOut(animationSpec = tween(200))
    ) {
        // The loading veil is itself a glass pane, not a solid plate. A solid
        // `colorScheme.background` erased the wallpaper for the whole load — the background must
        // stay resident, and the pane's pre-blurred slice *is* the "blur this background, then
        // load the content over it" transition the owner described. Which texture that blur has
        // follows the user's material switch for free: liquid style renders the clear-glass
        // renderer (sharp slice, thin film), acrylic style its own frosted renderer. Glass off
        // degrades to the same solid surface as before.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSurface(
                    shape = RectangleShape,
                    weight = GlassWeight.PANEL,
                    backdrop = true,
                )
                // Being the topmost hit target keeps touches away from the covered sibling content.
                // Events are not consumed, so ancestor gestures such as the drawer swipe still work.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                }
                .padding(top = topBarHeight, bottom = bottomBarHeight),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(48.dp),
                strokeWidth = 5.dp,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
