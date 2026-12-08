package uk.jnna.chat.ui.theme

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import kotlin.math.max
import kotlin.math.roundToInt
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
        if (image == null) null else runCatching { blurForGlass(image, BLUR_RADIUS) }.getOrNull()
    }
}

/**
 * A softer copy of the published slice, for materials whose recipe asks for a heavier blur
 * ([GlassMaterialSpec.sliceBlurRadius]).
 *
 * Derived here, in the painter, and never published: the backdrop pipeline has exactly one publisher
 * and one cache, and a material must not add a second one. Materials with a zero radius reuse the
 * published slice untouched.
 */
@Composable
private fun rememberSofterSlice(image: ImageBitmap?, radius: Int): ImageBitmap? =
    remember(image, radius) {
        if (image == null || radius <= 0) {
            image
        } else {
            runCatching { blurForGlass(image, radius) }.getOrDefault(image)
        }
    }

private fun blurForGlass(image: ImageBitmap, radius: Int): ImageBitmap {
    val source = image.asAndroidBitmap()
    if (source.width <= 0 || source.height <= 0) return image

    val width = BLUR_WIDTH.coerceAtMost(source.width)
    val height = (source.height * (width.toFloat() / source.width))
        .roundToInt()
        .coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    small.getPixels(pixels, 0, width, 0, 0, width, height)
    boxBlur(pixels, width, height, radius)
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
 * The refracting painter: a tinted film over a blurred, slightly magnified slice of whatever sits
 * behind it, with a bright specular shoulder, a soft inner bloom, a darker bottom edge for
 * thickness, and — for touchable panes — a small press give plus a highlight under the finger.
 *
 * Two grounds, one renderer (see [GlassGround]): a pane that can sample the wallpaper refracts it; a
 * pane over the ambient field stays translucent.
 *
 * This function contains arithmetic and geometry only. Every number comes from [spec]; if a pane
 * needs to look different, change the material's spec, not this file.
 *
 * Apple's material is still: the light sits on the rim and the bloom, it does not travel. Reduce
 * Motion only drops the press animation.
 */
@Composable
internal fun liquidGlassSurface(intent: GlassIntent, spec: GlassMaterialSpec): Modifier {
    val scheme = MaterialTheme.colorScheme
    val backdropState = LocalLiquidBackdrop.current
    val reduceMotion = !LocalAgoraMotionPolicy.current.allowContinuousMotion
    val dark = scheme.background.luminance() < 0.5f
    // A pane must keep a body of its own even when the backdrop is black. AMOLED forces `surface`
    // to #000, and a 70% black film over a black photo is just black: the sidebar and the sheets
    // read as "no material at all". SurfaceContainer is the palette's elevation tone, so leaning
    // on it keeps a visible panel on pure-black themes and is a no-op on normal ones.
    val rawBase = if (dark) lerp(scheme.surface, scheme.surfaceContainer, spec.baseMix) else Color.White
    // A whisper of the accent, not a coat of paint: the tint should colour the glass, not hide it.
    val tint = intent.tint
    val base = if (tint == null) {
        rawBase
    } else {
        lerp(rawBase, tint, intent.accentStrength ?: spec.accentStrength)
    }
    // Two grounds only. A pane that needs to hide arbitrary content is a film material, not liquid
    // glass — that family lives in its own file, so this one never has to become a dense plate.
    val ground = if ((intent.backdrop || intent.refract) && backdropState?.image != null) {
        GlassGround.REFRACT
    } else {
        GlassGround.AMBIENT
    }
    val paint = glassPaint(spec, intent.weight, dark, ground, intent.behindBlurred)
    val backdropFilter = remember(paint.saturation) {
        ColorFilter.colorMatrix(
            ColorMatrix().apply { setToSaturation(paint.saturation) },
        )
    }
    val zoom = intent.magnify ?: spec.sliceMagnify
    val wallpaper = rememberSofterSlice(backdropState?.image, spec.sliceBlurRadius)

    var paneBox by remember { mutableStateOf(Rect.Zero) }
    var pressed by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf<Offset?>(null) }

    val pressTarget = if (pressed && intent.interactive && !reduceMotion) {
        spec.pressGive[intent.weight]
    } else {
        1f
    }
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
            if (intent.interactive) {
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
        .clip(intent.shape)
        .drawBehind {
            val outline = intent.shape.createOutline(size, layoutDirection, this)
            val state = backdropState

            if (paint.ground == GlassGround.REFRACT && wallpaper != null) {
                // Slight magnification is the lens: the blurred scene behind the pane is a touch
                // larger than the room it occupies, so the rim reads as curved glass.
                drawWallpaperSlice(
                    image = wallpaper,
                    backdrop = state?.boxInWindow ?: Rect.Zero,
                    pane = paneBox,
                    alpha = paint.sliceAlpha,
                    zoom = zoom,
                    colorFilter = backdropFilter,
                )
                // Match the scrim ChatBackground draws over the real wallpaper, so the pane does
                // not read as a bright patch punched through a dimmed photo.
                drawRect(
                    color = if (state?.dark != false) Color.Black else Color.White,
                    alpha = (state?.dim ?: 0f).coerceIn(0f, 0.9f),
                )
            }

            if (intent.fill) {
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
            val bloom = spec.bloomHeight.toPx()
            drawOutline(
                outline,
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = spec.bloomAlpha(paint.ground).forTheme(dark)),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = bloom,
                ),
            )
            // Curvature: glass gathers a little shadow at the bottom of its bulge. Skipped on
            // edgeless panes — a dark band along a full-width bar's bottom edge is exactly the
            // "立体分明" outline the owner rejected.
            if (!intent.edgeless) {
                val shade = spec.shadeHeight.toPx()
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = spec.shadeAlpha.forTheme(dark)),
                        startY = (size.height - shade).coerceAtLeast(0f),
                        endY = size.height,
                    ),
                )
            }

            if (pressed) {
                touch?.let { point ->
                    val radius = spec.pressGlowRadius.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = spec.pressGlowAlpha.forTheme(dark)),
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
            if (!intent.edgeless) {
                val rim = spec.rimStrength[intent.weight] * if (dark) 1f else spec.rimLightBoost
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = spec.rimSoftAlpha.forTheme(dark)),
                            Color.Transparent,
                        ),
                    ),
                    style = Stroke(width = spec.rimSoftWidth.toPx()),
                )
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = rim * spec.rimShoulderTop.forTheme(dark)),
                        spec.rimShoulderMidStop to
                            Color.White.copy(alpha = rim * spec.rimShoulderMid.forTheme(dark)),
                        1f to Color.White.copy(alpha = rim * spec.rimShoulderBottom.forTheme(dark)),
                    ),
                    style = Stroke(width = spec.rimShoulderWidth.toPx()),
                )
                drawOutline(
                    outline,
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = spec.rimUnderAlpha.forTheme(dark)),
                        ),
                    ),
                    style = Stroke(width = spec.rimUnderWidth.toPx()),
                )
            }
        }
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
