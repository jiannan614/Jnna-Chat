package uk.jnna.chat.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * THE material table: one [GlassMaterialSpec] per [GlassStyle], and every number a painter uses.
 *
 * History this file exists to end: the numbers used to live in three places — the tint table in
 * `GlassMaterial.kt`, the bloom/shade/rim/press constants inside the liquid painter, and the alpha
 * table plus hairline inside the acrylic painter. Two renderers then drifted apart, and "what a
 * material is" was answered by scattered `== LIQUID` / `== ACRYLIC` checks at call sites. Adding a
 * material meant hunting every one of them down.
 *
 * Now a material is a row in this table:
 *  - [GlassMaterialSpec.family] picks the painter (refraction or film) — the two-path split is a
 *    decision paid for in bug reports and is **kept**;
 *  - the capability fields (`blursBehind`, `drawerFeatherCap`, …) answer "what is this material's
 *    character" so call sites stop guessing;
 *  - the paint fields carry every number, so a painter contains arithmetic and no tuning.
 *
 * Rule for the next person: to make a pane look different, change a spec field or add a
 * [GlassWeight]; never edit a painter, and never edit a single call site.
 */

/** Which painter draws a material. The split is deliberate — see [GlassMaterialSpec]. */
internal enum class GlassFamily {
    /** Samples a blurred wallpaper slice and paints light on top of it. */
    REFRACTIVE,

    /** An opaque-ish plate with a hairline. No slice, no bloom, no rim. */
    FILM,
}

/** Procedural surface texture. Static by construction: nothing here animates. */
internal enum class GlassTexture {
    NONE,
    PAPER_GRAIN,
    CARBON_FIBER,
}

/** Top and bottom alpha of the tint gradient a pane carries. */
@Immutable
internal data class GlassTint(val top: Float, val bottom: Float)

/** One alpha, per theme. Keeps "fix light and dark breaks" a single decision. */
@Immutable
internal data class GlassAlphaPair(val dark: Float, val light: Float) {
    fun forTheme(isDark: Boolean): Float = if (isDark) dark else light
}

/** Per-weight tints. Exhaustive by construction, so a new weight cannot silently fall through. */
@Immutable
internal data class GlassWeightTints(
    val thin: GlassTint,
    val panel: GlassTint,
    val thick: GlassTint,
    val content: GlassTint,
) {
    operator fun get(weight: GlassWeight): GlassTint = when (weight) {
        GlassWeight.THIN -> thin
        GlassWeight.PANEL -> panel
        GlassWeight.THICK -> thick
        GlassWeight.CONTENT -> content
    }
}

/** Per-weight scalars (slice alpha, rim strength, press give). */
@Immutable
internal data class GlassWeightFloats(
    val thin: Float,
    val panel: Float,
    val thick: Float,
    val content: Float,
) {
    operator fun get(weight: GlassWeight): Float = when (weight) {
        GlassWeight.THIN -> thin
        GlassWeight.PANEL -> panel
        GlassWeight.THICK -> thick
        GlassWeight.CONTENT -> content
    }
}

/**
 * Surface texture recipe.
 *
 * Both textures are drawn from a tiny generated bitmap through a repeating shader, so a full-screen
 * drawer costs one draw call instead of a draw per cell. They are static: [GlassTexture] never
 * animates, which keeps every material inside `LocalAgoraMotionPolicy`.
 */
@Immutable
internal data class GlassTextureSpec(
    val kind: GlassTexture = GlassTexture.NONE,
    /** Grain cell (paper) or tow width (carbon weave), in pixels. */
    val cellPx: Float = 4f,
    /** Strength of the grain / weave highlight. */
    val alpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    /** Centre of the single linear highlight band, as a fraction of the pane height. */
    val sheenCenterFraction: Float = 0f,
    /** Height of that band, as a fraction of the pane height. Zero means "no highlight". */
    val sheenWidthFraction: Float = 0f,
    val sheenAlpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
)

/**
 * Everything one material is.
 *
 * Fields a film material never reads (bloom, rim, shade, slice) keep neutral defaults so a film row
 * stays short; a refractive row must set them explicitly, because "the painter happened to have 0.13
 * hardcoded" is exactly the coupling this class removes.
 */
@Immutable
internal data class GlassMaterialSpec(
    val style: GlassStyle,
    val family: GlassFamily,

    // ── Capabilities: what the material *is*, so call sites stop hardcoding it ──────────────
    /** Whether a dialog / sheet / popup window should ask the system to blur what is behind it. */
    val blursBehind: Boolean,
    /** Whether the painter samples the wallpaper slice at all. */
    val supportsSlice: Boolean,
    /** Whether the film painter draws its 1 dp hairline. Paper deliberately has no glass edge. */
    val drawsHairline: Boolean,
    /** Cap of the drawer's right-edge fade. A dense plate needs a wider ramp than a thin film. */
    val drawerFeatherCap: Dp,
    /** The same fade, capped as a fraction of the screen so a 360 dp phone keeps its width. */
    val drawerFeatherFraction: Float,

    // ── Base colour ────────────────────────────────────────────────────────────────────────
    /** Dark-theme base: `lerp(surface, surfaceContainer, baseMix)`. */
    val baseMix: Float,
    /** Overrides [baseMix] in dark theme (paper, metal bring their own body colour). */
    val baseDark: Color? = null,
    /** Overrides plain white in light theme. */
    val baseLight: Color? = null,
    /** How strongly the caller's accent tint is mixed in when the caller does not override it. */
    val accentStrength: Float,

    // ── Tint resolution (see [glassPaint]) ──────────────────────────────────────────────────
    /** How much thinner a light pane is than the dark one it is derived from. */
    val lightThinner: Float,
    /** Tint points a pane may drop when its own window already blurred the backdrop. */
    val blurRelief: Float,
    /** Slice alpha a pane may drop for the same reason. */
    val sliceBlurRelief: Float,
    val topFloor: Float,
    val topCeiling: Float,
    val bottomFloor: Float,
    val bottomCeiling: Float,
    /** Tints on the refracting ground. Null for film materials, which never refract. */
    val refractTint: GlassWeightTints?,
    /** Tints on the smooth-field ground (and the only table a film material has). */
    val ambientTint: GlassWeightTints,

    // ── Slice ───────────────────────────────────────────────────────────────────────────────
    val sliceAlpha: GlassWeightFloats = GlassWeightFloats(0f, 0f, 0f, 0f),
    val saturationDark: Float = 1f,
    val saturationLight: Float = 1f,
    /** Default magnification of the sampled slice; a caller may still override it. */
    val sliceMagnify: Float = 1f,
    /** Extra blur passes over the published slice. 0 reuses it as-is. */
    val sliceBlurRadius: Int = 0,

    // ── Light: bloom, shade, press glow, rim ────────────────────────────────────────────────
    val bloomHeight: Dp = 0.dp,
    val bloomAlphaRefract: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val bloomAlphaAmbient: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val shadeHeight: Dp = 0.dp,
    val shadeAlpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val pressGlowRadius: Dp = 0.dp,
    val pressGlowAlpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val rimStrength: GlassWeightFloats = GlassWeightFloats(0f, 0f, 0f, 0f),
    /** Light panes get a slightly stronger shoulder than dark ones. */
    val rimLightBoost: Float = 1f,
    val rimSoftWidth: Dp = 0.dp,
    val rimSoftAlpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val rimShoulderWidth: Dp = 0.dp,
    val rimShoulderTop: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val rimShoulderMid: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val rimShoulderBottom: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    /** Where the shoulder falls from its top highlight to its mid tone, as a fraction. */
    val rimShoulderMidStop: Float = 0.35f,
    val rimUnderWidth: Dp = 0.dp,
    val rimUnderAlpha: GlassAlphaPair = GlassAlphaPair(0f, 0f),
    val pressGive: GlassWeightFloats = GlassWeightFloats(1f, 1f, 1f, 1f),

    // ── Film only ───────────────────────────────────────────────────────────────────────────
    val hairlineWidth: Dp = 0.dp,
    val hairlineAlphaDark: Float = 0f,
    val hairlineAlphaLight: Float = 0f,
    val texture: GlassTextureSpec = GlassTextureSpec(),
) {
    fun tint(ground: GlassGround, weight: GlassWeight): GlassTint =
        (if (ground == GlassGround.REFRACT) refractTint ?: ambientTint else ambientTint)[weight]

    fun bloomAlpha(ground: GlassGround): GlassAlphaPair =
        if (ground == GlassGround.REFRACT) bloomAlphaRefract else bloomAlphaAmbient
}

/**
 * Everything one pane asks for, in one object.
 *
 * The dispatcher used to hand the acrylic branch five of thirteen parameters and drop the rest, which
 * is the structural reason "added a parameter, only liquid changed" kept happening (#44). Both
 * painters now receive the whole intent and decide for themselves what they can honour; a parameter
 * can no longer be lost in transit.
 */
@Immutable
internal data class GlassIntent(
    val shape: Shape,
    val weight: GlassWeight,
    /** Only used when glass is switched off entirely. */
    val fallbackColor: Color,
    val tint: Color?,
    val interactive: Boolean,
    val backdrop: Boolean,
    val fill: Boolean,
    val behindBlurred: Boolean,
    /** Null means "use the material's own [GlassMaterialSpec.accentStrength]". */
    val accentStrength: Float?,
    val refract: Boolean,
    /** Null means "use the material's own [GlassMaterialSpec.sliceMagnify]". */
    val magnify: Float?,
    val edgeless: Boolean,
)

/**
 * Liquid glass: a thin film over a magnified, blurred slice of the wallpaper, plus a specular
 * shoulder, an inner bloom and a darker bottom edge for thickness.
 *
 * Numbers are copied verbatim from the painter's old hardcodes, so this row is a refactor and not a
 * restyle — see the migration table in `docs/GUI与主题打磨-需求对接.md` §8.
 */
private val LiquidSpec = GlassMaterialSpec(
    style = GlassStyle.LIQUID,
    family = GlassFamily.REFRACTIVE,
    blursBehind = true,
    supportsSlice = true,
    drawsHairline = false,
    drawerFeatherCap = 32.dp,
    drawerFeatherFraction = 0.08f,
    baseMix = 0.65f,
    accentStrength = 0.06f,
    lightThinner = 0.14f,
    blurRelief = 0.10f,
    sliceBlurRelief = 0.18f,
    topFloor = 0.14f,
    topCeiling = 0.95f,
    bottomFloor = 0.10f,
    bottomCeiling = 0.92f,
    refractTint = GlassWeightTints(
        thin = GlassTint(0.26f, 0.16f),
        panel = GlassTint(0.28f, 0.18f),
        thick = GlassTint(0.30f, 0.20f),
        content = GlassTint(0.38f, 0.26f),
    ),
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.46f, 0.34f),
        panel = GlassTint(0.52f, 0.40f),
        thick = GlassTint(0.58f, 0.46f),
        content = GlassTint(0.58f, 0.46f),
    ),
    sliceAlpha = GlassWeightFloats(0.92f, 0.94f, 0.95f, 0.94f),
    saturationDark = 1.18f,
    saturationLight = 1.35f,
    sliceMagnify = 1.025f,
    sliceBlurRadius = 0,
    bloomHeight = 22.dp,
    bloomAlphaRefract = GlassAlphaPair(0.13f, 0.34f),
    bloomAlphaAmbient = GlassAlphaPair(0.15f, 0.36f),
    shadeHeight = 18.dp,
    shadeAlpha = GlassAlphaPair(0.12f, 0.045f),
    pressGlowRadius = 150.dp,
    pressGlowAlpha = GlassAlphaPair(0.12f, 0.26f),
    rimStrength = GlassWeightFloats(0.62f, 0.72f, 0.86f, 0.58f),
    rimLightBoost = 1.05f,
    rimSoftWidth = 4.dp,
    rimSoftAlpha = GlassAlphaPair(0.10f, 0.18f),
    rimShoulderWidth = 1.2.dp,
    rimShoulderTop = GlassAlphaPair(0.86f, 0.98f),
    rimShoulderMid = GlassAlphaPair(0.26f, 0.36f),
    rimShoulderBottom = GlassAlphaPair(0.34f, 0.44f),
    rimShoulderMidStop = 0.35f,
    rimUnderWidth = 2.dp,
    rimUnderAlpha = GlassAlphaPair(0.16f, 0.08f),
    pressGive = GlassWeightFloats(0.992f, 0.995f, 0.998f, 0.998f),
)

/**
 * Acrylic: a dense frosted plate with one hairline. No slice, no bloom, no rim — that is the whole
 * point of the second family, and the reason it stays readable on any wallpaper.
 */
private val AcrylicSpec = GlassMaterialSpec(
    style = GlassStyle.ACRYLIC,
    family = GlassFamily.FILM,
    blursBehind = false,
    supportsSlice = false,
    drawsHairline = true,
    drawerFeatherCap = 44.dp,
    drawerFeatherFraction = 0.11f,
    baseMix = 0.75f,
    accentStrength = 0.05f,
    lightThinner = 0f,
    blurRelief = 0f,
    sliceBlurRelief = 0f,
    topFloor = 0f,
    topCeiling = 1f,
    bottomFloor = 0f,
    bottomCeiling = 1f,
    refractTint = null,
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.78f, 0.70f),
        panel = GlassTint(0.86f, 0.80f),
        thick = GlassTint(0.94f, 0.90f),
        content = GlassTint(0.88f, 0.82f),
    ),
    hairlineWidth = 1.dp,
    hairlineAlphaDark = 0.10f,
    hairlineAlphaLight = 0.07f,
)

/**
 * Frosted: refraction with the sharp parts taken out.
 *
 * Heavier slice blur and a thicker film than liquid, the big specular bloom dropped to a whisper,
 * and only the soft bevel left as an edge. It sits between liquid and acrylic on purpose: liquid
 * says "there is a photo behind this", frosted says "there is light behind this".
 */
private val FrostedSpec = GlassMaterialSpec(
    style = GlassStyle.FROSTED,
    family = GlassFamily.REFRACTIVE,
    blursBehind = true,
    supportsSlice = true,
    drawsHairline = false,
    drawerFeatherCap = 32.dp,
    drawerFeatherFraction = 0.08f,
    baseMix = 0.65f,
    accentStrength = 0.06f,
    lightThinner = 0.14f,
    blurRelief = 0.10f,
    sliceBlurRelief = 0.18f,
    topFloor = 0.14f,
    topCeiling = 0.95f,
    bottomFloor = 0.10f,
    bottomCeiling = 0.92f,
    refractTint = GlassWeightTints(
        thin = GlassTint(0.40f, 0.30f),
        panel = GlassTint(0.44f, 0.34f),
        thick = GlassTint(0.48f, 0.38f),
        content = GlassTint(0.54f, 0.42f),
    ),
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.58f, 0.48f),
        panel = GlassTint(0.64f, 0.54f),
        thick = GlassTint(0.70f, 0.60f),
        content = GlassTint(0.70f, 0.60f),
    ),
    sliceAlpha = GlassWeightFloats(0.95f, 0.96f, 0.97f, 0.96f),
    saturationDark = 1.05f,
    saturationLight = 1.15f,
    sliceMagnify = 1.04f,
    sliceBlurRadius = 6,
    bloomHeight = 22.dp,
    bloomAlphaRefract = GlassAlphaPair(0.05f, 0.12f),
    bloomAlphaAmbient = GlassAlphaPair(0.06f, 0.14f),
    shadeHeight = 18.dp,
    shadeAlpha = GlassAlphaPair(0.12f, 0.045f),
    pressGlowRadius = 150.dp,
    pressGlowAlpha = GlassAlphaPair(0.10f, 0.20f),
    rimStrength = GlassWeightFloats(0.62f, 0.72f, 0.86f, 0.58f),
    rimLightBoost = 1.05f,
    rimSoftWidth = 4.dp,
    rimSoftAlpha = GlassAlphaPair(0.12f, 0.20f),
    rimShoulderWidth = 1.2.dp,
    rimShoulderTop = GlassAlphaPair(0.50f, 0.58f),
    rimShoulderMid = GlassAlphaPair(0.16f, 0.22f),
    rimShoulderBottom = GlassAlphaPair(0.20f, 0.26f),
    rimShoulderMidStop = 0.35f,
    rimUnderWidth = 2.dp,
    rimUnderAlpha = GlassAlphaPair(0.14f, 0.07f),
    pressGive = GlassWeightFloats(0.992f, 0.995f, 0.998f, 0.998f),
)

/**
 * Clear: the thinnest film and the sharpest slice, for people who want the wallpaper to stay the
 * picture. Magnification is 1.0 — no lens, no push-in — and saturation runs higher so the photo
 * keeps its colour through the film.
 */
private val ClearSpec = GlassMaterialSpec(
    style = GlassStyle.CLEAR,
    family = GlassFamily.REFRACTIVE,
    blursBehind = true,
    supportsSlice = true,
    drawsHairline = false,
    drawerFeatherCap = 32.dp,
    drawerFeatherFraction = 0.08f,
    baseMix = 0.65f,
    accentStrength = 0.05f,
    lightThinner = 0.06f,
    blurRelief = 0.08f,
    sliceBlurRelief = 0.18f,
    topFloor = 0.04f,
    topCeiling = 0.95f,
    bottomFloor = 0.02f,
    bottomCeiling = 0.92f,
    refractTint = GlassWeightTints(
        thin = GlassTint(0.12f, 0.06f),
        panel = GlassTint(0.14f, 0.08f),
        thick = GlassTint(0.16f, 0.10f),
        content = GlassTint(0.22f, 0.14f),
    ),
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.24f, 0.16f),
        panel = GlassTint(0.28f, 0.20f),
        thick = GlassTint(0.32f, 0.24f),
        content = GlassTint(0.32f, 0.24f),
    ),
    sliceAlpha = GlassWeightFloats(0.86f, 0.88f, 0.90f, 0.88f),
    saturationDark = 1.25f,
    saturationLight = 1.45f,
    sliceMagnify = 1f,
    sliceBlurRadius = 0,
    bloomHeight = 22.dp,
    bloomAlphaRefract = GlassAlphaPair(0.10f, 0.26f),
    bloomAlphaAmbient = GlassAlphaPair(0.12f, 0.28f),
    shadeHeight = 18.dp,
    shadeAlpha = GlassAlphaPair(0.10f, 0.04f),
    pressGlowRadius = 150.dp,
    pressGlowAlpha = GlassAlphaPair(0.12f, 0.26f),
    rimStrength = GlassWeightFloats(0.62f, 0.72f, 0.86f, 0.58f),
    rimLightBoost = 1.05f,
    rimSoftWidth = 4.dp,
    rimSoftAlpha = GlassAlphaPair(0.10f, 0.18f),
    rimShoulderWidth = 1.2.dp,
    rimShoulderTop = GlassAlphaPair(0.86f, 0.98f),
    rimShoulderMid = GlassAlphaPair(0.26f, 0.36f),
    rimShoulderBottom = GlassAlphaPair(0.34f, 0.44f),
    rimShoulderMidStop = 0.35f,
    rimUnderWidth = 2.dp,
    rimUnderAlpha = GlassAlphaPair(0.16f, 0.08f),
    pressGive = GlassWeightFloats(0.992f, 0.995f, 0.998f, 0.998f),
)

/**
 * Paper: a warm, nearly opaque sheet with a fine tooth. No slice, no highlight, no glass edge at
 * all — nothing that reads as a pane. For long reading sessions.
 */
private val PaperSpec = GlassMaterialSpec(
    style = GlassStyle.PAPER,
    family = GlassFamily.FILM,
    blursBehind = false,
    supportsSlice = false,
    drawsHairline = false,
    drawerFeatherCap = 44.dp,
    drawerFeatherFraction = 0.11f,
    baseMix = 0.75f,
    baseDark = Color(0xFF2B2926),
    baseLight = Color(0xFFF6F1E7),
    accentStrength = 0.04f,
    lightThinner = 0f,
    blurRelief = 0f,
    sliceBlurRelief = 0f,
    topFloor = 0f,
    topCeiling = 1f,
    bottomFloor = 0f,
    bottomCeiling = 1f,
    refractTint = null,
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.92f, 0.88f),
        panel = GlassTint(0.94f, 0.90f),
        thick = GlassTint(0.96f, 0.93f),
        content = GlassTint(0.95f, 0.92f),
    ),
    texture = GlassTextureSpec(
        kind = GlassTexture.PAPER_GRAIN,
        cellPx = 4f,
        // Kept deliberately low: the grain has to stay a tooth, not a pattern, and it must not
        // compete with text on top of it.
        alpha = GlassAlphaPair(0.016f, 0.012f),
    ),
)

/**
 * Carbon fibre: a near-black plate carrying a 2×2 twill weave and one linear highlight.
 *
 * The body colour does the work — the weave is only a highlight, kept low enough that the drawer's
 * feather band stays a ramp (the edge test reads adjacent pixels, so a visible weave must never
 * become a step). It stays dark in both themes on purpose: "black carbon fibre" is the material,
 * not a theme variant of a grey plate.
 */
private val MetalSpec = GlassMaterialSpec(
    style = GlassStyle.METAL,
    family = GlassFamily.FILM,
    blursBehind = false,
    supportsSlice = false,
    drawsHairline = true,
    drawerFeatherCap = 44.dp,
    drawerFeatherFraction = 0.11f,
    baseMix = 0.75f,
    baseDark = Color(0xFF0C0D0F),
    baseLight = Color(0xFF17181B),
    accentStrength = 0.05f,
    lightThinner = 0f,
    blurRelief = 0f,
    sliceBlurRelief = 0f,
    topFloor = 0f,
    topCeiling = 1f,
    bottomFloor = 0f,
    bottomCeiling = 1f,
    refractTint = null,
    ambientTint = GlassWeightTints(
        thin = GlassTint(0.93f, 0.89f),
        panel = GlassTint(0.95f, 0.92f),
        thick = GlassTint(0.97f, 0.95f),
        content = GlassTint(0.96f, 0.93f),
    ),
    hairlineWidth = 1.dp,
    hairlineAlphaDark = 0.12f,
    hairlineAlphaLight = 0.10f,
    texture = GlassTextureSpec(
        kind = GlassTexture.CARBON_FIBER,
        cellPx = 12f,
        alpha = GlassAlphaPair(0.045f, 0.05f),
        sheenCenterFraction = 0.18f,
        sheenWidthFraction = 0.14f,
        sheenAlpha = GlassAlphaPair(0.08f, 0.14f),
    ),
)

/** The one lookup every caller uses. Exhaustive on [GlassStyle]: a new material cannot be missed. */
internal fun glassMaterialSpec(style: GlassStyle): GlassMaterialSpec = when (style) {
    GlassStyle.LIQUID -> LiquidSpec
    GlassStyle.ACRYLIC -> AcrylicSpec
    GlassStyle.FROSTED -> FrostedSpec
    GlassStyle.CLEAR -> ClearSpec
    GlassStyle.PAPER -> PaperSpec
    GlassStyle.METAL -> MetalSpec
}
