package uk.jnna.chat.ui.chat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBottomBarControlOrderTest {
    @Test
    fun `composer uses one glass pane and the message list fades over the live background`() {
        val chatApp = mainSource("uk/jnna/chat/ui/chat/ChatApp.kt")
        val surface = mainSource("uk/jnna/chat/ui/chat/bottombar/ChatComposerSurface.kt")
        val masks = mainSource("uk/jnna/chat/util/GradientBlur.kt")

        assertTrue(chatApp.contains("ChatComposerSurface("))
        // One transparent pane with a single glass surface: no stacked inner card, no expand mode.
        assertTrue(surface.contains("color = Color.Transparent"))
        assertTrue(surface.contains("Spacer(modifier = Modifier.height(12.dp))"))
        assertTrue(surface.contains(".glassSurface("))
        assertTrue(surface.contains("weight = GlassWeight.THIN"))
        assertTrue(surface.contains("WindowInsets.navigationBars.union(WindowInsets.ime)"))
        // Opening the drawer dismisses the IME and ignores its stale inset, so the panel always
        // occupies its own fixed space instead of filling the keyboard's old area.
        assertTrue(surface.contains("keyboardController?.hide()"))
        assertTrue(surface.contains("focusManager.clearFocus(force = true)"))
        assertTrue(surface.contains("if (drawerOpen) WindowInsets.navigationBars"))
        // The list, not a painted rectangle, owns the bottom fade so the chat background shows through.
        assertTrue(chatApp.contains(".gradientBlur("))
        assertTrue(chatApp.contains("blurAtTopDp = if (blurEffectsEnabled) 8f else 0f"))
        assertTrue(chatApp.contains("fadeHeightDp = 40f"))
        assertTrue(chatApp.contains("bottomOverlayHeight = bottomBarHeight + 12.dp"))
        assertTrue(masks.contains("fun Modifier.verticalBottomOverlayFade("))
        assertTrue(masks.contains("fun bottomOverlayFadeStops("))
        assertTrue(masks.contains("CompositingStrategy.Offscreen"))
        assertTrue(masks.contains("blendMode = BlendMode.DstIn"))
        // Expand-mode geometry is gone; reintroducing it is a regression.
        assertFalse(surface.contains("isExpanded"))
        assertFalse(surface.contains("expandedGradientTopPaddingPx"))
        assertFalse(surface.contains("fillMaxHeight()"))
    }

    @Test
    fun `function drawer closes on outside tap and back, and frosts the chat behind it`() {
        val chatApp = mainSource("uk/jnna/chat/ui/chat/ChatApp.kt")
        val effects = mainSource("uk/jnna/chat/ui/chat/ChatFunctionDrawerEffects.kt")

        assertTrue(chatApp.contains(
            "FunctionDrawerDismissScrim(visible = composer.showFunctionDrawer)",
        ))
        assertTrue(chatApp.contains("Modifier.functionDrawerBackdrop()"))
        assertTrue(chatApp.contains(".then(drawerBackdrop)"))
        assertTrue(effects.contains("clickable(interactionSource = null"))
        // Outside-tap and Back both dismiss, but only while the drawer is up. The scrim is a
        // full-screen clickable layer: left in the tree while closed it is the topmost hit target,
        // so the top bar loses its taps and the message list loses its drags, and an ungated
        // BackHandler steals the system Back gesture from navigation.
        assertTrue(effects.contains("BackHandler(enabled = visible, onBack = onDismiss)"))
        assertFalse(effects.contains("BackHandler(onBack = onDismiss)"))
        assertTrue(effects.contains("Modifier.blur") || effects.contains("blur(18.dp"))
    }

    @Test
    fun `chat body consumes the keyboard inset in layout instead of correcting the scroll later`() {
        val chatApp = mainSource("uk/jnna/chat/ui/chat/ChatApp.kt")

        // The message list, scroll button and overlays share a box that shrinks with the IME, so
        // old messages stay above the keyboard without a per-frame scroll correction.
        assertTrue(chatApp.contains(".imePadding()"))
        assertTrue(chatApp.contains(".then(drawerBackdrop)"))
        assertFalse(chatApp.contains("IME_INSET_QUANTUM_DP"))
        assertFalse(chatApp.contains("imeBottomQuantized"))
    }

    @Test
    fun `local model mapping displays resolved options without saving unchanged slider selections`() {
        val bar = mainSource("uk/jnna/chat/ui/chat/bottombar/ChatBottomBar.kt")
        val overlay = mainSource("uk/jnna/chat/ui/chat/bottombar/ChatBottomBarOverlayHost.kt")
        val thinking = mainSource("uk/jnna/chat/ui/common/ThinkingControlPanel.kt")
        val tier = mainSource("uk/jnna/chat/ui/common/OpenAiServiceTierControlPanel.kt")

        assertTrue(bar.contains("thinkingCapabilityForSelectedModel(selectedModel, customProviders)"))
        assertTrue(bar.contains("val displayedThinking = ThinkingResolution.resolve("))
        assertTrue(bar.contains("thinkingBudgetEnabled = displayedThinkingBudgetEnabled"))
        assertTrue(bar.contains("thinkingBudgetTokens = displayedThinkingBudgetTokens"))
        assertTrue(bar.contains("openAiServiceTier = displayedServiceTier"))
        assertTrue(overlay.contains("availableEfforts = thinkingCapability.supportedEfforts"))
        assertTrue(overlay.contains("availableTiers = availableServiceTiers"))
        assertTrue(overlay.contains("OpenAiServiceTiers.ULTRAFAST in availableServiceTiers"))
        assertTrue(thinking.contains("if (effort != normalizedEffort) onLevelChange(effort)"))
        assertTrue(tier.contains("if (selectedTier != normalizedTier) onTierChange(selectedTier)"))
    }

    @Test
    fun `capability menu keeps service tier but no removed OpenAI Search item`() {
        val source = File(
            locateMainSourceRoot(),
            "uk/jnna/chat/ui/chat/bottombar/ComposerFunctionDrawer.kt",
        ).readText()
        val host = File(
            locateMainSourceRoot(),
            "uk/jnna/chat/ui/chat/ComposerDrawerHost.kt",
        ).readText()

        assertTrue(source.contains("serviceTierVisible: Boolean"))
        assertTrue(host.contains("serviceTierVisible = controls.openAiServiceTierState.available"))
        // OpenAI-hosted Search was removed with the built-in OpenAI provider; only the DeepSeek
        // server-side tool and the generic Web Search toggle remain.
        assertFalse(source.contains("openAiWebSearchAvailable && isModelValid"))
        assertFalse(source.contains("webSearchVisible"))
    }

    @Test
    fun `Low Context Mode disables only capability controls`() {
        val bar = mainSource("uk/jnna/chat/ui/chat/bottombar/ChatBottomBar.kt")
        val drawer = mainSource("uk/jnna/chat/ui/chat/bottombar/ComposerFunctionDrawer.kt")

        // The gate is derived once from the low-context flag and applied to the row's two toggles.
        assertTrue(bar.contains("val capabilityControlsEnabled = !lowContextModeEnabled"))
        assertEquals(2, bar.countOccurrences("enabled = capabilityControlsEnabled"))
        // The low-context switch itself lives in the drawer and is never gated by itself.
        assertTrue(drawer.contains("if (showLowContextMode)"))
        assertTrue(drawer.contains("R.string.low_context_mode"))
        assertTrue(drawer.contains("checked = lowContextModeEnabled"))
        assertTrue(drawer.contains("onToggle = onLowContextModeToggle"))
        assertTrue(drawer.contains("enabled = canCompact && !isCompacting"))
        assertTrue(drawer.contains("R.string.advanced_settings"))
        assertFalse(drawer.contains("enabled = capabilityControlsEnabled && !canCompact"))
    }

    @Test
    fun `System Prompt uses its canonical enabled state`() {
        val topBar = mainSource("uk/jnna/chat/ui/chat/ChatTopBar.kt")
        val chatApp = mainSource("uk/jnna/chat/ui/chat/ChatApp.kt")
        val systemPromptItem = topBar
            .substringAfter("Text(stringResource(R.string.system_prompt))")
            .substringBefore("Text(stringResource(R.string.conversation_fork_menu))")

        assertTrue(topBar.contains("systemPromptEnabled: Boolean = true"))
        assertTrue(systemPromptItem.contains("enabled = systemPromptEnabled"))
        assertTrue(chatApp.contains(
            "systemPromptEnabled = !conversationControls.lowContextModeEnabled"
        ))
    }
    @Test
    fun `System Prompt create action stays left and uses the default template`() {
        val host = mainSource("uk/jnna/chat/ui/components/SystemPromptPickerDialog.kt")
        val chat = mainSource("uk/jnna/chat/ui/chat/ChatDialogs.kt")
        val actions = host
            .substringAfter("internal fun SystemPromptPickerDialog(")
            .substringBefore("promptDraft?.let")
            .substringAfter("confirmButton = {")
        val create = actions.indexOf(
            "TextButton(onClick = { promptDraft = DefaultSystemPrompt.create().copy(title = \"\") })",
        )
        val flexible = actions.indexOf("Spacer(modifier = Modifier.weight(1f))")
        val cancel = actions.indexOf("Text(stringResource(R.string.cancel))")
        val fixed = actions.indexOf("Spacer(modifier = Modifier.width(8.dp))")
        val save = actions.indexOf("Text(stringResource(R.string.save))")
        assertTrue(create >= 0 && create < flexible && flexible < cancel)
        assertTrue(cancel < fixed && fixed < save)
        assertTrue(chat.contains("SystemPromptPickerDialog("))
        assertTrue(host.contains("isNew = true"))
        assertTrue(host.contains("addSystemPromptAndAwait("))
    }

    @Test
    fun `Top Bar and Bottom Bar share canonical context projection usage`() {
        val chatApp = mainSource("uk/jnna/chat/ui/chat/ChatApp.kt")
        val chatViewModel = mainSource("uk/jnna/chat/viewmodel/ChatViewModel.kt")
        val conversationUi = mainSource(
            "uk/jnna/chat/viewmodel/ConversationUiStateAssembler.kt",
        )

        // Three readers of the same projection: the top bar status line, the composer control row,
        // and the context breakdown dialog that replaced the drawer's token table.
        assertEquals(3, chatApp.countOccurrences("contextUsage.estimatedTokenCount"))
        assertTrue(chatApp.contains("totalTokens = contextUsage.estimatedTokenCount"))
        assertTrue(chatApp.contains(
            "contextEstimatedTokens = contextUsage.estimatedTokenCount"
        ))
        assertFalse(chatApp.contains("viewModel.totalTokens.collectAsState()"))
        assertFalse(chatViewModel.contains("conversationUi.totalTokens"))
        assertFalse(conversationUi.contains("val totalTokens: StateFlow<Int>"))
        assertFalse(conversationUi.contains("sumOf { it.tokenCount }"))
    }

    private fun mainSource(relativePath: String): String =
        File(locateMainSourceRoot(), relativePath).readText()

    private fun String.matchingBraceIndex(openBraceIndex: Int): Int {
        require(openBraceIndex >= 0) { "Opening brace was not found" }
        var depth = 0
        for (index in openBraceIndex until length) {
            when (this[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        error("Closing brace was not found")
    }

    private fun String.indexOfFirstNonWhitespace(startIndex: Int): Int {
        for (index in startIndex until length) {
            if (!this[index].isWhitespace()) return index
        }
        return length
    }

    private fun String.countOccurrences(token: String): Int {
        var count = 0
        var startIndex = 0
        while (true) {
            val matchIndex = indexOf(token, startIndex = startIndex)
            if (matchIndex < 0) return count
            count++
            startIndex = matchIndex + token.length
        }
    }

    private fun locateMainSourceRoot(): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            listOf(
                File(directory, "app/src/main/java"),
                File(directory, "src/main/java"),
            ).firstOrNull(File::isDirectory)?.let { return it }
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate the main Java source directory")
    }
}
