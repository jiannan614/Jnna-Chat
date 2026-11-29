package uk.jnna.chat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp

/**
 * Acrylic: the second material, complete on its own.
 *
 * It is not "liquid glass minus the effect". It draws no wallpaper slice, no specular bloom and no
 * rim gradient — just a dense frosted plate with one hairline. That is deliberate: the two materials
 * used to share one renderer, liquid was painted on top of an acrylic base, and the result was a
 * surface that was neither see-through nor solid. Two independent implementations means each can be
 * tuned without dragging the other with it, which is exactly the failure mode the owner kept hitting
 * ("修好浅色暗色坏，修好暗色浅色坏").
 *
 * Acrylic trades transparency for legibility: it stays readable over any wallpaper and costs nothing
 * to render.
 */
@Composable
internal fun Modifier.acrylicSurface(
    shape: Shape,
    weight: GlassWeight,
    tint: Color? = null,
    fallbackColor: Color,
    /**
     * Drop the 1 dp hairline.
     *
     * That hairline is the *only* outline acrylic draws — there is no rim gradient and no bloom —
     * so it is also the one thing that still reads as a border on a full-width pane. The drawer
     * needs the same edge-less treatment liquid glass got in #44: a pane that melts into the screen
     * edges instead of sitting on them as a framed plate.
     */
    edgeless: Boolean = false,
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val rawBase = if (dark) lerp(scheme.surface, scheme.surfaceContainer, 0.75f) else Color.White
    val base = if (tint == null) rawBase else lerp(rawBase, tint, 0.05f)

    val (topAlpha, bottomAlpha) = when (weight) {
        GlassWeight.THIN -> 0.78f to 0.70f
        GlassWeight.PANEL -> 0.86f to 0.80f
        GlassWeight.THICK -> 0.94f to 0.90f
        GlassWeight.CONTENT -> 0.88f to 0.82f
    }
    val hairline = if (dark) Color.White.copy(alpha = 0.10f) else scheme.onSurface.copy(alpha = 0.07f)

    val plate = this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                listOf(base.copy(alpha = topAlpha), base.copy(alpha = bottomAlpha)),
            ),
        )
    // A zero-width border is not "invisible": Skia treats stroke width 0 as a hairline, so the
    // border node has to be absent, not merely thin.
    return if (edgeless) plate else plate.border(1.dp, hairline, shape)
}

/** Fallback used by [glassSurface] when the material switch is off entirely. */
@Composable
internal fun Modifier.solidSurface(shape: Shape, color: Color): Modifier =
    background(color, shape)
