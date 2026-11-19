package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The "custom font" row of the appearance page.
 *
 * Split out of [SettingsAppearancePage] purely to keep that file under the project's 800-line
 * ceiling; the behaviour is unchanged, including the on-disk existence check that decides whether
 * the stored font name can still be shown as active.
 */
@Composable
internal fun CustomFontSettingsItem(
    customFontPath: String,
    customFontName: String,
    onPick: () -> Unit,
) {
    val hasFont by produceState(
        initialValue = false,
        customFontName,
        customFontPath,
    ) {
        value = customFontName.isNotBlank() &&
            customFontPath.isNotBlank() &&
            withContext(Dispatchers.IO) { File(customFontPath).isFile }
    }

    SettingsItem(
        headlineContent = {
            Text(
                text = if (hasFont) customFontName else stringResource(R.string.font_no_file_selected),
                fontWeight = if (hasFont) FontWeight.Medium else FontWeight.Normal,
                color = if (hasFont) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        supportingContent = {
            Text(
                text = stringResource(R.string.font_custom_pick),
                color = if (hasFont) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Default.UploadFile,
                contentDescription = null,
                tint = if (hasFont) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(24.dp),
            )
        },
        modifier = Modifier.clickable(onClick = onPick),
    )
}
