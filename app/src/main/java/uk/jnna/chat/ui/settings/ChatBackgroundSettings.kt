package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import java.io.File

/**
 * "Chat background" settings group.
 *
 * Extracted from [SettingsAppearancePage] to keep that file inside the project's 800-line limit;
 * the group owns nothing but presentation, so every action is passed in by the page.
 */
@Composable
internal fun ChatBackgroundSettingsGroup(
    backgroundPath: String,
    dim: Float,
    onPick: () -> Unit,
    onDimChange: (Float) -> Unit,
    onClear: () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.appearance_chat_background),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = {
                        Text(
                            text = backgroundPath
                                .takeIf { it.isNotBlank() }
                                ?.let { File(it).name }
                                ?: stringResource(R.string.chat_background_none),
                            color = if (backgroundPath.isNotBlank()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    supportingContent = { Text(stringResource(R.string.chat_background_pick)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.Wallpaper,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    modifier = Modifier.clickable(onClick = onPick),
                )
            }
            // Portrait-screen ratio note: using a mismatched aspect ratio makes the chat
            // wallpaper (drawn with ContentScale.Crop) shift/crop unpredictably across phones.
            add {
                SettingsItem(
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.chat_background_ratio_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            }
            if (backgroundPath.isNotBlank()) {
                add {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.chat_background_dim)) },
                        supportingContent = { Text(stringResource(R.string.chat_background_dim_desc)) },
                        leadingContent = {
                            Icon(
                                Icons.Default.Brightness6,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        trailingContent = {
                            Slider(
                                value = dim,
                                onValueChange = onDimChange,
                                valueRange = 0f..0.9f,
                                modifier = Modifier.width(132.dp),
                            )
                        },
                    )
                }
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.chat_background_clear),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        leadingContent = {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        modifier = Modifier.clickable(onClick = onClear),
                    )
                }
            }
        },
    )
}
