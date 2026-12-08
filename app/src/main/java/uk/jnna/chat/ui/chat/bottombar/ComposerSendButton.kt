package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.model.SelectedAttachment
import uk.jnna.chat.ui.chat.message.COMPOSER_ICON_CROSSFADE_DURATION_MS
import uk.jnna.chat.ui.chat.rememberImageJobSendBlocked
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import uk.jnna.chat.viewmodel.ConversationComposerSnapshot
import uk.jnna.chat.viewmodel.ConversationComposerSubmissionController
import uk.jnna.chat.viewmodel.ConversationComposerSubmissionSnapshot
import androidx.compose.foundation.interaction.MutableInteractionSource
import uk.jnna.chat.ui.motion.pressFeedback
import androidx.compose.runtime.remember

private enum class ComposerActionIcon {
    BUSY,
    STOP,
    SEND,
}

internal fun composerSendActionEnabled(
    submission: ConversationComposerSubmissionSnapshot,
    isSwitching: Boolean,
    isStopping: Boolean,
    showStop: Boolean,
    canSend: Boolean,
    canSendQueued: Boolean = false,
): Boolean = when {
    isSwitching || isStopping || submission.isSubmitting || submission.isAcceptedPendingClear -> false
    submission.isWaiting -> true
    else -> showStop || canSend || canSendQueued
}

@Composable
internal fun ComposerSendButton(
    textFieldState: TextFieldState,
    ownerId: String,
    snapshot: ConversationComposerSnapshot,
    submissionController: ConversationComposerSubmissionController,
    submission: ConversationComposerSubmissionSnapshot,
    isLoading: Boolean,
    isSwitching: Boolean,
    isStopping: Boolean = false,
    isModelValid: Boolean,
    hasQueuedSends: Boolean = false,
    onSendQueued: () -> Unit = {},
    onStopGeneration: () -> Unit,
) {
    val haptics = LocalAgoraHaptics.current

    val textIsEmpty = textFieldState.text.isBlank()
    val attachmentsIsEmpty = snapshot.attachments.isEmpty()
    val showStop = isLoading && !isStopping && textIsEmpty && attachmentsIsEmpty
    // §16: a bridged image job for this conversation is still out; the next message has to wait
    // for it, or the reply races the picture and pretends the picture never happened.
    val imageJobBlocked = rememberImageJobSendBlocked(ownerId)
    val canSend = snapshot.loaded &&
        (textFieldState.text.isNotBlank() || snapshot.attachments.isNotEmpty()) &&
        isModelValid && !isSwitching && !isStopping && !submission.isFrozen && !imageJobBlocked
    // Idle with a non-empty queue: the button sends the queue instead of staying dead, so a batch
    // left behind by a failed drain can be delivered without typing a new message.
    val canSendQueued = hasQueuedSends && !isLoading && !isSwitching && !isStopping &&
        textIsEmpty && attachmentsIsEmpty && isModelValid && !submission.isFrozen && !imageJobBlocked
    val isActionable = composerSendActionEnabled(
        submission = submission,
        isSwitching = isSwitching,
        isStopping = isStopping,
        showStop = showStop,
        canSend = canSend,
        canSendQueued = canSendQueued,
    )
    ComposerSendButton(
        isActionable = isActionable,
        isBusy = isStopping || submission.isFrozen,
        showStop = showStop,
        onClick = {
            if (!isActionable) return@ComposerSendButton
            when {
                submission.isWaiting -> {
                    haptics.selection()
                    submissionController.cancelWaiting(ownerId)
                }
                showStop -> onStopGeneration()
                canSend -> submissionController.submit(
                    ownerId = ownerId,
                    text = textFieldState.text.toString(),
                    attachmentIds = snapshot.attachments.map(SelectedAttachment::localId),
                )
                canSendQueued -> {
                    haptics.selection()
                    onSendQueued()
                }
            }
        },
    )
}

@Composable
@OptIn(ExperimentalAnimationApi::class)
internal fun ComposerSendButton(
    isActionable: Boolean,
    isBusy: Boolean,
    showStop: Boolean = false,
    onBusyShown: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val icon = when {
        isBusy -> ComposerActionIcon.BUSY
        showStop -> ComposerActionIcon.STOP
        else -> ComposerActionIcon.SEND
    }
    val transition = updateTransition(targetState = icon, label = "composerActionIcon")
    val latestBusyShown by rememberUpdatedState(onBusyShown)
    LaunchedEffect(isBusy, transition.currentState, transition.isRunning) {
        if (isBusy && transition.currentState == ComposerActionIcon.BUSY && !transition.isRunning && latestBusyShown != null) {
            withFrameNanos { }
            latestBusyShown?.invoke()
        }
    }
    val containerColor by animateColorAsState(
        targetValue = if (isActionable) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(durationMillis = 400),
        label = "fabContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isActionable) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 400),
        label = "fabContent",
    )

    // The primary action of the whole screen: it gets the deepest press give in the app.
    val pressSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = isActionable,
        modifier = Modifier.size(COMPOSER_CONTROL_HEIGHT).pressFeedback(pressSource, scale = 0.92f),
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 0.dp,
        interactionSource = pressSource,
    ) {
        Box(contentAlignment = Alignment.Center) {
            transition.Crossfade(
                animationSpec = tween(
                    durationMillis = COMPOSER_ICON_CROSSFADE_DURATION_MS,
                    easing = LinearEasing,
                ),
            ) { renderedIcon ->
                when (renderedIcon) {
                    ComposerActionIcon.BUSY -> CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 3.dp,
                        color = contentColor,
                    )
                    ComposerActionIcon.STOP -> Icon(
                        Icons.Default.Stop,
                        stringResource(R.string.action),
                        modifier = Modifier.size(24.dp),
                    )
                    ComposerActionIcon.SEND -> Icon(
                        Icons.Default.ArrowUpward,
                        stringResource(R.string.action),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}
