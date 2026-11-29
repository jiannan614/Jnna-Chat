package uk.jnna.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

private const val SettingsOverlayScrimAlpha = 0.20f
private const val SettingsOverlayEnterOffsetFraction = 0.25f
private const val SettingsOverlayEnterScale = 0.92f
private const val SettingsOverlayExitScale = 0.94f
private const val SettingsOverlaySpringVisibilityThreshold = 0.001f

internal data class SettingsOverlayTransform(
    val pageOffsetFraction: Float,
    val pageScale: Float,
)

internal fun settingsOverlayEnterTransform(
    allowSpatialTransitions: Boolean,
): SettingsOverlayTransform = if (allowSpatialTransitions) {
    SettingsOverlayTransform(
        pageOffsetFraction = SettingsOverlayEnterOffsetFraction,
        pageScale = SettingsOverlayEnterScale,
    )
} else {
    SettingsOverlayTransform(pageOffsetFraction = 0f, pageScale = 1f)
}

internal fun settingsOverlayExitTransform(
    allowSpatialTransitions: Boolean,
): SettingsOverlayTransform = if (allowSpatialTransitions) {
    SettingsOverlayTransform(
        pageOffsetFraction = 1f,
        pageScale = SettingsOverlayExitScale,
    )
} else {
    SettingsOverlayTransform(pageOffsetFraction = 0f, pageScale = 1f)
}

@Composable
internal fun SettingsOverlayHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onEnterFinished: () -> Unit = {},
    onExitFinished: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val scrimAlpha = remember { Animatable(0f) }
    val pageOffsetFraction = remember { Animatable(0f) }
    val pageAlpha = remember { Animatable(1f) }
    val pageScale = remember { Animatable(1f) }
    var renderOverlay by remember { mutableStateOf(visible) }
    val latestOnEnterFinished by rememberUpdatedState(onEnterFinished)
    val latestOnExitFinished by rememberUpdatedState(onExitFinished)

    // Motion policy changes while the overlay is already visible must not replay its entrance.
    // The latest policy is still observed when `visible` changes and a new enter/exit begins.
    LaunchedEffect(visible) {
        if (visible) {
            val enterTransform = settingsOverlayEnterTransform(allowSpatialTransitions)
            renderOverlay = true
            scrimAlpha.snapTo(0f)
            pageOffsetFraction.snapTo(enterTransform.pageOffsetFraction)
            pageAlpha.snapTo(0f)
            pageScale.snapTo(enterTransform.pageScale)
            if (allowSpatialTransitions) {
                listOf(
                    launch {
                        scrimAlpha.animateTo(
                            SettingsOverlayScrimAlpha,
                            animationSpec = tween(260),
                        )
                    },
                    launch {
                        pageOffsetFraction.animateTo(
                            0f,
                            // A slightly damped spring, not LowBouncy: the low-bounce spring kept
                            // converging for ~1 s after the visible motion ended, which read as
                            // "the switch takes 1–2 s". 0.9/500 settles inside ~350 ms with a
                            // whisper of overshoot.
                            animationSpec = spring(
                                dampingRatio = 0.9f,
                                stiffness = 500f,
                                visibilityThreshold = SettingsOverlaySpringVisibilityThreshold,
                            ),
                        )
                    },
                    launch { pageAlpha.animateTo(1f, animationSpec = tween(220)) },
                    launch {
                        pageScale.animateTo(
                            1f,
                            animationSpec = spring(
                                dampingRatio = 0.9f,
                                stiffness = 500f,
                                visibilityThreshold = SettingsOverlaySpringVisibilityThreshold,
                            ),
                        )
                    },
                ).joinAll()
            } else {
                pageOffsetFraction.snapTo(0f)
                pageScale.snapTo(1f)
                listOf(
                    launch {
                        scrimAlpha.animateTo(
                            SettingsOverlayScrimAlpha,
                            animationSpec = tween(260),
                        )
                    },
                    launch { pageAlpha.animateTo(1f, animationSpec = tween(220)) },
                ).joinAll()
            }
            latestOnEnterFinished()
        } else if (renderOverlay) {
            val exitTransform = settingsOverlayExitTransform(allowSpatialTransitions)
            if (allowSpatialTransitions) {
                listOf(
                    launch {
                        scrimAlpha.animateTo(
                            0f,
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                        )
                    },
                    launch {
                        pageOffsetFraction.animateTo(
                            exitTransform.pageOffsetFraction,
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                        )
                    },
                    launch {
                        pageAlpha.animateTo(
                            0f,
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                        )
                    },
                    launch {
                        pageScale.animateTo(
                            exitTransform.pageScale,
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                        )
                    },
                ).joinAll()
            } else {
                pageOffsetFraction.snapTo(exitTransform.pageOffsetFraction)
                pageScale.snapTo(exitTransform.pageScale)
                listOf(
                    launch {
                        scrimAlpha.animateTo(
                            0f,
                            animationSpec = tween(260),
                        )
                    },
                    launch { pageAlpha.animateTo(0f, animationSpec = tween(260)) },
                ).joinAll()
            }
            renderOverlay = false
            latestOnExitFinished()
        }
    }

    if (!renderOverlay) return

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(0f)
                .background(
                    Color.Black.copy(
                        alpha = scrimAlpha.value.coerceIn(0f, SettingsOverlayScrimAlpha),
                    ),
                )
                .pointerInput(onDismiss) {
                    detectTapGestures { onDismiss() }
                },
        )

        // The whole transition lives in one graphicsLayer block: translation, alpha and scale are
        // render-time properties. The old `Modifier.offset { }` was a *layout* modifier — every
        // animation frame re-placed the page, re-ran every `onGloballyPositioned` in the settings
        // tree, and several of those wrote shared state: each glass card's pane box, and the
        // wallpaper's `backdrop.boxInWindow`, which the *chat* screen's panes read for their slice
        // alignment. The exit's final frame parked that shared box fully outside the window, so the
        // first frame back in chat sampled the slice from the wrong region and every pane visibly
        // repainted — the "由原生重新渲染到液体" the owner kept reporting. With the transform in
        // the render phase the layout never moves, no callback fires, and the backdrop stays
        // exactly where chat left it. It also makes the transition cheap: the page renders once
        // into its layer and each frame only re-composites it.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
                .graphicsLayer {
                    translationX = if (allowSpatialTransitions) {
                        widthPx * pageOffsetFraction.value
                    } else {
                        0f
                    }
                    alpha = pageAlpha.value.coerceIn(0f, 1f)
                    val resolvedScale = if (allowSpatialTransitions) pageScale.value else 1f
                    scaleX = resolvedScale
                    scaleY = resolvedScale
                },
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                content()
            }

            if (!visible) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .consumePointerInput(),
                )
            }
        }
    }
}

private fun Modifier.consumePointerInput(): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            }
        }
    }
