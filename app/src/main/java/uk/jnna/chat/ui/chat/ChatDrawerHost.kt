@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package uk.jnna.chat.ui.chat

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import uk.jnna.chat.ui.theme.LocalAppearanceEffects
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import uk.jnna.chat.ui.motion.AgoraMotionPolicy
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val DRAWER_MAX_WIDTH = 360.dp
internal val CHAT_APP_WIDTH_THRESHOLD = 600.dp
internal const val DRAWER_TWEEN_DURATION_MILLIS = 300

/**
 * Every layout that is not side-by-side gets the **full** width. Two owner reports landed here:
 * the 420 dp threshold misjudged most modern phones (a 1080×2400 panel at 480 dpi is exactly
 * 420 dp) and, after raising it, wide phones in the 600 dp+ class still left a strip of chat
 * visible beside the panel — a permanently leaked edge. A capped width only makes sense when the
 * drawer sits *next to* content (side-by-side on tablets); in the modal case any visible sliver of
 * chat reads as a rendering bug, so the panel covers the screen.
 */
internal fun drawerWidthFor(screenWidth: Dp): Dp =
    if (usesSideBySideDrawer(screenWidth)) DRAWER_MAX_WIDTH else screenWidth

internal fun usesSideBySideDrawer(screenWidth: Dp): Boolean =
    screenWidth > DRAWER_MAX_WIDTH + CHAT_APP_WIDTH_THRESHOLD

internal fun resolveDrawerSettleTarget(
    velocity: Float,
    revealedPosition: Float,
    drawerWidth: Float,
): DrawerValue = when {
    velocity > 0f -> DrawerValue.Open
    velocity < 0f -> DrawerValue.Closed
    revealedPosition >= drawerWidth / 2f -> DrawerValue.Open
    else -> DrawerValue.Closed
}

@Stable
internal class ChatDrawerState internal constructor(
    private val anchoredState: AnchoredDraggableState<DrawerValue>,
) {
    private var drawerWidthPx by mutableFloatStateOf(0f)
    private var drawerEnabled by mutableStateOf(true)

    var sideBySide by mutableStateOf(false)
        private set

    val offsetPx: Float
        get() = anchoredState.offset.takeUnless(Float::isNaN)
            ?: if (anchoredState.currentValue == DrawerValue.Open) 0f else -drawerWidthPx

    val progress: Float
        get() = if (drawerWidthPx > 0f) {
            ((offsetPx + drawerWidthPx) / drawerWidthPx).coerceIn(0f, 1f)
        } else {
            0f
        }

    val isVisible: Boolean
        get() = progress > 0f

    val shouldHandleBack: Boolean
        get() = !sideBySide && isVisible

    val isAnimationRunning: Boolean
        get() = anchoredState.isAnimationRunning

    fun updateLayout(drawerWidthPx: Float, sideBySide: Boolean, drawerEnabled: Boolean) {
        if (drawerWidthPx <= 0f) return
        this.drawerWidthPx = drawerWidthPx
        this.sideBySide = sideBySide
        this.drawerEnabled = drawerEnabled
        anchoredState.updateAnchors(
            DraggableAnchors {
                DrawerValue.Closed at -drawerWidthPx
                DrawerValue.Open at 0f
            },
            anchoredState.targetValue,
        )
    }

    fun dispatchRawDelta(delta: Float) {
        if (drawerEnabled && !sideBySide) anchoredState.dispatchRawDelta(delta)
    }

    /**
     * Claim the drawer at user-input priority so a touch during a settle animation stops it.
     *
     * The running animation writes the offset from its own coroutine, so raw drag deltas alone are
     * overwritten every frame and the drawer cannot be caught mid-flight. Claiming the drag cancels
     * that animation and leaves the offset exactly where the finger arrived; the drag then steers
     * from there and the usual release settles it.
     */
    suspend fun takeOverAnimation() {
        if (!drawerEnabled || sideBySide) return
        anchoredState.anchoredDrag(MutatePriority.UserInput) { }
    }

    suspend fun settle(velocity: Float, motionPolicy: AgoraMotionPolicy) {
        if (!drawerEnabled || sideBySide || drawerWidthPx <= 0f) return
        animateTo(
            resolveDrawerSettleTarget(
                velocity = velocity,
                revealedPosition = offsetPx + drawerWidthPx,
                drawerWidth = drawerWidthPx,
            ),
            motionPolicy,
        )
    }

    suspend fun toggle(motionPolicy: AgoraMotionPolicy) {
        if (!drawerEnabled) return
        val target = if (anchoredState.targetValue == DrawerValue.Open) {
            DrawerValue.Closed
        } else {
            DrawerValue.Open
        }
        animateTo(target, motionPolicy)
    }

    suspend fun closeFromContent(motionPolicy: AgoraMotionPolicy) {
        if (!sideBySide) animateTo(DrawerValue.Closed, motionPolicy)
    }

    suspend fun closeFromBack(motionPolicy: AgoraMotionPolicy) {
        if (shouldHandleBack) animateTo(DrawerValue.Closed, motionPolicy)
    }

    suspend fun forceClosed(motionPolicy: AgoraMotionPolicy) {
        animateTo(DrawerValue.Closed, motionPolicy)
    }
    suspend fun openImmediately() {
        if (drawerEnabled) anchoredState.snapTo(DrawerValue.Open)
    }

    private suspend fun animateTo(target: DrawerValue, motionPolicy: AgoraMotionPolicy) {
        if (target == DrawerValue.Open && !drawerEnabled) return
        if (motionPolicy.allowSpatialTransitions) {
            anchoredState.animateTo(
                target,
                tween(
                    durationMillis = DRAWER_TWEEN_DURATION_MILLIS,
                    easing = LinearOutSlowInEasing,
                ),
            )
        } else {
            anchoredState.snapTo(target)
        }
    }
}

@Composable
internal fun rememberChatDrawerState(): ChatDrawerState = remember {
    ChatDrawerState(AnchoredDraggableState(DrawerValue.Closed))
}

@Composable
internal fun ChatDrawerHost(
    state: ChatDrawerState,
    /**
     * False also force-closes a drawer that is already open, so a caller can pass "the gesture is
     * off right now" without a second close path. The chat screen uses it to keep the "+" panel and
     * the side drawer from standing at once: both answer "more", and two of them stacked is what
     * put a half-open conversation list on top of the panel.
     */
    drawerEnabled: Boolean,
    motionPolicy: AgoraMotionPolicy,
    onDrawerProgress: (Float) -> Unit,
    drawerContent: @Composable (drawerWidth: Dp, closeFromContent: suspend () -> Unit) -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrimInteractionSource = remember { MutableInteractionSource() }
    val screenWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val drawerWidth = drawerWidthFor(screenWidth)
    val drawerWidthPx = with(density) { drawerWidth.toPx() }
    val sideBySide = usesSideBySideDrawer(screenWidth)

    SideEffect {
        state.updateLayout(
            drawerWidthPx = drawerWidthPx,
            sideBySide = sideBySide,
            drawerEnabled = drawerEnabled,
        )
    }
    LaunchedEffect(drawerEnabled, motionPolicy.allowSpatialTransitions) {
        if (!drawerEnabled) state.forceClosed(motionPolicy)
    }

    val progress = state.progress
    LaunchedEffect(progress) { onDrawerProgress(progress) }
    val dragState = rememberDraggableState(state::dispatchRawDelta)
    val dragModifier = if (drawerEnabled && !sideBySide) {
        Modifier.draggable(
            state = dragState,
            orientation = Orientation.Horizontal,
            enabled = true,
            startDragImmediately = state.isAnimationRunning,
            onDragStarted = { state.takeOverAnimation() },
            onDragStopped = { velocity -> state.settle(velocity, motionPolicy) },
        )
    } else {
        Modifier
    }

    Box(modifier = Modifier.fillMaxSize().then(dragModifier)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (sideBySide) {
                        Modifier.padding(start = drawerWidth * progress)
                    } else {
                        Modifier
                    }
                )
                // No live blur here on purpose. A full-screen `RenderEffect` needs an offscreen
                // layer every frame; when the compositor cannot allocate one it drops the effect
                // SILENTLY — the drawer looked blurred the first time and plain the second, with no
                // error anywhere. The pane's own slice is a pre-blurred bitmap and cannot fail, so
                // the material now depends on that instead. A dim scrim separates the drawer from
                // the conversation, exactly like a platform navigation drawer.
                ,
        ) {
            content()
        }

        if (!sideBySide && progress > 0f) {
            // The drawer is a *material*, and a material only reads as one when what is behind it
            // is pushed back. iOS blurs the content; we cannot, so the scrim does the separating.
            // Without it a near-opaque wallpaper pane is indistinguishable from the wallpaper
            // itself — the drawer looked like bare text on the photo.
            val darkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
            val scrimColor = MaterialTheme.colorScheme.scrim.copy(
                alpha = if (darkSurface) 0.55f else 0.28f,
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .zIndex(1f)
                    .background(scrimColor.copy(alpha = scrimColor.alpha * progress))
                    .clickable(
                        interactionSource = scrimInteractionSource,
                        indication = null,
                        onClick = {
                            scope.launch { state.closeFromContent(motionPolicy) }
                        },
                    ),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(drawerWidth)
                .offset { IntOffset(state.offsetPx.roundToInt(), 0) }
                .zIndex(2f),
        ) {
            drawerContent(drawerWidth) { state.closeFromContent(motionPolicy) }
        }
    }
}
