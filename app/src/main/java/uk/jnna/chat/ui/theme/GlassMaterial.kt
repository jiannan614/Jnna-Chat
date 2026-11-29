package uk.jnna.chat.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.dp

/**
 * THE material table. Every glass number in the app comes from this file.
 *
 * The old build kept three separate sets of alphas — one in the liquid renderer, one in the acrylic
 * renderer, one improvised per call site — and they drifted apart. A pane looked right in the chat
 * and wrong in the drawer because the two were reading different numbers. If a pane needs to look
 * different, add a [GlassWeight] or a [GlassGround]; do not edit a single call site.
 *
 * ## Why three grounds
 *
 * A pane's tint is only half the story; what sits *behind* it decides how much tint it can afford.
 *
 *  - [GlassGround.REFRACT] — the pane draws a blurred slice of the wallpaper. The slice is 84–92%
 *    opaque, so the film on top can be thin (34–66%) and the photo still reads. This is the only
 *    ground where "liquid glass" means anything.
 *  - [GlassGround.AMBIENT] — a smooth colour field (settings, message bubbles). Nothing detailed is
 *    behind the pane, so a thin film is enough and preserves the glassy translucency.
 *  - [GlassGround.FROST] — arbitrary screen content: chat text under a top bar that has no
 *    wallpaper, a dialog over the settings list, a menu over a conversation. A thin film here is
 *    the classic "transparent plastic sheet" bug, so the pane goes dense (84–94%) and leans on
 *    its rim instead of its translucency.
 *
 * ## Why blur relief exists
 *
 * A dialog or sheet can ask its own window to blur what is behind it (API 31+). Once the backdrop
 * is an unreadable wash, the pane can drop 14 points of tint and still be legible — that is the
 * difference between "an opaque Android dialog" and "an iOS sheet". When blur is unavailable the
 * relief is not applied and the pane stays dense, so old devices get a solid card instead of a
 * ghost of the text behind it.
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

/** Which of the two materials a pane is painted with. They never combine. */
enum class GlassStyle {
    ACRYLIC,
    LIQUID,
    ;

    companion object {
        fun fromStored(value: String): GlassStyle =
            if (value == "acrylic") ACRYLIC else LIQUID
    }
}

/** How much tint a pane carries on top of its ground. Values are (top, bottom) of the gradient. */
internal fun glassPaint(
    weight: GlassWeight,
    dark: Boolean,
    ground: GlassGround,
    /** True when the pane's own window blurs the screen behind it; only affects [GlassGround.FROST]. */
    behindBlurred: Boolean = false,
): GlassPaint {
    fun pair(darkTop: Float, darkBottom: Float): Pair<Float, Float> =
        if (dark) {
            darkTop to darkBottom
        } else {
            (darkTop - LIGHT_THINNER) to (darkBottom - LIGHT_THINNER)
        }
    val (top, bottom) = when (ground) {
        // The slice carries the weight, so the film only tints and lifts. Dark used to run
        // 78/68 on THICK and the drawer's glass disappeared into the dimmed wallpaper (D1);
        // 66/54 keeps the photo readable while the brightened rim supplies the edge.
        GlassGround.REFRACT -> when (weight) {
            // The tint is no longer what hides the content behind a pane — the slice is. That is
            // the whole point of the refactor: tint only decides how *coloured* the glass reads,
            // so it can stay light (i.e. transparent) without text ghosting through.
            // 2026-11-26: dropped one more step across the board — the owner found the panes
            // still too dense ("改透明一些"), reading close to acrylic. THICK moves less because
            // it is the sidebar; too thin and it vanishes into the wallpaper again (D1).
            GlassWeight.THIN -> pair(0.26f, 0.16f)
            GlassWeight.PANEL -> pair(0.28f, 0.18f)
            GlassWeight.THICK -> pair(0.30f, 0.20f)
            GlassWeight.CONTENT -> pair(0.38f, 0.26f)
        }
        // No slice, but nothing detailed underneath either: stay translucent.
        GlassGround.AMBIENT -> when (weight) {
            GlassWeight.THIN -> pair(0.46f, 0.34f)
            GlassWeight.PANEL -> pair(0.52f, 0.40f)
            GlassWeight.THICK -> pair(0.58f, 0.46f)
            GlassWeight.CONTENT -> pair(0.58f, 0.46f)
        }
        // Live text behind the pane. Dense enough that nothing reads through, then relieved by
    }
    // Floor and ceiling: a pane may get airier but never invisible at the top of the range, and may
    // get denser but never become a plate. This is what stops "the material disappeared" from being
    // a possible outcome of tuning a single number.
    val relief = if (behindBlurred) BLURRED_RELIEF else 0f
    // Floor and ceiling: a pane may get airier but never invisible at the top of the range, and may
    // get denser but never become a plate. This is what stops "the material disappeared" from being
    // a possible outcome of tuning a single number. Floors were lowered in the 2026-11-26 pass:
    // with LIGHT_THINNER applied, light-theme REFRACT panes were landing exactly on the old 0.22 /
    // 0.16 floors, which silently cancelled the owner-requested translucency in light theme.
    val topOut = (top - relief).coerceIn(0.14f, 0.95f)
    val bottomOut = (bottom - relief).coerceIn(0.10f, 0.92f)
    return GlassPaint(
        ground = ground,
        topAlpha = topOut,
        bottomAlpha = bottomOut,
        sliceAlpha = if (ground == GlassGround.REFRACT) {
            // When the screen behind the pane is already blurred (the drawer blurs the chat 22dp
            // before it opens), the slice only has to carry colour, not hide text — so it can be
            // much thinner and the pane finally reads as glass instead of a printed sticker.
            (sliceAlpha(weight) - if (behindBlurred) SLICE_BLUR_RELIEF else 0f).coerceAtLeast(0f)
        } else {
            0f
        },
        saturation = if (dark) 1.18f else 1.35f,
    )
}

/** Tint points a pane may drop when its window already blurred the backdrop. */
private const val BLURRED_RELIEF = 0.10f

/**
 * How much thinner a light pane is than the dark one it is derived from.
 *
 * This is the whole answer to "fix light and dark breaks, fix dark and light breaks". The two
 * themes used to be two independently hand-tuned columns, so every correction to one left the
 * other wrong. They are now one column: [pair] takes the dark value and subtracts this offset.
 * Grow the offset and every light pane gets airier; lower it and they all get denser — in lockstep
 * with dark, never against it.
 *
 * 0.14 is where a white film stops crushing the photo's colour: white desaturates much faster than
 * black, so the same alpha reads as "liquid" in dark and "paper" in light.
 */
private const val LIGHT_THINNER = 0.14f

/** Slice alpha a pane may drop when the screen behind it is already blurred by the app itself. */
private const val SLICE_BLUR_RELIEF = 0.18f

/**
 * How much of the backdrop slice a pane shows. The slice is already blurred, so a high alpha does
 * not read as an opaque plate — it reads as frosted glass with the photo behind it. Keeping a few
 * percent of the sharp original visible stops the pane from looking like a printed sticker.
 */
private fun sliceAlpha(weight: GlassWeight): Float = when (weight) {
    // This is what hides the content behind a pane. iOS gets it for free because the system blurs
    // the real backdrop; we draw a pre-blurred copy of the wallpaper instead, so it has to be
    // near-opaque or the chat text underneath ghosts through the sheet. Tint can stay light.
    GlassWeight.THIN -> 0.92f
    GlassWeight.PANEL -> 0.94f
    GlassWeight.THICK -> 0.95f
    GlassWeight.CONTENT -> 0.94f
}

/**
 * Strength of the crisp 1px shoulder, per weight.
 *
 * Dark glass needs a brighter edge than light glass to separate from a dimmed photo — D1 was
 * literally "the drawer has no visible edge". The drawer (THICK) therefore gets the strongest rim.
 */
internal fun rimStrength(weight: GlassWeight, dark: Boolean): Float {
    val base = when (weight) {
        GlassWeight.THIN -> 0.62f
        GlassWeight.PANEL -> 0.72f
        GlassWeight.THICK -> 0.86f
        GlassWeight.CONTENT -> 0.58f
    }
    return if (dark) base else base * 1.05f
}

/** Height of the specular shoulder. Absolute, not a fraction — a full-height drawer would wash out. */
internal val GlassBloomHeight = 22.dp

