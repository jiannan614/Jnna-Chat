package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.MESSAGE_BUBBLE_BUBBLE
import uk.jnna.chat.data.MESSAGE_BUBBLE_PLAIN
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Appearance switches that change how the whole app is painted.
 *
 * Kept out of [SettingsAppearancePage] only because that file is already at the per-file line
 * budget; the grouping and row styling match its neighbours exactly.
 */
@Composable
internal fun AppearanceEffectsGroup(viewModel: ChatViewModel) {
    val glassEnabled by viewModel.settings.glassEffectsEnabled.collectAsState()
    val bubbleStyle by viewModel.settings.messageBubbleStyle.collectAsState()
    val bubblesEnabled = bubbleStyle != MESSAGE_BUBBLE_PLAIN

    SettingsGroup(
        title = stringResource(R.string.appearance_effects),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.glass_effects)) },
                    supportingContent = { Text(stringResource(R.string.glass_effects_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.BlurOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = glassEnabled,
                            onCheckedChange = { viewModel.settings.setGlassEffectsEnabled(it) },
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.settings.setGlassEffectsEnabled(!glassEnabled)
                    },
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.message_bubbles)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (bubblesEnabled) {
                                    R.string.message_bubbles_desc_on
                                } else {
                                    R.string.message_bubbles_desc_off
                                },
                            ),
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.ChatBubbleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = bubblesEnabled,
                            onCheckedChange = { checked ->
                                viewModel.settings.setMessageBubbleStyle(
                                    if (checked) MESSAGE_BUBBLE_BUBBLE else MESSAGE_BUBBLE_PLAIN,
                                )
                            },
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.settings.setMessageBubbleStyle(
                            if (bubblesEnabled) MESSAGE_BUBBLE_PLAIN else MESSAGE_BUBBLE_BUBBLE,
                        )
                    },
                )
            }
        },
    )
}
