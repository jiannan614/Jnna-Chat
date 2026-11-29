package uk.jnna.chat.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import uk.jnna.chat.data.MessageBubbleStyle
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy

/**
 * User-facing appearance switches that are cheaper to read from a composition local than to
 * thread through every call site. Both are persisted in DataStore and provided once at the app
 * root, so a settings change repaints every screen without a single parameter change.
 */
@Immutable
data class AppearanceEffects(
    val glassEnabled: Boolean = false,
    val messageBubbleStyle: MessageBubbleStyle = MessageBubbleStyle.BUBBLE,
    /** Slowly drifting colour glows behind Settings and Chat. Off by default. */
    val dynamicBackdrop: Boolean = false,
    /**
     * 亚克力 or 液体玻璃 — two complete materials, chosen by the user.
     *
     * They are never layered. Liquid used to be painted on top of an acrylic base, which produced a
     * surface that was neither: too dense to be glass, too thin to be acrylic. Each style now owns
     * its own painter, so tuning one cannot degrade the other.
     */
    val glassStyle: GlassStyle = GlassStyle.LIQUID,
    /** Hairline under each user message; the owner may prefer the turns separated by space only. */
    val userMessageDivider: Boolean = true,
) {
    val showMessageBubbles: Boolean get() = messageBubbleStyle == MessageBubbleStyle.BUBBLE
}

internal val LocalAppearanceEffects = compositionLocalOf { AppearanceEffects() }

/**
 * Paints a frosted pane behind the receiver's content.
 *
 * Real backdrop blurring is not available to an ordinary composable (a `RenderEffect` blurs the
 * node it is attached to, not what is behind it), so the acrylic look is built the way most
 * launchers do it: a translucent vertical tint, a diagonal light sweep that reads as a glass
 * bevel, and a hairline edge whose top highlight is brighter than its bottom. Because the fill is
 * genuinely translucent, a chat wallpaper shows through the composer and the drawer instead of
 * being hidden by an opaque plate.
 *
 * When [AppearanceEffects.glassEnabled] is false this degrades to the previous opaque surface, so
 * every call site keeps working no matter which mode the user picked. When
 * Every pane is [liquidGlassSurface]; there is no second material to fall back to.
 * [liquid] remains as an escape hatch for surfaces that must keep the cheaper acrylic path.
 */
@Composable
internal fun Modifier.glassSurface(
    shape: Shape,
    weight: GlassWeight = GlassWeight.PANEL,
    fallbackColor: Color = MaterialTheme.colorScheme.surface,
    /** Accent cast mixed into the pane, so glass follows the active colour scheme. */
    tint: Color? = null,
    /** True for panes that accept touch: press give and a highlight under the finger. */
    interactive: Boolean = false,
    /**
     * True for panes that float over live screen content (chat chrome, drawers, dialogs, sheets,
     * menus). This is what selects the dense frost ground when no wallpaper slice is available —
     * see [GlassGround]. Panes over a smooth field (settings cards, bubbles) leave it false.
     */
    backdrop: Boolean = false,
    /**
     * False paints only the material's light — bloom, rim, sheen — over a fill the caller already
     * owns. User bubbles use it to keep their accent colour while gaining glass edges.
     */
    fill: Boolean = true,
    /** Set when the pane's own window blurs the screen behind it (dialogs, sheets, menus). */
    behindBlurred: Boolean = false,
    /** How strongly [tint] is mixed in. Defaults to a whisper; tinted buttons pass more. */
    accentStrength: Float = 0.06f,
    /** Refract the wallpaper even without [backdrop]; see [liquidGlassSurface]. */
    refract: Boolean = false,
    /** Slice magnification. */
    magnify: Float = 1.025f,
    /** No rim strokes, no bottom shadow — for full-width bars; see [liquidGlassSurface]. */
    edgeless: Boolean = false,
): Modifier {
    val effects = LocalAppearanceEffects.current
    val scheme = MaterialTheme.colorScheme
    if (!effects.glassEnabled) return this.solidSurface(shape, fallbackColor)
    if (effects.glassStyle == GlassStyle.ACRYLIC) {
        // edgeless must reach *this* branch too: acrylic has its own renderer and its own hairline,
        // so a drawer that asks for an edge-less pane used to keep a visible 1 dp border here.
        return this.acrylicSurface(
            shape = shape,
            weight = weight,
            tint = tint,
            fallbackColor = fallbackColor,
            edgeless = edgeless,
        )
    }
    // One material for the whole app. There is deliberately no second "acrylic" renderer: when
    // there were two, every surface that opted out drifted into looking like a flat plastic plate,
    // and which one you got depended on two independent switches. Glass off is a solid colour;
    // glass on is always this.
    // `.then`, not a bare call: the pane must not drop the caller's size and margin modifiers.
    return this.then(
        liquidGlassSurface(
            shape = shape,
            weight = weight,
            tint = tint,
            interactive = interactive,
            backdrop = backdrop,
            fill = fill,
            behindBlurred = behindBlurred,
            accentStrength = accentStrength,
            refract = refract,
            magnify = magnify,
            edgeless = edgeless,
        ),
    )
}

/** Palette role each ambient glow is painted with, so the field follows the active scheme. */
private enum class AmbientGlowRole { PRIMARY, TERTIARY, SECONDARY }

/**
 * One glow of the ambient field.
 *
 * The centre and radius fractions reproduce the original still layout exactly; [driftXFrac] /
 * [driftYFrac] are the slow orbits used only while the animated backdrop is on.
 */
private data class AmbientGlow(
    val centerXFrac: Float,
    val centerYFrac: Float,
    val radiusFrac: Float,
    val darkAlpha: Float,
    val lightAlpha: Float,
    val role: AmbientGlowRole,
    val driftXFrac: Float,
    val driftYFrac: Float,
    val periodSeconds: Float,
    val phase: Float,
)

private val ambientGlows = listOf(
    AmbientGlow(0.15f, 0.06f, 0.55f, 0.24f, 0.18f, AmbientGlowRole.PRIMARY, 0.045f, 0.030f, 34f, 0f),
    AmbientGlow(0.88f, 0.42f, 0.50f, 0.16f, 0.12f, AmbientGlowRole.TERTIARY, 0.040f, 0.035f, 41f, 2.1f),
    AmbientGlow(0.10f, 0.85f, 0.45f, 0.16f, 0.12f, AmbientGlowRole.SECONDARY, 0.050f, 0.028f, 47f, 4.2f),
)

private fun AmbientGlow.color(scheme: ColorScheme): Color = when (role) {
    AmbientGlowRole.PRIMARY -> scheme.primary
    AmbientGlowRole.TERTIARY -> scheme.tertiary
    AmbientGlowRole.SECONDARY -> scheme.secondary
}

private fun AmbientGlow.alpha(dark: Boolean): Float = if (dark) darkAlpha else lightAlpha

/**
 * Soft coloured field behind glass panes on screens that have no wallpaper of their own (settings).
 *
 * Without it a translucent pane would composite over flat background colour and read as a plain
 * grey card — the acrylic only becomes visible when there is something uneven underneath.
 *
 * When [AppearanceEffects.dynamicBackdrop] is on, each glow becomes its own layer that orbits and
 * breathes on a 34–47 second loop. Only the layer transform changes per frame: the radial gradients
 * are recorded once, so the full-screen field never redraws while the list scrolls. With the
 * toggle off — or while Reduce Motion is active — the single-pass still rendering is used, which is
 * byte-for-byte the pre-animation look.
 */
@Composable
internal fun GlassAmbientBackdrop(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val effects = LocalAppearanceEffects.current
    val dark = scheme.background.luminance() < 0.5f
    val animate = effects.dynamicBackdrop && LocalAgoraMotionPolicy.current.allowContinuousMotion
    val glowColors = ambientGlows.map { it.color(scheme) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fieldWidth = maxWidth
        val fieldHeight = maxHeight
        val fieldMax = maxOf(fieldWidth, fieldHeight)

        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(scheme.background, scheme.surfaceContainerLow),
                ),
            )
            if (!animate) {
                // Off-centre glows keep the field asymmetric, so panes drift in tone as the user
                // scrolls instead of sitting on a flat wash.
                ambientGlows.forEachIndexed { index, glow ->
                    val radius = size.maxDimension * glow.radiusFrac
                    val center = Offset(
                        x = size.width * glow.centerXFrac,
                        y = size.height * glow.centerYFrac,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowColors[index].copy(alpha = glow.alpha(dark)),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
            }
        }

        if (animate) {
            val transition = rememberInfiniteTransition(label = "ambientField")
            ambientGlows.forEachIndexed { index, glow ->
                val phase = transition.animateFloat(
                    initialValue = 0f,
                    targetValue = (2f * PI).toFloat(),
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = (glow.periodSeconds * 1_000f).toInt(),
                            easing = LinearEasing,
                        ),
                    ),
                    label = "ambientGlow$index",
                )
                val radius = fieldMax * glow.radiusFrac
                Canvas(
                    modifier = Modifier
                        .offset(
                            x = fieldWidth * glow.centerXFrac - radius,
                            y = fieldHeight * glow.centerYFrac - radius,
                        )
                        .size(radius * 2f)
                        .graphicsLayer {
                            val angle = phase.value + glow.phase
                            translationX = fieldWidth.toPx() * glow.driftXFrac * sin(angle)
                            translationY = fieldHeight.toPx() * glow.driftYFrac * cos(angle)
                            val breath = 1f + 0.04f * sin(angle)
                            scaleX = breath
                            scaleY = breath
                        },
                ) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radiusPx = size.minDimension / 2f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowColors[index].copy(alpha = glow.alpha(dark)),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = radiusPx,
                        ),
                        radius = radiusPx,
                        center = center,
                    )
                }
            }
        }
    }
}

/** Convenience: the pane tint used for hairline borders on top of [glassSurface]. */
@Composable
internal fun glassOutlineColor(): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return Color.White.copy(alpha = if (dark) 0.12f else 0.35f)
}

/**
 * Solid app background, or the ambient field the glass panes need. Screens place this as their
 * first child so switching the effect never leaves a translucent pane floating on nothing.
 */
@Composable
internal fun AmbientOrSolidBackground(modifier: Modifier = Modifier) {
    val effects = LocalAppearanceEffects.current
    // The animated backdrop is a background in its own right: it must stay visible when the user
    // prefers flat, opaque panes and therefore has no glass to refract it.
    if (effects.glassEnabled || effects.dynamicBackdrop) {
        GlassAmbientBackdrop(modifier.fillMaxSize())
    } else {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    }
}


/** Corner shared by every glass dialog, matching the Material 28 dp sheet radius. */
internal val AGORA_DIALOG_SHAPE = RoundedCornerShape(28.dp)

/**
 * Dialog container material.
 *
 * A dialog window cannot sample the app's wallpaper, so the pane runs on the [GlassGround.FROST]
 * ground: dense enough that chat text cannot read through it, then relieved by 14 points when
 * [rememberCrossWindowBlur] actually blurred the screen behind the window. That relief is the whole
 * point — a dense pane over a blurred backdrop is the iOS sheet look, while the same pane over a
 * sharp backdrop is a ghost of the conversation underneath.
 *
 * Callers no longer need to wrap their content: [AgoraDialog] applies this itself. Passing
 * [behindBlurred] explicitly keeps the blur probe and the pane in the same composition.
 */
@Composable
internal fun Modifier.agoraDialogGlass(
    behindBlurred: Boolean? = null,
    /** Used only when glass is switched off, so the dialog still has a readable surface. */
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
): Modifier {
    val effects = LocalAppearanceEffects.current
    val blurred = behindBlurred ?: rememberCrossWindowBlur()
    val shadow = MaterialTheme.colorScheme.scrim.copy(alpha = if (blurred) 0.30f else 0.22f)
    if (!effects.glassEnabled) return background(containerColor, AGORA_DIALOG_SHAPE)
    return this
        .shadow(
            elevation = if (blurred) 26.dp else 16.dp,
            shape = AGORA_DIALOG_SHAPE,
            clip = false,
            ambientColor = shadow,
            spotColor = shadow,
        )
        .glassSurface(
            shape = AGORA_DIALOG_SHAPE,
            weight = GlassWeight.THICK,
            tint = MaterialTheme.colorScheme.primary,
            backdrop = true,
            behindBlurred = blurred,
        )
}

/** Top-corner sheet shape: a bottom sheet grows out of the screen edge, like the function drawer. */
internal val AGORA_SHEET_SHAPE = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/**
 * Container for modal bottom sheets. Same frost ground as a dialog: a sheet opens over a live
 * screen, and its window can blur that screen on API 31+.
 */
@Composable
internal fun Modifier.agoraSheetGlass(
    behindBlurred: Boolean? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
): Modifier {
    val effects = LocalAppearanceEffects.current
    val blurred = behindBlurred ?: rememberCrossWindowBlur()
    if (!effects.glassEnabled) return background(containerColor, AGORA_SHEET_SHAPE)
    return this.glassSurface(
        shape = AGORA_SHEET_SHAPE,
        weight = GlassWeight.THICK,
        tint = MaterialTheme.colorScheme.primary,
        behindBlurred = blurred,
    )
}
