package uk.jnna.chat.ui.theme

import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import uk.jnna.chat.ui.components.findDialogWindow
import uk.jnna.chat.ui.motion.IosEnterSpring
import uk.jnna.chat.ui.motion.IosPress
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy

/*
 * One dialog shell for the whole app.
 *
 * Before this file every dialog was a Material `AlertDialog` whose window painted its own dim,
 * whose surface was opaque, and which appeared instantly. Three consequences: the pane had to be
 * pushed to ~97% opaque so chat text would not read through it, there was no way to blur what was
 * behind the window, and opening one felt like a system modal rather than part of the app.
 *
 * The shell fixes all three at once: the window blurs its backdrop (API 31+), the pane can therefore
 * stay translucent, and the card scales in. That is the iOS sheet look, and it costs one window flag.
 */

/**
 * Blurs whatever is behind the current dialog window and removes the platform dim, so the shell can
 * animate its own scrim.
 *
 * Returns whether the blur was actually applied. Cross-window blur needs API 31+ and a device that
 * has not disabled it; when it is unavailable the material must stay dense, which is exactly what
 * the returned flag controls. Below 31 the result is a solid frosted card instead of a ghost.
 */
@Composable
internal fun rememberCrossWindowBlur(radius: Dp = 26.dp, dim: Float? = 0f): Boolean {
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { radius.roundToPx() }
    val window = findDialogWindow(view)
    var applied by remember { mutableStateOf(false) }
    // A film material is opaque: asking the system to blur behind it would burn a whole extra GPU
    // pass to produce something the user can never see. Whether a material wants the blur is its
    // own property now, not a `== LIQUID` check living in a dialog.
    val wantsBlur = LocalAppearanceEffects.current.let {
        it.glassEnabled && glassMaterialSpec(it.glassStyle).blursBehind
    }

    SideEffect {
        if (window == null || !wantsBlur || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            applied = false
            return@SideEffect
        }
        applied = applyDialogBlur(window, radiusPx, dim)
    }
    // The dialog window is created and shown around this composition, and `show()` rewrites the
    // window attributes — a radius set during composition is silently reset to 0. Re-apply once the
    // window has drawn its first frame, which is the first moment the value survives.
    LaunchedEffect(window, radiusPx, dim, wantsBlur) {
        if (window == null || !wantsBlur || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return@LaunchedEffect
        }
        withFrameNanos { }
        applied = applyDialogBlur(window, radiusPx, dim)
    }
    return applied
}

private fun applyDialogBlur(
    window: android.view.Window,
    radiusPx: Int,
    dim: Float?,
): Boolean = runCatching {
    val params = window.attributes
    if (dim != null && (params.dimAmount != dim ||
            params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0)
    ) {
        // The shell owns the scrim; the platform dim would double it and cannot be animated.
        window.setDimAmount(dim)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
    // Only touch the window when the values actually differ. `SideEffect` runs after EVERY
    // recomposition, and assigning `window.attributes` always dispatches a window relayout — the
    // old unconditional write relaid the dialog out on every frame it recomposed, which is how a
    // scrolling list or a text field inside a dialog could stall the main thread.
    if (params.blurBehindRadius != radiusPx ||
        params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND == 0
    ) {
        // Written directly rather than through setBackgroundBlurRadius(): the setter is a no-op
        // once the dialog window has been shown, while a params assignment is dispatched.
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        params.blurBehindRadius = radiusPx
        window.attributes = params
    }
    true
}.getOrDefault(false)

/**
 * Whether this device will actually blur one window behind another.
 *
 * Needed by surfaces whose glass modifier is *built* outside the sheet/dialog window but *rendered*
 * inside it: they have to choose their tint before they can get a `Window` handle. When this returns
 * false — pre-31, or the system flag is off under battery saver — the pane stays dense.
 */
@Composable
internal fun rememberCrossWindowBlurSupport(): Boolean {
    val context = LocalContext.current
    // Deliberately NOT remembered: the platform flips `isCrossWindowBlurEnabled` off under memory
    // pressure, and a cached `true` kept drawing a thin pane over a sharp backdrop — the blur
    // silently stopped, the pane kept pretending it was there, and text started showing through.
    // The lookup is a local service call, cheap enough to redo per composition.
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching {
        context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }.getOrDefault(false)
}

/**
 * Applies the backdrop blur to the dialog/sheet window this is composed into.
 *
 * Call it from sheet *content*, which is the only place that knows it is inside such a window.
 */
@Composable
internal fun SheetBackdropBlur(radius: Dp = 26.dp) {
    rememberCrossWindowBlur(radius)
}

/**
 * The same trick for popup windows (dropdown menus), which expose no `Window` handle.
 *
 * A Compose `Popup` is added to the WindowManager directly, so its root view's layout params are
 * the window params. Mutating them in place is the only way to blur a menu's backdrop; every step
 * is guarded because a popup can be detached mid-composition and an unsupported flag must degrade
 * to the opaque menu base rather than crash.
 */
@Composable
internal fun PopupBackdropBlur(radius: Dp = 18.dp) {
    rememberPopupWindowBlur(radius)
}

@Composable
private fun rememberPopupWindowBlur(radius: Dp = 18.dp): Boolean {
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { radius.roundToPx() }
    var applied by remember { mutableStateOf(false) }

    SideEffect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            applied = false
            return@SideEffect
        }
        applied = runCatching {
            val root = view.rootView
            val params = root.layoutParams as? WindowManager.LayoutParams
                ?: return@runCatching false
            // `updateViewLayout` re-places the window every time it is called, which from a
            // SideEffect means once per recomposition. Comparing first keeps a menu that
            // recomposes while open (hover, ripple, a state change in the caller) from shaking the
            // whole popup window on every frame.
            if (params.blurBehindRadius == radiusPx &&
                params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0
            ) {
                return@runCatching true
            }
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            params.blurBehindRadius = radiusPx
            val manager = view.context.getSystemService(WindowManager::class.java)
                ?: return@runCatching false
            manager.updateViewLayout(root, params)
            true
        }.getOrDefault(false)
    }
    return applied
}

/**
 * Drop-in replacement for Material's `AlertDialog`, owning the window, the scrim, the glass card and
 * the entrance.
 *
 * The slot shape is identical to `AlertDialog` on purpose: replacing a call site is a one-token
 * change, and the app's 20-odd dialogs do not each grow their own animation and their own opacity
 * guess. Titles and body copy keep Material's type scale, so nothing re-flows.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgoraDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = AGORA_DIALOG_SHAPE,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    properties: DialogProperties = DialogProperties(),
) {
    val motion = LocalAgoraMotionPolicy.current
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // Every existing call site passed `containerColor = Color.Transparent` because the glass used to
    // be painted by the caller's modifier. That colour is now the "glass is off" fallback, where a
    // transparent dialog would be invisible, so an unset/transparent colour resolves to a real one.
    val opaqueContainer = if (containerColor.alpha > 0f) {
        containerColor
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = if (motion.allowSpatialTransitions) 160 else 0),
        label = "dialogAlpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else IosPress.ENTER_SCALE_FROM,
        animationSpec = if (motion.allowSpatialTransitions) IosEnterSpring else tween(0),
        label = "dialogScale",
    )

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // The dialog window does not inherit the Activity's edge-to-edge setup; without this the
        // system paints a contrast scrim behind the navigation bar and the shell's own scrim stops
        // at a visible seam.
        uk.jnna.chat.ui.components.DialogWindowEdgeToEdge()
        uk.jnna.chat.ui.components.DialogWindowKeepKeyboard()
        val blurred = rememberCrossWindowBlur()
        val scrim = MaterialTheme.colorScheme.scrim.copy(
            alpha = if (blurred) 0.22f else 0.34f,
        )
        val scrimInteraction = remember { MutableInteractionSource() }

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { this.alpha = alpha }
                    .background(scrim)
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        enabled = properties.dismissOnClickOutside,
                        onClick = onDismissRequest,
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.ime),
                    )
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = modifier
                        .widthIn(min = 280.dp, max = 560.dp)
                        .fillMaxWidth()
                        .graphicsLayer {
                            this.alpha = alpha
                            scaleX = scale
                            scaleY = scale
                        }
                        .agoraDialogGlass(behindBlurred = blurred, containerColor = opaqueContainer)
                        .padding(24.dp),
                ) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.secondary) {
                            Box(modifier = Modifier.align(Alignment.CenterHorizontally)) { icon() }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    if (title != null) {
                        CompositionLocalProvider(
                            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                        ) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
                        }
                        if (text != null) Spacer(modifier = Modifier.height(16.dp))
                    }
                    if (text != null) {
                        CompositionLocalProvider(
                            LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
                        ) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
