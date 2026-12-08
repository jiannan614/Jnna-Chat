package uk.jnna.chat.ui.chat.message

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jnna.chat.util.DebugLog
import java.io.File

/**
 * The state of one generated image on its way to the screen.
 *
 * [Failed] carries a short human reason on purpose: when a picture that the pipeline says it wrote
 * does not appear, the reason is the only thing that tells the next round where to look.
 */
internal sealed interface GeneratedImageLoad {
    data object Loading : GeneratedImageLoad
    data class Loaded(val image: ImageBitmap) : GeneratedImageLoad
    data class Failed(val reason: String) : GeneratedImageLoad
}

/** No generated image is decoded larger than this on a side, whatever the provider returned. */
internal const val GENERATED_IMAGE_MAX_DECODE_PX = 2048

/**
 * Decodes the image at [path] off the main thread and keeps it for as long as the caller stays
 * composed.
 *
 * Generated images are this app's own files, so they are read directly instead of through an
 * asynchronous image pipeline: a file that exists must produce a picture, with no cache key, no
 * scheme mapping and no request that can sit unresolved forever. [reloadToken] re-runs the decode
 * for the retry affordance, and [targetPx] caps the decoded size for thumbnails.
 */
@Composable
internal fun rememberGeneratedImageLoad(
    path: String,
    reloadToken: Int = 0,
    targetPx: Int? = null,
): GeneratedImageLoad {
    var state by remember(path, reloadToken, targetPx) {
        mutableStateOf<GeneratedImageLoad>(GeneratedImageLoad.Loading)
    }
    LaunchedEffect(path, reloadToken, targetPx) {
        state = GeneratedImageLoad.Loading
        state = withContext(Dispatchers.IO) { decodeGeneratedImage(path, targetPx) }
    }
    return state
}

private fun decodeGeneratedImage(path: String, targetPx: Int?): GeneratedImageLoad {
    val file = File(path.removePrefix("file://"))
    if (!file.isAbsolute) return GeneratedImageLoad.Failed("路径不是绝对路径")
    if (!file.isFile) return GeneratedImageLoad.Failed("图片文件不存在")
    if (!file.canRead()) return GeneratedImageLoad.Failed("图片文件无法读取")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return GeneratedImageLoad.Failed("不是可解码的图片")
    }
    val limit = targetPx?.coerceAtLeast(1) ?: GENERATED_IMAGE_MAX_DECODE_PX
    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (longestSide / sample > limit) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = runCatching {
        BitmapFactory.decodeFile(file.absolutePath, options)
    }.getOrNull()
    if (bitmap == null) {
        // The reason is on screen already; the log stays free of the file's path.
        DebugLog.e("AgoraImage", "Generated image decode failed")
        return GeneratedImageLoad.Failed("图片解码失败")
    }
    return GeneratedImageLoad.Loaded(bitmap.asImageBitmap())
}
