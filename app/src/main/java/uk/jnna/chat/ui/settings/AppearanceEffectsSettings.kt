package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.Opacity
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
import androidx.annotation.StringRes
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.RadioButton
import androidx.compose.ui.graphics.vector.ImageVector
import uk.jnna.chat.data.GLASS_STYLE_ACRYLIC
import uk.jnna.chat.data.GLASS_STYLE_LIQUID
import androidx.compose.material.icons.filled.Block

/**
 * Appearance switches that change how the whole app is painted.
 *
 * Kept out of [SettingsAppearancePage] only because that file is already at the per-file line
 * budget; the grouping and row styling match its neighbours exactly.
 */
@Composable
internal fun AppearanceEffectsGroup(viewModel: ChatViewModel) {
    val glassEnabled by viewModel.settings.glassEffectsEnabled.collectAsState()
    val glassStyle by viewModel.settings.glassStyle.collectAsState()
    val dynamicBackdrop by viewModel.settings.dynamicBackdrop.collectAsState()
    val bubbleStyle by viewModel.settings.messageBubbleStyle.collectAsState()
    val bubblesEnabled = bubbleStyle != MESSAGE_BUBBLE_PLAIN
    val userMessageDivider by viewModel.settings.userMessageDivider.collectAsState()

    SettingsGroup(
        title = stringResource(R.string.appearance_effects),
        items = buildList {
            // Three peers in one list: native, liquid, acrylic. The old shape was a master switch
            // plus two rows that only appeared while it was on, which made "off" invisible and made
            // acrylic look like a sub-option of liquid glass.
            add {
                MaterialChoice(
                    titleRes = R.string.glass_style_off,
                    bodyRes = R.string.glass_style_off_desc,
                    icon = Icons.Default.Block,
                    selected = !glassEnabled,
                    onSelect = { viewModel.settings.setGlassEffectsEnabled(false) },
                )
            }
            add {
                MaterialChoice(
                    titleRes = R.string.glass_style_liquid,
                    bodyRes = R.string.glass_style_liquid_desc,
                    icon = Icons.Default.Opacity,
                    selected = glassEnabled && glassStyle == GLASS_STYLE_LIQUID,
                    onSelect = {
                        viewModel.settings.setGlassEffectsEnabled(true)
                        viewModel.settings.setGlassStyle(GLASS_STYLE_LIQUID)
                    },
                )
            }
            add {
                MaterialChoice(
                    titleRes = R.string.glass_style_acrylic,
                    bodyRes = R.string.glass_style_acrylic_desc,
                    icon = Icons.Default.Layers,
                    selected = glassEnabled && glassStyle == GLASS_STYLE_ACRYLIC,
                    onSelect = {
                        viewModel.settings.setGlassEffectsEnabled(true)
                        viewModel.settings.setGlassStyle(GLASS_STYLE_ACRYLIC)
                    },
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.dynamic_backdrop)) },
                    supportingContent = { Text(stringResource(R.string.dynamic_backdrop_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.Gradient,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = dynamicBackdrop,
                            onCheckedChange = { viewModel.settings.setDynamicBackdrop(it) },
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.settings.setDynamicBackdrop(!dynamicBackdrop)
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
            // Sits directly under the bubble row: it is the same question — how a turn is framed —
            // and it applies to both bubble and plain styles, so it is not nested inside the switch.
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.user_message_divider)) },
                    supportingContent = {
                        Text(stringResource(R.string.user_message_divider_desc))
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.HorizontalRule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = userMessageDivider,
                            onCheckedChange = { viewModel.settings.setUserMessageDivider(it) },
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.settings.setUserMessageDivider(!userMessageDivider)
                    },
                )
            }
        },
    )
}

/**
 * One of the two materials. A radio row rather than a switch, because the two styles are peers:
 * picking acrylic is a choice, not the absence of liquid glass.
 */
@Composable
private fun MaterialChoice(
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
    icon: ImageVector,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = { Text(stringResource(bodyRes)) },
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        },
        trailingContent = {
            RadioButton(selected = selected, onClick = onSelect)
        },
        modifier = Modifier.clickable(onClick = onSelect),
    )
}
