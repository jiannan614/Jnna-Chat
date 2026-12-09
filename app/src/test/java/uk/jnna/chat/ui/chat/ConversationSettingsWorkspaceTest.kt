package uk.jnna.chat.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.util.Constants

class ConversationSettingsWorkspaceTest {
    private val global = ConversationSettings(contextWindow = 32768, codeExecutionEnabled = false,
        googleSearchEnabled = true, thinkingEnabled = true, thinkingLevel = "medium", thinkingBudgetEnabled = false,
        thinkingBudgetTokens = 4096, openAiServiceTierEnabled = true, openAiServiceTier = "priority",
        webSearchEnabled = true, shellEnabled = false, lowContextModeEnabled = true)
    @Test
    fun pureProjectionPreservesOverridesProviderAvailabilityAndGlobalFeatureGates() {
        val override = ConversationSettings(thinkingEnabled = false, thinkingLevel = "high", thinkingBudgetTokens = 8192,
            webSearchEnabled = false, shellEnabled = true, openAiWebSearchEnabled = false, contextWindow = 65536)
        val openai = resolveEffectiveConversationControls("a", override, global, Constants.PROVIDER_OPENAI, true, emptyList())
        assertEquals("a", openai.settingsOwnerId)
        assertEquals(false, openai.thinkingEnabled)
        assertEquals("high", openai.thinkingLevel)
        assertEquals(8192, openai.thinkingBudgetTokens)
        assertEquals(true, openai.openAiWebSearchAvailable)
        assertEquals(false, openai.openAiWebSearchEnabled)
        assertEquals("fast", openai.openAiServiceTierState.tier)
        assertEquals(false, openai.webSearchEnabled)
        assertEquals(false, openai.shellEnabled)
        assertEquals(false, openai.showLowContextMode)
        assertEquals(65536, openai.contextWindow)
    }
    @Test
    fun generationParameterTransformNormalizesLegacyContextAndPreservesCurrentToolValues() {
        val current = ConversationSettings(thinkingEnabled = false, webSearchEnabled = true, maxTokens = 12345)
        val changed = current.withGenerationParameters(ConversationSettings(contextWindow = 20, maxTokens = 12345, thinkingEnabled = true))
        assertEquals(20480, changed.contextWindow)
        assertEquals(12345, changed.maxTokens)
        assertEquals(false, changed.thinkingEnabled)
        assertEquals(true, changed.webSearchEnabled)
        val reset = changed.withGenerationParameters(ConversationSettings())
        assertEquals(current.copy(maxTokens = null), reset)
    }
    @Test
    fun newChatOwnsSettingsWhilePreviousConversationIdRemainsDuringFade() {
        assertNull(
            conversationSettingsOwnerId(
                isNewChatMode = true,
                currentConversationId = "previous-conversation",
            ),
        )
    }

    @Test
    fun hostedSearchFallsBackToTheStickySwitchPositionForUnsetConversations() {
        val sticky = resolveEffectiveConversationControls(
            settingsOwnerId = null,
            conversationOverride = null,
            global = global,
            selectedProviderName = Constants.PROVIDER_DEEPSEEK,
            openAiResponsesApiEnabled = true,
            customProviders = emptyList(),
            selectedModel = "deepseek-flash",
            deepseekWebSearchDefault = true,
        )
        assertEquals(true, sticky.deepseekWebSearchEnabled)

        val explicitOff = resolveEffectiveConversationControls(
            settingsOwnerId = "a",
            conversationOverride = ConversationSettings(deepseekWebSearchEnabled = false),
            global = global,
            selectedProviderName = Constants.PROVIDER_DEEPSEEK,
            openAiResponsesApiEnabled = true,
            customProviders = emptyList(),
            selectedModel = "deepseek-flash",
            deepseekWebSearchDefault = true,
        )
        // A conversation that switched search off keeps its own answer.
        assertEquals(false, explicitOff.deepseekWebSearchEnabled)
    }

    @Test
    fun ordinaryConversationOwnsItsSettings() {
        assertEquals(
            "conversation",
            conversationSettingsOwnerId(
                isNewChatMode = false,
                currentConversationId = "conversation",
            ),
        )
    }

    // ── Hosted search switch: one capability table, asked with the request layer's inputs ──

    private val dashScope = "https://dashscope.aliyuncs.com/compatible-mode/v1"

    @Test
    fun qwenBrandModelsKeepTheSearchSwitchClickable() {
        // The switch used to be gated on `modelId.contains("flash")`, which greyed out every Qwen
        // model even though the request layer does send `enable_search` for them.
        listOf("qwen-plus", "qwen4-max", "qwen-turbo").forEach { model ->
            assertEquals(
                model,
                true,
                resolveDeepSeekWebSearchModelSupport(
                    providerName = Constants.PROVIDER_QWEN,
                    modelId = model,
                    baseUrl = dashScope,
                ),
            )
            assertEquals(
                model,
                true,
                resolveDeepSeekWebSearchAvailability(
                    providerName = Constants.PROVIDER_QWEN,
                    modelId = model,
                    baseUrl = dashScope,
                ),
            )
        }
    }

    @Test
    fun officialDeepSeekKeepsItsFlashOnlyGate() {
        // Behaviour of the untouched official branch: flash yes, pro no.
        assertEquals(
            true,
            resolveDeepSeekWebSearchModelSupport(
                providerName = Constants.PROVIDER_DEEPSEEK,
                modelId = "deepseek-v4-flash",
                baseUrl = "https://api.deepseek.com",
            ),
        )
        assertEquals(
            false,
            resolveDeepSeekWebSearchModelSupport(
                providerName = Constants.PROVIDER_DEEPSEEK,
                modelId = "deepseek-v4-pro",
                baseUrl = "https://api.deepseek.com",
            ),
        )
        // Still offered (visible, disabled) rather than hidden.
        assertEquals(
            true,
            resolveDeepSeekWebSearchAvailability(
                providerName = Constants.PROVIDER_DEEPSEEK,
                modelId = "deepseek-v4-pro",
                baseUrl = "https://api.deepseek.com",
            ),
        )
    }

    @Test
    fun theEndpointHostDecidesTheFlavorSoUiAndRequestCannotDiverge() {
        // A hand-added endpoint that points at DashScope but stores a `deepseek-…` model id is the
        // case that made the two layers disagree: the model name says DEEPSEEK, the host says
        // QWEN, and only the host is what the request actually goes through.
        assertEquals(
            VendorFlavor.QWEN,
            resolveSearchFlavor(
                providerName = "Relay",
                modelId = "relay:deepseek-v4.1-flash",
                baseUrl = dashScope,
            ),
        )
        assertEquals(
            VendorFlavor.QWEN,
            resolveSearchFlavor(
                providerName = "Relay",
                modelId = "relay:deepseek-v4.1-flash",
                customProviders = listOf(CustomProviderConfig(name = "Relay", vendorFlavor = VendorFlavor.QWEN)),
                baseUrl = dashScope,
            ),
        )
        // Without a base URL there is no host to prove identity, and resolution is host-only on
        // purpose (a relay may rename models to anything): the same selection falls back to
        // GENERIC, exactly as the request layer does when the endpoint has no stored URL.
        assertEquals(
            VendorFlavor.GENERIC,
            resolveSearchFlavor(providerName = "Relay", modelId = "relay:deepseek-v4.1-flash"),
        )
    }

    @Test
    fun persistedFlavorOutranksTheModelNameForTheClickabilityGate() {
        // A preset-created DeepSeek endpoint keeps its pinned flavor, so the Qwen rule for the
        // QWEN branch is used even though the model id carries `deepseek` and no `flash`.
        val pinnedQwen = listOf(CustomProviderConfig(name = "Relay", vendorFlavor = VendorFlavor.QWEN))
        assertEquals(
            VendorFlavor.QWEN,
            resolveSearchFlavor("Relay", "deepseek-v4.1-flash", pinnedQwen, baseUrl = null),
        )
    }
}
