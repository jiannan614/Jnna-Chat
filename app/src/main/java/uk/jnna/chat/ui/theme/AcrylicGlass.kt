package uk.jnna.chat.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The film painter: a dense plate, one hairline, and — for the materials that ask for it — a
 * procedural surface texture.
 *
 * It is not "liquid glass minus the effect". It draws no wallpaper slice, no specular bloom and no
 * rim gradient. That is deliberate: the two families used to share one renderer, liquid was painted
 * on top of an acrylic base, and the result was a surface that was neither see-through nor solid.
 * Two independent implementations means each can be tuned without dragging the other with it, which
 * is exactly the failure mode the owner kept hitting ("修好浅色暗色坏，修好暗色浅色坏").
 *
 * Films trade transparency for legibility: they stay readable over any wallpaper and cost nothing to
 * render. Every number comes from [spec]; this file contains no tuning.
 */
@Composable
internal fun Modifier.acrylicSurface(intent: GlassIntent, spec: GlassMaterialSpec): Modifier {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val baseDark = spec.baseDark
    val baseLight = spec.baseLight
    val rawBase = when {
        dark && baseDark != null -> baseDark
        !dark && baseLight != null -> baseLight
        dark -> lerp(scheme.surface, scheme.surfaceContainer, spec.baseMix)
        else -> Color.White
    }
    // Film materials keep the material's own accent strength: the caller's override only ever
    // reached the refracting painter, and honouring it here would change how acrylic looks today.
    val tint = intent.tint
    val base = if (tint == null) rawBase else lerp(rawBase, tint, spec.accentStrength)
    // A film never refracts, so it always resolves on the ambient ground and never takes blur
    // relief: there is no slice to thin out and nothing behind it to hide.
    val paint = glassPaint(spec, intent.weight, dark, GlassGround.AMBIENT, behindBlurred = false)
    val hairline = if (dark) {
        Color.White.copy(alpha = spec.hairlineAlphaDark)
    } else {
        scheme.onSurface.copy(alpha = spec.hairlineAlphaLight)
    }
    val textureBrush = rememberTextureBrush(spec.texture, dark)

    val plate = this
        .clip(intent.shape)
        .background(
            Brush.verticalGradient(
                listOf(base.copy(alpha = paint.topAlpha), base.copy(alpha = paint.bottomAlpha)),
            ),
        )
    val brush = textureBrush
    val textured = if (brush == null) {
        plate
    } else {
        plate.drawBehind {
            drawRect(brush = brush)
            val sheen = spec.texture.sheenAlpha.forTheme(dark)
            if (sheen > 0f && spec.texture.sheenWidthFraction > 0f) {
                // One linear highlight, horizontal on purpose: a diagonal sweep would draw a seam
                // wherever a pane fades out sideways.
                val center = size.height * spec.texture.sheenCenterFraction
                val half = size.height * spec.texture.sheenWidthFraction / 2f
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.5f to Color.White.copy(alpha = sheen),
                        1f to Color.Transparent,
                        startY = (center - half).coerceAtLeast(0f),
                        endY = (center + half).coerceAtMost(size.height),
                    ),
                )
            }
        }
    }
    // A zero-width border is not "invisible": Skia treats stroke width 0 as a hairline, so the
    // border node has to be absent, not merely thin. Paper has no glass edge at all, so its spec
    // switches the hairline off the same way an edgeless caller does.
    return if (intent.edgeless || !spec.drawsHairline) {
        textured
    } else {
        textured.border(spec.hairlineWidth, hairline, intent.shape)
    }
}

/** Fallback used by [glassSurface] when the material switch is off entirely. */
@Composable
internal fun Modifier.solidSurface(shape: Shape, color: Color): Modifier =
    background(color, shape)

/**
 * The repeating brush a texture is drawn with, built once per material and theme.
 *
 * A generated bitmap plus a repeating shader keeps a full-screen drawer at one draw call; drawing
 * a cell at a time would cost hundreds of thousands of draw calls per frame. Nothing here
 * animates, so the texture is safe under Reduce Motion.
 */
@Composable
private fun rememberTextureBrush(texture: GlassTextureSpec, dark: Boolean): ShaderBrush? {
    val kind = texture.kind
    val cellPx = texture.cellPx
    val alpha = texture.alpha.forTheme(dark)
    return remember(kind, cellPx, alpha) {
        if (kind == GlassTexture.NONE || alpha <= 0f) {
            null
        } else {
            ShaderBrush(
                ImageShader(
                    image = textureBitmap(kind, cellPx, alpha),
                    tileModeX = TileMode.Repeated,
                    tileModeY = TileMode.Repeated,
                ),
            )
        }
    }
}

/** Tile edge of every generated texture. A multiple of every cell pitch, so tiles never seam. */
private const val TEXTURE_TILE = 96

private fun textureBitmap(kind: GlassTexture, cellPx: Float, alpha: Float): ImageBitmap {
    val cell = cellPx.coerceIn(2f, 16f).roundToInt()
    val size = TEXTURE_TILE
    val pixels = IntArray(size * size)
    when (kind) {
        GlassTexture.PAPER_GRAIN -> {
            // A regular tooth rather than random noise: neighbouring cells alternate light and dark,
            // so any few pixels average back to the sheet's own tone. Random specks would make the
            // plate shimmer as a pane fades.
            val speck = (alpha * 255f).roundToInt().coerceIn(0, 255)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val lighter = ((x / cell) + (y / cell)) % 2 == 0
                    pixels[y * size + x] = if (lighter) {
                        (speck shl 24) or 0xFFFFFF
                    } else {
                        speck shl 24
                    }
                }
            }
        }
        GlassTexture.CARBON_FIBER -> {
            // 2×2 twill: tows alternate direction along a four-cell diagonal, which is what makes a
            // weave read as a diagonal rib instead of a checkerboard. Every tow is one smooth
            // highlight that falls to zero at its own edges, so the tile can repeat without a seam
            // and no two neighbouring pixels differ by more than the drawer's feather tolerance
            // allows. Weft tows sit darker, so the two directions stay distinguishable.
            val peak = (alpha * 255f).roundToInt().coerceIn(0, 255)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val warp = ((x / cell) + (y / cell)) % 4 < 2
                    val along = (if (warp) y else x) % cell + 0.5f
                    // Across the tow too, not only along it: a warp tow sits at full profile for its
                    // whole width, so without this a horizontal scan — exactly what the drawer's
                    // edge test does — reads a step of nearly `peak` at every warp/weft boundary.
                    // The cross profile keeps the largest neighbour-to-neighbour jump at ~0.36*peak.
                    val across = (if (warp) x else y) % cell + 0.5f
                    val profile = sin(PI.toFloat() * along / cell) * sin(PI.toFloat() * across / cell)
                    val weight = if (warp) 1f else 0.6f
                    val a = (peak * profile * weight).roundToInt().coerceIn(0, 255)
                    if (a == 0) continue
                    pixels[y * size + x] = (a shl 24) or 0xFFFFFF
                }
            }
        }
        GlassTexture.NONE -> Unit
    }
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    return bitmap.asImageBitmap()
}
