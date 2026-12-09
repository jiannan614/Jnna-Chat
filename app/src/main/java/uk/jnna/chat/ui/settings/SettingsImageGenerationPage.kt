package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.ImageGenerationSettings
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.VideoGenerationSettings
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.ui.components.optionClickable
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.viewmodel.VideoGenerationQuota
import kotlinx.coroutines.launch

/** Offered daily caps. A list of round numbers beats a free-text field nobody can validate. */
private val VIDEO_CAP_CHOICES = listOf(1, 3, 5, 10, 20, 50, 100)

/**
 * The two switches of the §10 bridge.
 *
 * "Default image model" is the single source of truth for whether the feature exists at all: the
 * prompt protocol, the pending card and this page all read the same value, so the model can never
 * be told it may draw while the UI offers no way to confirm (§10.8.2). Leaving it unset is a
 * supported state — the direct image-model path needs nothing here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsImageGenerationPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageSettings = remember(context) { ImageGenerationSettings(context) }
    val defaultModel by imageSettings.defaultModel.collectAsState(initial = null)
    val askBefore by imageSettings.askBeforeGenerating.collectAsState(initial = true)
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val modelAliases by viewModel.settings.modelAliases.collectAsState()
    val modelProviderNames by viewModel.settings.modelProviderNames.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val imageModels = remember(enabledModels) {
        ModelImageCapabilityResolver.bridgeImageModels(enabledModels)
    }
    val videoSettings = remember(context) { VideoGenerationSettings(context) }
    val videoDailyCap by videoSettings.dailyCap.collectAsState(
        initial = VideoGenerationQuota.MAX_VIDEOS_PER_DAY,
    )
    var showVideoCapDialog by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_image_gen),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_image_gen),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.image_gen_default_model)) },
                            supportingContent = {
                                val selected = defaultModel
                                Text(
                                    text = if (selected == null) {
                                        stringResource(R.string.image_gen_default_model_none)
                                    } else {
                                        modelDisplayName(
                                            selected,
                                            modelAliases,
                                            customProviders,
                                            modelProviderNames[selected] != false,
                                        )
                                    },
                                )
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Default.Image,
                                    null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            modifier = Modifier.clickable { showModelDialog = true },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.image_gen_ask_before)) },
                            supportingContent = {
                                Text(stringResource(R.string.image_gen_ask_before_desc))
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Default.Tune,
                                    null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = askBefore,
                                    onCheckedChange = { checked ->
                                        scope.launch { imageSettings.setAskBeforeGenerating(checked) }
                                    },
                                )
                            },
                            modifier = Modifier.clickable {
                                scope.launch { imageSettings.setAskBeforeGenerating(!askBefore) }
                            },
                        )
                    },
                ),
            )
            if (imageModels.isEmpty()) {
                Text(
                    text = stringResource(R.string.image_gen_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Design decision: the video cap is the user's own money, so it is theirs to change — but there is
            // deliberately no "allow without asking" switch next to it. Every clip is confirmed.
            SettingsGroup(
                title = stringResource(R.string.video_gen_daily_cap_title),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.video_gen_daily_cap_title)) },
                            supportingContent = {
                                Text(
                                    text = stringResource(R.string.video_gen_daily_cap_summary),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Default.Tune,
                                    null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            trailingContent = {
                                Text(
                                    text = videoDailyCap.toString(),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            },
                            modifier = Modifier.clickable { showVideoCapDialog = true },
                        )
                    },
                ),
            )
            // Design decision: the one documented account gate, stated before it bites instead of after.
            Text(
                text = stringResource(R.string.image_gen_openai_verification_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }

    if (showVideoCapDialog) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { showVideoCapDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.video_gen_daily_cap_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(VIDEO_CAP_CHOICES, key = { it }) { cap ->
                        SettingsItem(
                            headlineContent = {
                                Text(
                                    text = cap.toString(),
                                    fontWeight = if (videoDailyCap == cap) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            },
                            leadingContent = {
                                RadioButton(
                                    selected = videoDailyCap == cap,
                                    onClick = {
                                        scope.launch { videoSettings.setDailyCap(cap) }
                                        showVideoCapDialog = false
                                    },
                                )
                            },
                            modifier = Modifier.optionClickable {
                                scope.launch { videoSettings.setDailyCap(cap) }
                                showVideoCapDialog = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVideoCapDialog = false }) {
                    Text(stringResource(R.string.provider_cancel))
                }
            },
        )
    }

    if (showModelDialog) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { showModelDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.image_gen_default_model),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SettingsItem(
                            headlineContent = {
                                Text(
                                    text = stringResource(R.string.image_gen_default_model_none),
                                    fontWeight = if (defaultModel == null) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            },
                            leadingContent = {
                                RadioButton(
                                    selected = defaultModel == null,
                                    onClick = {
                                        scope.launch { imageSettings.setDefaultModel(null) }
                                        showModelDialog = false
                                    },
                                )
                            },
                            modifier = Modifier.optionClickable {
                                scope.launch { imageSettings.setDefaultModel(null) }
                                showModelDialog = false
                            },
                        )
                    }
                    items(imageModels, key = { it }) { model ->
                        SettingsItem(
                            headlineContent = {
                                Text(
                                    text = modelDisplayName(
                                        model,
                                        modelAliases,
                                        customProviders,
                                        modelProviderNames[model] != false,
                                    ),
                                    fontWeight = if (defaultModel == model) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = providerDisplayName(
                                        ModelId.parse(model).providerName,
                                        customProviders,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            leadingContent = {
                                RadioButton(
                                    selected = defaultModel == model,
                                    onClick = {
                                        scope.launch { imageSettings.setDefaultModel(model) }
                                        showModelDialog = false
                                    },
                                )
                            },
                            modifier = Modifier.optionClickable {
                                scope.launch { imageSettings.setDefaultModel(model) }
                                showModelDialog = false
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModelDialog = false }) {
                    Text(stringResource(R.string.provider_cancel))
                }
            },
        )
    }
}
