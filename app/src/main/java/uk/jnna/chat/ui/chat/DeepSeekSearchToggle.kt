package uk.jnna.chat.ui.chat

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Wiring for the hosted web-search switch, kept out of ChatApp so that file stays inside the
 * project's 800-line budget.
 *
 * Two facts shape this:
 *  - The switch is only offered for a model the request layer will actually search with. Turning
 *    it on for a model that cannot carry it would persist a flag the request builder has to ignore
 *    anyway, so the glyph would light up while the request carried nothing. Telling the user is the
 *    honest answer; the capability question itself is asked of
 *    [uk.jnna.chat.api.DomesticRequestAdapter.webSearchModelSupported], never re-derived here.
 *  - search + deep thinking is *DeepSeek's* enhanced-search mode: it plans multiple search steps
 *    and is slower and less reliable than plain search. DashScope/Qwen pairs the two switches with
 *    no such mode, so the warning is gated on the endpoint's flavor instead of on the model name.
 *    It is worth one interruption, not one per tap, so callers pass whether it was already shown
 *    for this conversation.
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
    // Also remember the choice as the app-wide default. The next New Chat has no override yet, so
    // without this write every new window would open with search silently off.
    viewModel.settings.setDeepseekWebSearchSticky(enabled)
    // Turning search on while deep thinking is already on forms the enhanced-search pair.
    if (enabled && controls.thinkingEnabled && !warningAlreadyShown) {
        onWarningShown()
        enhancedSearchWarning(context, controls)?.let(viewModel::emitSnackbar)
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
    val warning = enhancedSearchWarning(context, controls) ?: return
    onWarningShown()
    viewModel.emitSnackbar(warning)
}

/**
 * The enhanced-search warning, or `null` when this endpoint has no such mode.
 *
 * Only official DeepSeek runs enhanced search when both switches are on. Qwen/DashScope (including
 * the DeepSeek models it hosts) keeps `enable_thinking` and `enable_search` independent, so the
 * DeepSeek copy would describe a mechanism the user's request never triggers.
 */
private fun enhancedSearchWarning(
    context: Context,
    controls: EffectiveConversationControls,
): String? = when (controls.webSearchVendorFlavor) {
    VendorFlavor.DEEPSEEK -> context.getString(R.string.deepseek_web_search_deep_thinking_warning)
    else -> null
}
