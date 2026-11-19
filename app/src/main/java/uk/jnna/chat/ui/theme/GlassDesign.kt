package uk.jnna.chat.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import uk.jnna.chat.data.MessageBubbleStyle

/**
 * User-facing appearance switches that are cheaper to read from a composition local than to
 * thread through every call site. Both are persisted in DataStore and provided once at the app
 * root, so a settings change repaints every screen without a single parameter change.
 */
@Immutable
data class AppearanceEffects(
    val glassEnabled: Boolean = false,
    val messageBubbleStyle: MessageBubbleStyle = MessageBubbleStyle.BUBBLE,
) {
    val showMessageBubbles: Boolean get() = messageBubbleStyle == MessageBubbleStyle.BUBBLE
}

internal val LocalAppearanceEffects = compositionLocalOf { AppearanceEffects() }

/** How dense a frosted pane is. Thicker panes sit closer to opaque so text stays legible. */
internal enum class GlassWeight { THIN, PANEL, THICK }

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
 * every call site keeps working no matter which mode the user picked.
 */
@Composable
internal fun Modifier.glassSurface(
    shape: Shape,
    weight: GlassWeight = GlassWeight.PANEL,
    fallbackColor: Color = MaterialTheme.colorScheme.surface,
    /** Accent cast mixed into the pane, so glass follows the active colour scheme. */
    tint: Color? = null,
): Modifier {
    val effects = LocalAppearanceEffects.current
    val scheme = MaterialTheme.colorScheme
    if (!effects.glassEnabled) return this.background(fallbackColor, shape)

    val dark = scheme.background.luminance() < 0.5f
    val rawBase = if (dark) scheme.surface else Color.White
    val base = if (tint == null) rawBase else androidx.compose.ui.graphics.lerp(rawBase, tint, 0.09f)
    val (topAlpha, bottomAlpha) = when (weight) {
        // A thin pane is the composer and the top-bar capsules: the wallpaper stays visible, but
        // the tint is high enough that message text scrolling underneath never fights the input.
        GlassWeight.THIN -> 0.80f to 0.64f
        GlassWeight.PANEL -> 0.86f to 0.72f
        // The drawer and the settings header sit over live content, so they lean opaque.
        GlassWeight.THICK -> 0.96f to 0.90f
    }
    val sheenTop = if (dark) 0.10f else 0.30f
    val sheenBottom = if (dark) 0.03f else 0.06f
    val hairlineTop = if (dark) 0.22f else 0.55f
    val hairlineBottom = if (dark) 0.05f else 0.12f

    return this
        .clip(shape)
        .drawBehind {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(
                outline,
                Brush.verticalGradient(
                    listOf(base.copy(alpha = topAlpha), base.copy(alpha = bottomAlpha)),
                ),
            )
            // Diagonal sweep: the highlight sits on the top-left shoulder, as on real glass.
            drawOutline(
                outline,
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = sheenTop),
                        Color.Transparent,
                        Color.White.copy(alpha = sheenBottom),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
            )
            drawOutline(
                outline,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = hairlineTop),
                        Color.White.copy(alpha = hairlineBottom),
                    ),
                ),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
}

/**
 * Soft coloured field behind glass panes on screens that have no wallpaper of their own (settings).
 *
 * Without it a translucent pane would composite over flat background colour and read as a plain
 * grey card — the acrylic only becomes visible when there is something uneven underneath.
 */
@Composable
internal fun GlassAmbientBackdrop(modifier: Modifier = Modifier) {
    val effects = LocalAppearanceEffects.current
    if (!effects.glassEnabled) return
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val primaryGlow = if (dark) 0.24f else 0.18f
    val secondaryGlow = if (dark) 0.16f else 0.12f

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(scheme.background, scheme.surfaceContainerLow),
                ),
            )
            // Two off-centre glows keep the field asymmetric, so panes drift in tone as the user
            // scrolls instead of sitting on a flat wash.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(scheme.primary.copy(alpha = primaryGlow), Color.Transparent),
                    center = Offset(size.width * 0.15f, size.height * 0.06f),
                    radius = size.maxDimension * 0.55f,
                ),
                radius = size.maxDimension * 0.55f,
                center = Offset(size.width * 0.15f, size.height * 0.06f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(scheme.tertiary.copy(alpha = secondaryGlow), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.42f),
                    radius = size.maxDimension * 0.5f,
                ),
                radius = size.maxDimension * 0.5f,
                center = Offset(size.width * 0.88f, size.height * 0.42f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(scheme.secondary.copy(alpha = secondaryGlow), Color.Transparent),
                    center = Offset(size.width * 0.1f, size.height * 0.85f),
                    radius = size.maxDimension * 0.45f,
                ),
                radius = size.maxDimension * 0.45f,
                center = Offset(size.width * 0.1f, size.height * 0.85f),
            )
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
    if (LocalAppearanceEffects.current.glassEnabled) {
        GlassAmbientBackdrop(modifier.fillMaxSize())
    } else {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    }
}
