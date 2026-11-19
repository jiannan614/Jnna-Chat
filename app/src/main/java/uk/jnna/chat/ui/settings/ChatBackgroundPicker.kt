package uk.jnna.chat.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jnna.chat.R
import java.io.File

/**
 * Hosts the chat-wallpaper pick → persist pipeline as a single attachable controller.
 *
 * The picked file is copied into app-private storage before it is persisted, so the system
 * picker's temporary grant can be released immediately and the wallpaper survives a reboot.
 * The image is kept as-is at its original aspect ratio; the chat background view scales it to cover
 * the chat area, so users are asked to pick a portrait photo matching the phone screen.
 *
 * Returns the picker launch action.
 */
@Composable
internal fun ChatBackgroundPickerHost(
    currentPath: String,
    onPersistPath: suspend (String) -> Unit,
    onInvalidImage: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backgroundInvalidMessage = stringResource(R.string.chat_background_invalid)

    val backgroundPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val dest = File(context.filesDir, "chat_bg_${java.util.UUID.randomUUID()}")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    // Decode once before persisting: a mislabelled file would otherwise leave
                    // a blank wallpaper with no way back to the picker.
                    val decodable = runCatching {
                        android.graphics.BitmapFactory.decodeFile(dest.absolutePath) != null
                    }.getOrDefault(false)
                    if (!decodable) {
                        dest.delete()
                        withContext(Dispatchers.Main) { onInvalidImage() }
                        return@launch
                    }
                    currentPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
                    withContext(Dispatchers.Main) {
                        onPersistPath(dest.absolutePath)
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) { onInvalidImage() }
                }
            }
        }
    }

    return { backgroundPickerLauncher.launch(arrayOf("image/*")) }
}
