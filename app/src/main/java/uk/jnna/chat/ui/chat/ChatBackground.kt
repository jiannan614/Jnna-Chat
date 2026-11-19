package uk.jnna.chat.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.MaterialTheme
import java.io.File

/**
 * User-picked chat wallpaper, drawn behind the message list.
 *
 * The image is decoded at a bounded resolution: a gallery photo is routinely 4000 px wide, and
 * decoding it at full size for a 1080 px screen wastes tens of megabytes and can OOM on low-end
 * devices. [dim] is applied as a scrim whose colour follows the theme — black over a dark theme,
 * white over a light one — so text keeps its contrast either way.
 */
@Composable
internal fun ChatBackground(
    path: String,
    dim: Float,
    modifier: Modifier = Modifier,
) {
    if (path.isBlank()) return

    val bitmap = remember(path) { decodeBounded(path, maxDimension = 1600) } ?: return
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scrim = if (isDarkSurface) Color.Black else Color.White

    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = bitmap.asImageBitmap(),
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

/** Decodes with an integer sample size so the result stays near [maxDimension] on its long edge. */
private fun decodeBounded(path: String, maxDimension: Int): android.graphics.Bitmap? {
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
