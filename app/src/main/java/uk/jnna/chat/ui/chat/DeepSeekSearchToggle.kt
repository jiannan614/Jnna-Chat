package uk.jnna.chat.ui.chat

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Wiring for the DeepSeek web-search switch, kept out of ChatApp so that file stays inside the
 * project's 800-line budget.
 *
 * Two facts shape this:
 *  - `deepseek_web_search` is accepted by the flash family only. Switching search on for a pro
 *    model would persist a flag the request builder has to ignore anyway, so the glyph would light
 *    up while the request carried no tool at all. Telling the user is the honest answer.
 *  - search + deep thinking is DeepSeek's enhanced-search mode: it plans multiple search steps and
 *    is slower and less reliable than plain search. The warning is worth one interruption, not one
 *    per tap, so callers pass whether it was already shown for this conversation.
 */
internal fun toggleDeepSeekWebSearch(
    context: Context,
    viewModel: ChatViewModel,
    controls: EffectiveConversationControls,
    enabled: Boolean,
    warningAlreadyShown: Boolean,
    onWarningShown: () -> Unit,
    haptics: AgoraHaptics,
) {
    if (!controls.deepseekWebSearchModelSupported) {
        viewModel.emitSnackbar(context.getString(R.string.deepseek_web_search_unsupported))
        return
    }
    haptics.toggle(enabled)
    viewModel.updateConversationSetting(controls.settingsOwnerId) {
        it.copy(deepseekWebSearchEnabled = enabled)
    }
    // Turning search on while deep thinking is already on forms the enhanced-search pair.
    if (enabled && controls.thinkingEnabled && !warningAlreadyShown) {
        onWarningShown()
        viewModel.emitSnackbar(
            context.getString(R.string.deepseek_web_search_deep_thinking_warning),
        )
    }
}

/** The same warning for the other order: thinking switched on while search is already active. */
internal fun warnEnhancedSearchOnThinking(
    context: Context,
    viewModel: ChatViewModel,
    controls: EffectiveConversationControls,
    thinkingEnabled: Boolean,
    warningAlreadyShown: Boolean,
    onWarningShown: () -> Unit,
) {
    if (!thinkingEnabled || warningAlreadyShown) return
    if (!controls.deepseekWebSearchEnabled) return
    if (!controls.deepseekWebSearchModelSupported) return
    onWarningShown()
    viewModel.emitSnackbar(
        context.getString(R.string.deepseek_web_search_deep_thinking_warning),
    )
}
