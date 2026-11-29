package uk.jnna.chat.ui.theme

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy

/**
 * The wallpaper a liquid pane may refract.
 *
 * Chat publishes this once; panes read it in their draw phase. [image] is a small, already blurred
 * copy of the wallpaper, so sampling it costs a draw call instead of a full-screen RenderEffect on
 * every frame. Null on surfaces without a wallpaper, where the pane falls back to tinted glass.
 */
@Stable
internal class LiquidBackdropState {
    var image by mutableStateOf<ImageBitmap?>(null)
    var dim by mutableFloatStateOf(0.35f)
    var dark by mutableStateOf(true)

    /** Bounds of the wallpaper box in window coordinates, used to align each pane's slice. */
    var boxInWindow by mutableStateOf(Rect.Zero)

    /**
     * How many screens currently draw a wallpaper.
     *
     * The chat screen and the settings screen both publish into this one object. Clearing it from
     * `onDispose` meant that leaving Settings wiped the backdrop the still-alive chat screen was
     * using — and the chat screen does not re-run its publish effect because it never recomposed,
     * so the glass stayed dead until the app was restarted. That was the real "进设置再退出就没了".
     * Counting users makes the clear impossible while anyone still needs it.
     */
    private var users = 0

    fun attach() {
        users++
    }

    fun detach() {
        users = (users - 1).coerceAtLeast(0)
        // Deliberately keeps `image`. Clearing it when the last screen left meant the returning
        // screen rendered its first frames with no slice, fell back to dense frost, and then
        // swapped to refraction once the wallpaper republished — the "由亚克力闪到液体" the owner
        // kept seeing. The slice is a few hundred KB; keeping it costs nothing and makes the first
        // frame after a transition identical to the last one before it.
        // Removal is handled by publishing `null`, which happens when the path becomes blank.
    }
}

internal val LocalLiquidBackdrop = compositionLocalOf<LiquidBackdropState?> { null }


/**
 * Downscaled copy target width and blur pass radius. 320 px with a light 2-pass radius keeps the
 * wallpaper's large shapes readable through the pane — heavy blur is what made panes read as
 * frosted acrylic instead of glass. The owner asked for glass that clearly differs from acrylic:
 * glass *refracts* (a sharper image behind the tint), acrylic *diffuses* (a wash).
 */
private const val BLUR_WIDTH = 320
private const val BLUR_RADIUS = 2

/**
 * Builds the blurred wallpaper copy off the main thread. The source is memoised by the caller, so
 * moving or rotating the device reuses the same ImageBitmap and only the scale changes.
 */
@Composable
internal fun rememberBlurredWallpaper(image: ImageBitmap?): ImageBitmap? {
    // Synchronous on purpose. `produceState` started with null, so the first frames of every cold
    // start (and of every wallpaper change) had no slice: panes fell back to the ambient ground —
    // a dense film with no refraction, i.e. "acrylic" — and then visibly swapped to liquid when the
    // blur landed a moment later. The thumbnail is 320 px and the blur is two box passes; it costs
    // single-digit milliseconds, far less than the 1600 px decode that already happens here.
    return remember(image) {
        if (image == null) null else runCatching { blurForGlass(image) }.getOrNull()
    }
}

private fun blurForGlass(image: ImageBitmap): ImageBitmap {
    val source = image.asAndroidBitmap()
    if (source.width <= 0 || source.height <= 0) return image

    val width = BLUR_WIDTH.coerceAtMost(source.width)
    val height = (source.height * (width.toFloat() / source.width))
        .roundToInt()
        .coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    small.getPixels(pixels, 0, width, 0, 0, width, height)
    boxBlur(pixels, width, height, BLUR_RADIUS)
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    output.setPixels(pixels, 0, width, 0, 0, width, height)
    return output.asImageBitmap()
}

/** Separable box blur: two passes over a thumbnail, far cheaper than a per-frame shader blur. */
private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int) {
    if (radius <= 0) return
    val scratch = IntArray(pixels.size)
    blurPass(pixels, scratch, width, height, radius, horizontal = true)
    blurPass(scratch, pixels, width, height, radius, horizontal = false)
}

private fun blurPass(
    source: IntArray,
    target: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val outer = if (horizontal) height else width
    val inner = if (horizontal) width else height
    for (line in 0 until outer) {
        for (index in 0 until inner) {
            val from = (index - radius).coerceAtLeast(0)
            val to = (index + radius).coerceAtMost(inner - 1)
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (i in from..to) {
                val x = if (horizontal) i else line
                val y = if (horizontal) line else i
                val color = source[y * width + x]
                a += (color ushr 24) and 0xFF
                r += (color ushr 16) and 0xFF
                g += (color ushr 8) and 0xFF
                b += color and 0xFF
                count++
            }
            val x = if (horizontal) index else line
            val y = if (horizontal) line else index
            target[y * width + x] =
                ((a / count) shl 24) or
                    ((r / count) shl 16) or
                    ((g / count) shl 8) or
                    (b / count)
        }
    }
}

/**
 * Liquid-glass material, modelled on iOS 26: a tinted film over a blurred, slightly magnified slice
 * of whatever sits behind it, with a bright specular shoulder, a soft inner bloom, a darker bottom
 * edge for thickness, and — for touchable panes — a small press give plus a highlight under the
 * finger.
 *
 * Three grounds, one renderer (see [GlassGround]): a pane that can sample the wallpaper refracts it;
 * a pane over the ambient field stays translucent; a pane over live content goes dense. The last one
 * is what makes the same material usable in a dialog, a menu and a drawer without a per-call-site
 * opacity guess.
 *
 * Apple's material is still: the light sits on the rim and the bloom, it does not travel. Reduce
 * Motion only drops the press animation.
 */
@Composable
internal fun liquidGlassSurface(
    shape: Shape,
    weight: GlassWeight,
    tint: Color?,
    interactive: Boolean,
    backdrop: Boolean,
    fill: Boolean = true,
    behindBlurred: Boolean = false,
    /** How strongly [tint] is mixed into the pane; 0.06 is a whisper, 0.5 is a tinted button. */
    accentStrength: Float = 0.06f,
    /**
     * Sample the wallpaper slice even though this pane does not sit over arbitrary content.
     *
     * Settings cards live on the wallpaper, not on live text: they must not turn into dense frost
     * when the wallpaper is missing, but they should absolutely refract when it is there. Without
     * this they painted a white film over the *sharp* photo, which is why light-theme settings read
     * as frosted acrylic rather than glass.
     */
    refract: Boolean = false,
    /** Magnification of the sampled slice: 1.025 is a lens, 1.10 is a visible push-in. */
    magnify: Float = 1.025f,
    /**
     * Skip the rim strokes and the bottom shadow, for full-width bars (the settings top bar): on
     * a pane that spans the whole screen, a visible outline reads as a raised plate sitting on
     * the page, not as glass — the owner asked for an edge you cannot see. The bloom stays: light
     * falling from the screen's own top edge reads as ambient, not as an outline.
     */
    edgeless: Boolean = false,
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val backdropState = LocalLiquidBackdrop.current
    val reduceMotion = !LocalAgoraMotionPolicy.current.allowContinuousMotion
    val dark = scheme.background.luminance() < 0.5f
    // A pane must keep a body of its own even when the backdrop is black. AMOLED forces `surface`
    // to #000, and a 70% black film over a black photo is just black: the sidebar and the sheets
    // read as "no material at all". SurfaceContainer is the palette's elevation tone, so leaning
    // on it keeps a visible panel on pure-black themes and is a no-op on normal ones.
    val rawBase = if (dark) lerp(scheme.surface, scheme.surfaceContainer, 0.65f) else Color.White
    // A whisper of the accent, not a coat of paint: the tint should colour the glass, not hide it.
    val base = if (tint == null) rawBase else lerp(rawBase, tint, accentStrength)
    // Two grounds only. A pane that needs to hide arbitrary content is acrylic, not liquid glass —
    // that material lives in its own file, so this one never has to become a dense plate to cope.
    val ground = if ((backdrop || refract) && backdropState?.image != null) {
        GlassGround.REFRACT
    } else {
        GlassGround.AMBIENT
    }
    val paint = glassPaint(weight, dark, ground, behindBlurred)
    val backdropFilter = remember(paint.saturation) {
        ColorFilter.colorMatrix(
            ColorMatrix().apply { setToSaturation(paint.saturation) },
        )
    }

    var paneBox by remember { mutableStateOf(Rect.Zero) }
    var pressed by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf<Offset?>(null) }

    val pressTarget = if (pressed && interactive && !reduceMotion) pressGive(weight) else 1f
    val pressScale by animateFloatAsState(
        targetValue = pressTarget,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 900f),
        label = "liquidPress",
    )

    // No receiver here: the caller's chain is appended in `glassSurface`, which is the only place
    // that can do it. Building the pane from a bare Modifier used to silently drop every
    // `fillMaxWidth` / `padding` written before `.glassSurface(…)` — a 42dp drawer button rendered
    // full-height, and settings cards ignored their gutters.
    return Modifier
        .onGloballyPositioned { paneBox = it.boundsInWindow() }
        .then(
            if (interactive) {
                Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        pressed = true
                        touch = down.position
                        var change = down
                        while (change.pressed) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val next = event.changes.firstOrNull { it.id == down.id } ?: break
                            touch = next.position
                            change = next
                        }
                        pressed = false
                        touch = null
                    }
                }
            } else {
                Modifier
            },
        )
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
        }
        .clip(shape)
        .drawBehind {
            val outline = shape.createOutline(size, layoutDirection, this)
            val state = backdropState
            val wallpaper = state?.image

            if (paint.ground == GlassGround.REFRACT && wallpaper != null) {
                // Slight magnification is the lens: the blurred scene behind the pane is a touch
                // larger than the room it occupies, so the rim reads as curved glass.
                drawWallpaperSlice(
                    image = wallpaper,
                    backdrop = state.boxInWindow,
                    pane = paneBox,
                    alpha = paint.sliceAlpha,
                    zoom = magnify,
                    colorFilter = backdropFilter,
                )
                // Match the scrim ChatBackground draws over the real wallpaper, so the pane does
                // not read as a bright patch punched through a dimmed photo.
                drawRect(
                    color = if (state.dark) Color.Black else Color.White,
                    alpha = state.dim.coerceIn(0f, 0.9f),
                )
            }

            if (fill) {
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        listOf(
                            base.copy(alpha = paint.topAlpha),
                            base.copy(alpha = paint.bottomAlpha),
                        ),
                    ),
                )
            }

            // Specular bloom along the top shoulder: the single strongest "this is glass" cue.
            // Anchored to an absolute height, not a fraction of the pane, or a full-height drawer
            // would turn into a white wash. A frosted pane leans on it harder because it has no
            // photo to give the surface life.
            val bloom = GlassBloomHeight.toPx()
            val bloomAlpha = when (paint.ground) {
                GlassGround.REFRACT -> if (dark) 0.13f else 0.34f
                GlassGround.AMBIENT -> if (dark) 0.15f else 0.36f
            }
            drawOutline(
                outline,
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = bloomAlpha),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = bloom,
                ),
            )
            // Curvature: glass gathers a little shadow at the bottom of its bulge. Skipped on
            // edgeless panes — a dark band along a full-width bar's bottom edge is exactly the
            // "立体分明" outline the owner rejected.
            if (!edgeless) {
                val shade = 18.dp.toPx()
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = if (dark) 0.12f else 0.045f),
                        startY = (size.height - shade).coerceAtLeast(0f),
                        endY = size.height,
                    ),
                )
            }

            if (pressed) {
                touch?.let { point ->
                    val radius = 150.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (dark) 0.12f else 0.26f),
                                Color.Transparent,
                            ),
                            center = point,
                            radius = radius,
                        ),
                        radius = radius,
                        center = point,
                    )
                }
            }

            // Refractive rim: a soft bevel, a crisp bright shoulder, and a dark under-edge.
            // The shoulder is per-weight: D1 was a drawer with no visible edge in dark mode, so
            // THICK gets the brightest rim and CONTENT the softest (it carries body copy and a
            // hard white line around a paragraph reads as a border, not as glass). Edgeless
            // panes skip all three — see the parameter's doc.
            if (!edgeless) {
                val rim = rimStrength(weight, dark)
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (dark) 0.10f else 0.18f),
                            Color.Transparent,
                        ),
                    ),
                    style = Stroke(width = 4.dp.toPx()),
                )
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = rim * if (dark) 0.86f else 0.98f),
                        0.35f to Color.White.copy(alpha = rim * if (dark) 0.26f else 0.36f),
                        1f to Color.White.copy(alpha = rim * if (dark) 0.34f else 0.44f),
                    ),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = if (dark) 0.16f else 0.08f)),
                    ),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
}

/**
 * Press give for panes that are themselves touch targets (the composer, the top-bar capsules).
 * Deliberately shallow: scaling a text field is not an iOS affordance — buttons get the deeper
 * [iosPressScale] instead.
 */
private fun pressGive(weight: GlassWeight): Float = when (weight) {
    GlassWeight.THIN -> 0.992f
    GlassWeight.PANEL -> 0.995f
    GlassWeight.THICK -> 0.998f
    GlassWeight.CONTENT -> 0.998f
}

/**
 * Draws the part of [image] that currently sits behind [pane], using the same centre-crop mapping
 * the wallpaper itself uses. Pane and wallpaper rectangles are in window coordinates, so the slice
 * lines up with the photo even as the composer and top bar move.
 */
private fun DrawScope.drawWallpaperSlice(
    image: ImageBitmap,
    backdrop: Rect,
    pane: Rect,
    alpha: Float = 0.92f,
    /**
     * 1f samples the pane's exact rectangle. Values above 1 pull from a slightly smaller source
     * region, so the drawn scene is magnified around the pane's centre — the cheap stand-in for
     * the curved-glass lens.
     */
    zoom: Float = 1f,
    colorFilter: ColorFilter? = null,
) {
    if (backdrop.width <= 0f || backdrop.height <= 0f) return
    if (pane.width <= 0f || pane.height <= 0f) return
    if (image.width <= 0 || image.height <= 0) return

    val scale = max(backdrop.width / image.width, backdrop.height / image.height)
    if (scale <= 0f) return
    val shownWidth = image.width * scale
    val shownHeight = image.height * scale
    val cropX = (shownWidth - backdrop.width) / 2f
    val cropY = (shownHeight - backdrop.height) / 2f

    val left = (pane.left - backdrop.left + cropX) / scale
    val top = (pane.top - backdrop.top + cropY) / scale
    val right = left + pane.width / scale
    val bottom = top + pane.height / scale

    val maxX = image.width.toFloat()
    val maxY = image.height.toFloat()
    val safeZoom = zoom.coerceAtLeast(1f)
    val centerX = (left + right) / 2f
    val centerY = (top + bottom) / 2f
    val halfWidth = (right - left) / (2f * safeZoom)
    val halfHeight = (bottom - top) / (2f * safeZoom)
    val srcLeft = (centerX - halfWidth).coerceIn(0f, maxX)
    val srcTop = (centerY - halfHeight).coerceIn(0f, maxY)
    // Pane can sit fully outside the photo (short wallpaper, tall window); bail instead of
    // coercing into an empty range, which would throw.
    val srcRight = (centerX + halfWidth).coerceAtLeast(srcLeft + 1f).coerceAtMost(maxX)
    val srcBottom = (centerY + halfHeight).coerceAtLeast(srcTop + 1f).coerceAtMost(maxY)
    if (srcRight <= srcLeft || srcBottom <= srcTop) return

    drawImage(
        image = image,
        srcOffset = IntOffset(srcLeft.roundToInt(), srcTop.roundToInt()),
        srcSize = IntSize(
            (srcRight - srcLeft).roundToInt().coerceAtLeast(1),
            (srcBottom - srcTop).roundToInt().coerceAtLeast(1),
        ),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(
            size.width.roundToInt().coerceAtLeast(1),
            size.height.roundToInt().coerceAtLeast(1),
        ),
        alpha = alpha,
        colorFilter = colorFilter,
        filterQuality = FilterQuality.Low,
    )
}
