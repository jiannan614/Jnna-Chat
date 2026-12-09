package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.ModelMediaKindResolver
import uk.jnna.chat.data.ShellDeviceConfig
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.ui.chat.bottombar.ChatComposerState
import uk.jnna.chat.ui.chat.bottombar.ComposerAttachmentActions
import uk.jnna.chat.ui.chat.bottombar.ComposerFunctionDrawer
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.ui.common.openAiServiceTierShortLabel
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Builds the function drawer from the chat screen's live state. Kept out of `ChatApp` so the
 * screen file stays inside the source-size budget and the drawer's wiring has one owner.
 */
@Composable
internal fun ComposerDrawerHost(
    composer: ChatComposerState,
    actions: ComposerAttachmentActions,
    viewModel: ChatViewModel,
    dialogState: ChatAppDialogState,
    controls: EffectiveConversationControls,
    selectedModel: String,
    customProviders: List<CustomProviderConfig>,
    shellDevices: List<ShellDeviceConfig>,
    isCompacting: Boolean,
    isLoading: Boolean,
    isSwitching: Boolean,
    isStopping: Boolean,
    canCompact: Boolean,
    haptics: AgoraHaptics,
) {
    // §10.5: with no image model enabled the whole entry stays invisible, so the feature costs
    // nothing for anyone who never configured one.
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val modelAliases by viewModel.settings.modelAliases.collectAsState()
    val imageModels = remember(enabledModels) {
        ModelImageCapabilityResolver.bridgeImageModels(enabledModels)
    }
    // Design decision: pure video models are not offered in the conversation picker at all, so this cell is
    // the only way to reach them — the same shape as the image cell above.
    val videoModels = remember(enabledModels) {
        ModelMediaKindResolver.videoSelectable(enabledModels)
    }
    var imagePickerVisible by remember { mutableStateOf(false) }
    var videoPickerVisible by remember { mutableStateOf(false) }
    val imageModelLabel = remember(selectedModel, imageModels, modelAliases, customProviders) {
        if (selectedModel in imageModels) {
            modelDisplayName(selectedModel, modelAliases, customProviders, true)
        } else {
            ""
        }
    }
    val videoModelLabel = remember(selectedModel, videoModels, modelAliases, customProviders) {
        if (selectedModel in videoModels) {
            modelDisplayName(selectedModel, modelAliases, customProviders, true)
        } else {
            ""
        }
    }
    ComposerFunctionDrawer(
        actions = actions,
        attachEnabled = !isLoading && !isSwitching,
        canCompact = canCompact,
        isCompacting = isCompacting,
        onCompactClick = {
            composer.showFunctionDrawer = false
            dialogState.showManualCompact()
        },
        onAdvancedClick = {
            composer.showFunctionDrawer = false
            dialogState.showAdvanced()
        },
        onClose = { composer.showFunctionDrawer = false },
        showLowContextMode = controls.showLowContextMode,
        lowContextModeEnabled = controls.lowContextModeEnabled,
        onLowContextModeToggle = { enabled ->
            haptics.toggle(enabled)
            viewModel.updateConversationSetting(controls.settingsOwnerId) {
                it.copy(lowContextModeEnabled = enabled)
            }
        },
        codeExecutionVisible = selectedModel.isNotBlank() &&
            providerDisplayName(
                ModelId.parse(selectedModel).providerName,
                customProviders,
            ).equals("google", ignoreCase = true),
        codeExecutionEnabled = controls.codeExecutionEnabled,
        onCodeExecutionToggle = { enabled ->
            haptics.toggle(enabled)
            viewModel.updateConversationSetting(controls.settingsOwnerId) {
                it.copy(codeExecutionEnabled = enabled)
            }
        },
        serviceTierVisible = controls.openAiServiceTierState.available,
        serviceTierLabel = openAiServiceTierShortLabel(
            controls.openAiServiceTierState.enabled,
            controls.openAiServiceTierState.tier,
        ),
        onServiceTierClick = {
            composer.showFunctionDrawer = false
            composer.showServiceTierSheet = true
        },
        showShell = shellDevices.isNotEmpty() && controls.shellAvailable,
        shellEnabled = controls.shellEnabled,
        onShellToggle = { enabled ->
            haptics.toggle(enabled)
            viewModel.updateConversationSetting(controls.settingsOwnerId) {
                it.copy(shellEnabled = enabled)
            }
        },
        imageGenerationVisible = imageModels.isNotEmpty(),
        imageGenerationModelLabel = imageModelLabel,
        onImageGenerationClick = {
            composer.showFunctionDrawer = false
            imagePickerVisible = true
        },
        videoGenerationVisible = videoModels.isNotEmpty(),
        videoGenerationModelLabel = videoModelLabel,
        onVideoGenerationClick = {
            composer.showFunctionDrawer = false
            videoPickerVisible = true
        },
    )
    if (imagePickerVisible) {
        ImageModelPickerDialog(
            imageModels = imageModels,
            selectedModel = selectedModel,
            modelAliases = modelAliases,
            customProviders = customProviders,
            onSelect = { model ->
                viewModel.setActiveModel(model)
                imagePickerVisible = false
            },
            onDismiss = { imagePickerVisible = false },
        )
    }
    if (videoPickerVisible) {
        VideoModelPickerDialog(
            videoModels = videoModels,
            selectedModel = selectedModel,
            modelAliases = modelAliases,
            customProviders = customProviders,
            onSelect = { model ->
                viewModel.setActiveModel(model)
                videoPickerVisible = false
            },
            onDismiss = { videoPickerVisible = false },
        )
    }
}
