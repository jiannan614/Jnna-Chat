package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.ShellDeviceConfig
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
    )
}
