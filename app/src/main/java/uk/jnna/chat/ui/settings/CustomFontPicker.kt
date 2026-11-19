package uk.jnna.chat.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import uk.jnna.chat.util.readFontName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Document picker for a custom UI font.
 *
 * Extracted from [SettingsAppearancePage] to stay inside the 800-line file limit. The validation
 * contract is unchanged: the picked file is copied into app-private storage, its magic bytes must
 * match a real TTF/OTF container, and only then is the path committed.
 */
@Composable
internal fun rememberCustomFontPicker(
    currentPath: String,
    onRejected: () -> Unit,
    onPicked: (path: String, name: String) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            try {
                currentPath.takeIf { it.isNotBlank() }?.let { File(it).delete() }
                val dest = File(context.filesDir, "custom_font_${java.util.UUID.randomUUID()}")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                // TTF: 0x00010000, OTTO, true, typ1
                val magic = ByteArray(4)
                dest.inputStream().use { it.read(magic) }
                val validFont = when {
                    magic[0] == 0.toByte() && magic[1] == 1.toByte() &&
                        magic[2] == 0.toByte() && magic[3] == 0.toByte() -> true
                    magic[0] == 'O'.code.toByte() && magic[1] == 'T'.code.toByte() &&
                        magic[2] == 'T'.code.toByte() && magic[3] == 'O'.code.toByte() -> true
                    magic[0] == 't'.code.toByte() && magic[1] == 'r'.code.toByte() &&
                        magic[2] == 'u'.code.toByte() && magic[3] == 'e'.code.toByte() -> true
                    magic[0] == 't'.code.toByte() && magic[1] == 'y'.code.toByte() &&
                        magic[2] == 'p'.code.toByte() && magic[3] == '1'.code.toByte() -> true
                    else -> false
                }
                if (!validFont) {
                    dest.delete()
                    withContext(Dispatchers.Main) { onRejected() }
                    return@launch
                }
                val fontName = readFontName(dest)
                withContext(Dispatchers.Main) { onPicked(dest.absolutePath, fontName) }
            } catch (_: Exception) {
                // A failed copy leaves the previous font untouched; nothing to surface.
            }
        }
    }

    return { launcher.launch(arrayOf("font/*", "*/*")) }
}
