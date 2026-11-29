package uk.jnna.chat.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material3.MaterialTheme
import java.io.File
import uk.jnna.chat.ui.theme.LocalLiquidBackdrop
import uk.jnna.chat.ui.theme.rememberBlurredWallpaper

/**
 * User-picked chat wallpaper, drawn behind the message list.
 *
 * The image is decoded at a bounded resolution: a gallery photo is routinely 4000 px wide, and
 * decoding it at full size for a 1080 px screen wastes tens of megabytes and can OOM on low-end
 * devices. [dim] is applied as a scrim whose colour follows the theme — black over a dark theme,
 * white over a light one — so text keeps its contrast either way.
 */
/**
 * Decodes the wallpaper once for both the real background and the liquid-glass panes, so switching
 * glass styles never decodes the same photo twice.
 */
@Composable
internal fun rememberChatWallpaper(path: String): ImageBitmap? =
    remember(path) { ChatWallpaperCache.load(path).image }

/**
 * One process-wide copy of the decoded wallpaper and its blur slice.
 *
 * The chat screen is torn down and rebuilt when Settings closes, so `remember(path)` decoded the
 * same 1600 px photo again on every round-trip. On a real photo that is a few hundred milliseconds
 * during which the window shows nothing but the root background — then the wallpaper and the glass
 * appear together, which reads as "由原生重新渲染到液体". Caching removes the re-decode entirely.
 *
 * One entry is enough: a phone shows one wallpaper at a time, and the entry is keyed by size and
 * mtime so replacing the file invalidates it.
 */
private object ChatWallpaperCache {
    class Entry(val key: String, val image: ImageBitmap?, val slice: ImageBitmap?)

    private var entry: Entry? = null

    fun load(path: String): Entry {
        val key = runCatching {
            val file = File(path)
            "$path:${file.length()}:${file.lastModified()}"
        }.getOrDefault(path)
        entry?.let { if (it.key == key) return it }
        val image = runCatching { decodeBounded(path, maxDimension = 1600)?.asImageBitmap() }
            .getOrNull()
        val slice = runCatching { decodeBounded(path, maxDimension = 320)?.asImageBitmap() }
            .getOrNull()
        return Entry(key, image, slice).also { entry = it }
    }
}

@Composable
internal fun ChatBackground(
    path: String,
    dim: Float,
    modifier: Modifier = Modifier,
    /**
     * Publish the blurred slice and wallpaper bounds into the shared [LiquidBackdropState].
     *
     * The chat screen is the **only** publisher. Settings also draws this wallpaper behind its own
     * cards, but it must not write: the overlay enters inside a scaled graphicsLayer, and
     * `boundsInWindow()` *includes* render transforms — so its first placement callback fires
     * while the page is still at 0.92 scale and would park a shrunken wallpaper rect in the
     * shared state. Nothing rewrites it afterwards (the layout never moves), so the chat's top
     * bar and composer would keep sampling their slice from that wrong rect — the "原生→液体"
     * flash on returning to chat, seen only when a wallpaper exists (without one no pane reads
     * the bounds at all). A publisher that never animates keeps the shared rect constant.
     */
    publishToBackdrop: Boolean = true,
) {
    // Both decode paths are cached together: the slice is decoded on its own (small) so a failed
    // big decode cannot take the material down with it, and neither is redone when this screen is
    // rebuilt after a trip to Settings.
    val cached = remember(path) { ChatWallpaperCache.load(path) }
    val image = cached.image
    val blurred = rememberBlurredWallpaper(cached.slice)
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scrim = if (isDarkSurface) Color.Black else Color.White
    val backdrop = LocalLiquidBackdrop.current

    if (backdrop != null && publishToBackdrop) {
        // Publish the already blurred copy once; every liquid pane samples it instead of running
        // its own blur. The box bounds let each pane align its slice with the photo behind it.
        SideEffect {
            // `?: backdrop.image`: one screen failing to decode must not blank the material for
            // the other screen that is still on the stack.
            backdrop.image = blurred ?: backdrop.image
            backdrop.dim = dim
            backdrop.dark = isDarkSurface
        }
        DisposableEffect(backdrop) {
            backdrop.attach()
            onDispose { backdrop.detach() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (backdrop != null && publishToBackdrop) {
                    Modifier.onGloballyPositioned { backdrop.boxInWindow = it.boundsInWindow() }
                } else {
                    Modifier
                },
            ),
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrim.copy(alpha = dim.coerceIn(0f, 0.9f)))
            )
        }
    }
}

/**
 * Visible floor for the chat's decorative glow field.
 *
 * The field is intentionally invisible in light mode and nearly invisible in dark mode, so text and
 * streaming stay the only moving things. Liquid glass changes that requirement: without something
 * behind it the panes would be a white film on a white page, so while the material is on the field
 * gets a small, still-subtle floor and the switch reads as a real change even before the user picks
 * a wallpaper. Dynamic Colour Backdrop keeps its own, slightly stronger values.
 */
internal fun chatFieldAlphas(
    dark: Boolean,
    newChat: Boolean,
    dynamicBackdrop: Boolean,
    glassField: Boolean,
): Pair<Float, Float> = when {
    !dark && dynamicBackdrop -> 0.08f to 0.04f
    !dark && glassField -> 0.09f to 0.05f
    !dark -> 0.00f to 0.00f
    newChat && glassField -> 0.24f to 0.12f
    newChat -> 0.20f to 0.10f
    dynamicBackdrop -> 0.10f to 0.05f
    glassField -> 0.09f to 0.05f
    else -> 0.02f to 0.01f
}

/** Decodes with an integer sample size so the result stays near [maxDimension] on its long edge. */private fun decodeBounded(path: String, maxDimension: Int): android.graphics.Bitmap? {
    if (!File(path).isFile) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / sample > maxDimension) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
