package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.GLASS_STYLE_ACRYLIC
import uk.jnna.chat.data.GLASS_STYLE_CLEAR
import uk.jnna.chat.data.GLASS_STYLE_FROSTED
import uk.jnna.chat.data.GLASS_STYLE_LIQUID
import uk.jnna.chat.data.GLASS_STYLE_METAL
import uk.jnna.chat.data.GLASS_STYLE_PAPER
import uk.jnna.chat.data.MESSAGE_BUBBLE_BUBBLE
import uk.jnna.chat.data.MESSAGE_BUBBLE_PLAIN
import uk.jnna.chat.data.MESSAGE_BUBBLE_USER_ONLY
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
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
    val glassStyle by viewModel.settings.glassStyle.collectAsState()
    val dynamicBackdrop by viewModel.settings.dynamicBackdrop.collectAsState()
    val bubbleStyle by viewModel.settings.messageBubbleStyle.collectAsState()
    val bubblesEnabled = bubbleStyle != MESSAGE_BUBBLE_PLAIN
    val hideAssistantBubble = bubbleStyle == MESSAGE_BUBBLE_USER_ONLY
    val userMessageDivider by viewModel.settings.userMessageDivider.collectAsState()

    val currentMaterial = glassMaterialOptions.firstOrNull { it.matches(glassEnabled, glassStyle) }
        ?: glassMaterialOptions.first()
    var materialMenuExpanded by remember { mutableStateOf(false) }

    SettingsGroup(
        title = stringResource(R.string.appearance_effects),
        items = buildList {
            // One row, not seven. A material list that long pushed the real switches off the page
            // and made every material look like a separate feature; the picker keeps the same
            // information (name plus what it is for) behind the one tap the theme pickers use.
            add {
                MaterialPicker(
                    titleRes = R.string.glass_material_title,
                    current = currentMaterial,
                    options = glassMaterialOptions,
                    expanded = materialMenuExpanded,
                    onExpandedChange = { materialMenuExpanded = it },
                    onSelect = { option ->
                        if (option.style == null) {
                            viewModel.settings.setGlassEffectsEnabled(false)
                        } else {
                            viewModel.settings.setGlassEffectsEnabled(true)
                            viewModel.settings.setGlassStyle(option.style)
                        }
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
            // A child of the bubble row: with bubbles off there is nothing left to hide, so the row
            // only exists while the container is on.
            if (bubblesEnabled) {
                add {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.hide_assistant_bubble)) },
                        supportingContent = {
                            Text(stringResource(R.string.hide_assistant_bubble_desc))
                        },
                        leadingContent = {
                            Icon(
                                Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = hideAssistantBubble,
                                onCheckedChange = { checked ->
                                    viewModel.settings.setMessageBubbleStyle(
                                        if (checked) MESSAGE_BUBBLE_USER_ONLY else MESSAGE_BUBBLE_BUBBLE,
                                    )
                                },
                            )
                        },
                        modifier = Modifier.clickable {
                            viewModel.settings.setMessageBubbleStyle(
                                if (hideAssistantBubble) MESSAGE_BUBBLE_BUBBLE else MESSAGE_BUBBLE_USER_ONLY,
                            )
                        },
                    )
                }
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
 * One selectable material. [style] is the stored value; null is the "native, no material" choice,
 * which is the absence of the switch rather than a seventh material.
 */
private data class GlassMaterialOption(
    val titleRes: Int,
    val bodyRes: Int,
    val icon: ImageVector,
    val style: String?,
) {
    fun matches(glassEnabled: Boolean, glassStyle: String): Boolean =
        if (style == null) !glassEnabled else glassEnabled && glassStyle == style
}

/** Native first, then the three refracting materials, then the three films. */
private val glassMaterialOptions = listOf(
    GlassMaterialOption(
        R.string.glass_style_off,
        R.string.glass_style_off_desc,
        Icons.Default.Block,
        null,
    ),
    GlassMaterialOption(
        R.string.glass_style_liquid,
        R.string.glass_style_liquid_desc,
        Icons.Default.Opacity,
        GLASS_STYLE_LIQUID,
    ),
    GlassMaterialOption(
        R.string.glass_style_frosted,
        R.string.glass_style_frosted_desc,
        Icons.Default.BlurOn,
        GLASS_STYLE_FROSTED,
    ),
    GlassMaterialOption(
        R.string.glass_style_clear,
        R.string.glass_style_clear_desc,
        Icons.Default.Visibility,
        GLASS_STYLE_CLEAR,
    ),
    GlassMaterialOption(
        R.string.glass_style_acrylic,
        R.string.glass_style_acrylic_desc,
        Icons.Default.Layers,
        GLASS_STYLE_ACRYLIC,
    ),
    GlassMaterialOption(
        R.string.glass_style_paper,
        R.string.glass_style_paper_desc,
        Icons.Default.Article,
        GLASS_STYLE_PAPER,
    ),
    GlassMaterialOption(
        R.string.glass_style_metal,
        R.string.glass_style_metal_desc,
        Icons.Default.GridOn,
        GLASS_STYLE_METAL,
    ),
)

/**
 * The material row: current value on the right, the whole list behind a tap.
 *
 * The row keeps the description of the *current* material visible, so the page still answers
 * "what am I looking at" without opening anything.
 */
@Composable
private fun MaterialPicker(
    titleRes: Int,
    current: GlassMaterialOption,
    options: List<GlassMaterialOption>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (GlassMaterialOption) -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = { Text(stringResource(current.bodyRes)) },
        leadingContent = {
            Icon(
                current.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        },
        trailingContent = {
            Box {
                Text(
                    stringResource(current.titleRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(96.dp).padding(end = 4.dp),
                    textAlign = TextAlign.End,
                )
                AgoraDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { onExpandedChange(false) },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp,
                ) {
                    options.forEach { option ->
                        AgoraDropdownMenuItem(
                            text = {
                                Column {
                                    Text(stringResource(option.titleRes))
                                    Text(
                                        stringResource(option.bodyRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            leadingIcon = {
                                if (option == current) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            trailingIcon = { Icon(option.icon, contentDescription = null) },
                            onClick = {
                                onSelect(option)
                                onExpandedChange(false)
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable { onExpandedChange(true) },
    )
}
