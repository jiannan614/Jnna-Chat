package uk.jnna.chat.ui.theme

import androidx.compose.runtime.Immutable

/**
 * The pane vocabulary: which ground a pane sits on, how dense it is, and how a stored material name
 * becomes a [GlassStyle].
 *
 * Every *number* now lives in [GlassMaterialSpec]. This file keeps the enums and the single resolver
 * that turns a spec plus a pane into alphas, so a painter never has to know how a tint was derived
 * and "the material table" is one table instead of three.
 *
 * ## Why two grounds
 *
 * A pane's tint is only half the story; what sits *behind* it decides how much tint it can afford.
 *
 *  - [GlassGround.REFRACT] — the pane draws a blurred slice of the wallpaper. The slice is 84–92%
 *    opaque, so the film on top can be thin (34–66%) and the photo still reads. This is the only
 *    ground where "liquid glass" means anything.
 *  - [GlassGround.AMBIENT] — a smooth colour field (settings, message bubbles). Nothing detailed is
 *    behind the pane, so a thin film is enough and preserves the glassy translucency.
 *
 * A third ground for "arbitrary live content under the pane" used to exist. It was removed with the
 * frosted renderer, and the two remaining grounds are what the current painters actually implement —
 * a pane that must hide live text is a film material ([GlassFamily.FILM]), not a dense refraction.
 *
 * ## Why blur relief exists
 *
 * A dialog or sheet can ask its own window to blur what is behind it (API 31+). Once the backdrop
 * is an unreadable wash, the pane can drop tint and still be legible — that is the difference
 * between "an opaque Android dialog" and "an iOS sheet". When blur is unavailable the relief is not
 * applied and the pane stays dense, so old devices get a solid card instead of a ghost of the text
 * behind it. The amounts live on the spec ([GlassMaterialSpec.blurRelief],
 * [GlassMaterialSpec.sliceBlurRelief]); only the mechanism lives here.
 */
internal enum class GlassGround {
    REFRACT,
    AMBIENT,
}

/** How dense a pane is. Thicker panes sit closer to opaque so text stays legible. */
internal enum class GlassWeight {
    THIN,
    PANEL,
    THICK,

    /**
     * Long-form text sitting directly on a wallpaper. Almost as transparent as [THIN], but with
     * enough fill that a dark photo cannot swallow the body copy.
     */
    CONTENT,
}

/**
 * Everything the renderer needs for one pane, resolved once per composition.
 *
 * [sliceAlpha] is zero on every ground except [GlassGround.REFRACT] — there is no slice to draw.
 */
@Immutable
internal data class GlassPaint(
    val ground: GlassGround,
    val topAlpha: Float,
    val bottomAlpha: Float,
    val sliceAlpha: Float,
    val saturation: Float,
)

/**
 * The materials a pane can be painted with. They never combine: each one owns its own spec and
 * runs on exactly one painter.
 *
 * [LIQUID], [CLEAR] and [FROSTED] refract the wallpaper; [ACRYLIC], [PAPER] and [METAL] are films.
 */
enum class GlassStyle {
    ACRYLIC,
    LIQUID,
    FROSTED,
    CLEAR,
    PAPER,
    METAL,
    ;

    companion object {
        /**
         * Stored value → material. Unknown values fall back to [LIQUID], which is what the app has
         * always done: an imported archive from a newer build must never leave the app unpainted.
         */
        fun fromStored(value: String): GlassStyle = when (value) {
            "acrylic" -> ACRYLIC
            "frosted" -> FROSTED
            "clear" -> CLEAR
            "paper" -> PAPER
            "metal" -> METAL
            else -> LIQUID
        }
    }
}

/**
 * Resolves one pane's alphas from its material's spec.
 *
 * Dark is the authored column; light is derived by subtracting
 * [GlassMaterialSpec.lightThinner]. That is the whole answer to "fix light and dark breaks, fix dark
 * and light breaks": the two themes used to be two independently hand-tuned columns, so every
 * correction to one left the other wrong. They are now one column, in lockstep.
 */
internal fun glassPaint(
    spec: GlassMaterialSpec,
    weight: GlassWeight,
    dark: Boolean,
    ground: GlassGround,
    /** True when the pane's own window blurs the screen behind it. */
    behindBlurred: Boolean = false,
): GlassPaint {
    val tint = spec.tint(ground, weight)
    val thinner = if (dark) 0f else spec.lightThinner
    val top = tint.top - thinner
    val bottom = tint.bottom - thinner
    // Floor and ceiling: a pane may get airier but never invisible at the top of the range, and may
    // get denser but never become a plate. This is what stops "the material disappeared" from being
    // a possible outcome of tuning a single number.
    val relief = if (behindBlurred) spec.blurRelief else 0f
    val topOut = (top - relief).coerceIn(spec.topFloor, spec.topCeiling)
    val bottomOut = (bottom - relief).coerceIn(spec.bottomFloor, spec.bottomCeiling)
    return GlassPaint(
        ground = ground,
        topAlpha = topOut,
        bottomAlpha = bottomOut,
        sliceAlpha = if (ground == GlassGround.REFRACT && spec.supportsSlice) {
            // When the screen behind the pane is already blurred (the drawer blurs the chat 22dp
            // before it opens), the slice only has to carry colour, not hide text — so it can be
            // much thinner and the pane finally reads as glass instead of a printed sticker.
            (spec.sliceAlpha[weight] - if (behindBlurred) spec.sliceBlurRelief else 0f)
                .coerceAtLeast(0f)
        } else {
            0f
        },
        saturation = if (dark) spec.saturationDark else spec.saturationLight,
    )
}
