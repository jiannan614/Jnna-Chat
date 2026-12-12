package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.VendorRequestAdapter
import uk.jnna.chat.api.OpenAiChatRequest
import uk.jnna.chat.api.ProviderConfig

/**
 * Contract for the three protocol-native dialect entries.
 *
 * Every assertion here is about what reaches the **Chat Completions** body. Search for these vendors
 * lives on the Responses transport, which `ResponsesBodyBuilder` builds; the Chat path must therefore
 * carry no search field at all, which is what keeps the Chat-side switch hidden.
 */
class VendorDialectTableProtocolTest {

    private fun request(maxTokens: Int? = null) =
        OpenAiChatRequest(model = "", messages = emptyList(), maxTokens = maxTokens)

    private fun config(
        modelId: String,
        baseUrl: String,
        flavor: VendorFlavor,
        thinkingEnabled: Boolean = true,
        thinkingLevel: String = "high",
        webSearch: Boolean = false,
        budgetEnabled: Boolean = false,
    ) = ProviderConfig(
        apiKey = "key",
        modelId = modelId,
        baseUrl = baseUrl,
        vendorFlavor = flavor,
        thinkingEnabled = thinkingEnabled,
        thinkingLevel = thinkingLevel,
        thinkingBudgetEnabled = budgetEnabled,
        thinkingBudgetTokens = 4096,
        deepseekWebSearchEnabled = webSearch,
    )

    private fun apply(
        modelId: String,
        baseUrl: String,
        flavor: VendorFlavor,
        thinkingEnabled: Boolean = true,
        thinkingLevel: String = "high",
        webSearch: Boolean = false,
        budgetEnabled: Boolean = false,
        maxTokens: Int? = null,
    ) = VendorRequestAdapter.apply(
        request(maxTokens),
        config(modelId, baseUrl, flavor, thinkingEnabled, thinkingLevel, webSearch, budgetEnabled),
        flavor,
    )!!

    // ── OpenAI ───────────────────────────────────────────────────────────────

    @Test
    fun `openai has a dialect entry and a four-level effort enum`() {
        assertNotNull(VendorDialectTable.of(VendorFlavor.OPENAI))
        val capability = VendorFlavor.OPENAI.thinkingCapability("gpt-6.2-astra")
        assertEquals(listOf("minimal", "low", "medium", "high"), capability.supportedEfforts)
        // No documented off value and no budget field: the UI must withhold both controls.
        assertFalse(capability.canDisableThinking)
        assertFalse(capability.supportsThinkingBudget)
        assertFalse(capability.supportsEffortWithBudget)
    }

    @Test
    fun `openai sends the effort verbatim and never a switch or budget`() {
        val adapted = apply("gpt-6.2-astra", "https://api.openai.com/v1", VendorFlavor.OPENAI)
        assertEquals("high", adapted.reasoningEffort)
        assertNull(adapted.thinking)
        assertNull(adapted.enableThinking)
        assertNull(adapted.thinkingBudget)
        // Even with a budget requested, the endpoint documents none: nothing may be invented.
        val withBudget = apply(
            "gpt-6.2-astra",
            "https://api.openai.com/v1",
            VendorFlavor.OPENAI,
            budgetEnabled = true,
        )
        assertNull(withBudget.thinkingBudget)
    }

    @Test
    fun `openai off request never invents an off value`() {
        // The capability forbids disabling thinking, so the request lands on the lowest accepted
        // effort instead of an invented "none"/"off" string that OpenAI would reject.
        val adapted = apply(
            "gpt-6.2-astra",
            "https://api.openai.com/v1",
            VendorFlavor.OPENAI,
            thinkingEnabled = false,
            thinkingLevel = "high",
        )
        assertEquals("minimal", adapted.reasoningEffort)
    }

    @Test
    fun `openai length limit moves to max_completion_tokens`() {
        val adapted = apply(
            "gpt-6.2-astra",
            "https://api.openai.com/v1",
            VendorFlavor.OPENAI,
            maxTokens = 1024,
        )
        assertEquals(1024, adapted.maxCompletionTokens)
        assertNull("only one length field may be emitted", adapted.maxTokens)
    }

    @Test
    fun `openai search is Responses-only so the chat body carries no search field`() {
        val adapted = apply(
            "gpt-6.2-astra",
            "https://api.openai.com/v1",
            VendorFlavor.OPENAI,
            webSearch = true,
        )
        assertNull(adapted.webSearchOptions)
        assertNull(adapted.enableSearch)
        assertNull(adapted.topWebSearch)
        // The transport says so, and both the Chat switch and the Responses tool follow it.
        assertEquals(WebSearchTransport.RESPONSES_API, VendorFlavor.OPENAI.webSearchTransport)
        assertFalse(VendorFlavor.OPENAI.supportsChatWebSearch)
        assertTrue(VendorFlavor.OPENAI.supportsResponsesWebSearch)
    }

    // ── xAI / Grok ───────────────────────────────────────────────────────────

    @Test
    fun `xai offers the two documented efforts and no budget`() {
        assertNotNull(VendorDialectTable.of(VendorFlavor.XAI))
        val capability = VendorFlavor.XAI.thinkingCapability("grok-4.7")
        assertEquals(listOf("low", "high"), capability.supportedEfforts)
        assertFalse(capability.canDisableThinking)
        assertFalse(capability.supportsThinkingBudget)
    }

    @Test
    fun `xai sends low and high through unchanged`() {
        listOf("low", "high").forEach { level ->
            val adapted = apply("grok-4.7", "https://api.x.ai/v1", VendorFlavor.XAI, thinkingLevel = level)
            assertEquals(level, adapted.reasoningEffort)
        }
        // An effort outside the documented enum clamps to the nearest accepted one, never to a value
        // the endpoint may reject.
        val clamped = apply("grok-4.7", "https://api.x.ai/v1", VendorFlavor.XAI, thinkingLevel = "medium")
        assertTrue(clamped.reasoningEffort in listOf("low", "high"))
    }

    @Test
    fun `xai keeps the legacy length field and sends no retired search object`() {
        val adapted = apply(
            "grok-4.7",
            "https://api.x.ai/v1",
            VendorFlavor.XAI,
            webSearch = true,
            maxTokens = 512,
        )
        assertEquals(512, adapted.maxTokens)
        assertNull(adapted.maxCompletionTokens)
        // Live Search `search_parameters` is retired: it must not appear in any form.
        assertNull(adapted.webSearchOptions)
        assertNull(adapted.searchOptions)
        assertNull(adapted.topWebSearch)
        assertTrue(VendorFlavor.XAI.supportsResponsesWebSearch)
    }

    // ── Xiaomi MiMo ──────────────────────────────────────────────────────────

    @Test
    fun `mimo turns thinking off with the documented none value`() {
        assertNotNull(VendorDialectTable.of(VendorFlavor.MIMO))
        val capability = VendorFlavor.MIMO.thinkingCapability("mimo-v2.6-pro")
        assertTrue(capability.canDisableThinking)
        assertEquals(listOf("low"), capability.supportedEfforts)
        assertFalse(capability.supportsThinkingBudget)

        val off = apply(
            "mimo-v2.6-pro",
            "https://api.xiaomimimo.com/v1",
            VendorFlavor.MIMO,
            thinkingEnabled = false,
        )
        assertEquals("none", off.reasoningEffort)
        val on = apply("mimo-v2.6-pro", "https://api.xiaomimimo.com/v1", VendorFlavor.MIMO)
        assertEquals("low", on.reasoningEffort)
    }

    @Test
    fun `mimo length limit moves to max_completion_tokens`() {
        val adapted = apply(
            "mimo-v2.6-pro",
            "https://api.xiaomimimo.com/v1",
            VendorFlavor.MIMO,
            maxTokens = 1024,
        )
        assertEquals(1024, adapted.maxCompletionTokens)
        assertNull(adapted.maxTokens)
    }

    @Test
    fun `mimo search fails closed`() {
        // The field shape is unverified, so no transport, no Chat field, no Responses tool and no
        // composer switch — a control that silently does nothing is worse than no control.
        assertEquals(WebSearchTransport.NONE, VendorFlavor.MIMO.webSearchTransport)
        assertFalse(VendorFlavor.MIMO.supportsChatWebSearch)
        assertFalse(VendorFlavor.MIMO.supportsResponsesWebSearch)
        val adapted = apply(
            "mimo-v2.6-pro",
            "https://api.xiaomimimo.com/v1",
            VendorFlavor.MIMO,
            webSearch = true,
        )
        assertNull(adapted.webSearchOptions)
        assertNull(adapted.enableSearch)
        assertNull(adapted.topWebSearch)
    }

    // ── The rest of the table is untouched ───────────────────────────────────

    @Test
    fun `the new flavors do not change any domestic entry`() {
        listOf(
            VendorFlavor.DEEPSEEK,
            VendorFlavor.HUNYUAN,
            VendorFlavor.QWEN,
            VendorFlavor.DOUBAO,
            VendorFlavor.KIMI,
            VendorFlavor.GLM,
            VendorFlavor.ERNIE,
            VendorFlavor.SPARK,
            VendorFlavor.MINIMAX,
            VendorFlavor.STEP,
        ).forEach { flavor ->
            assertNotNull("$flavor lost its dialect", VendorDialectTable.of(flavor))
        }
        // AUTO / GENERIC still have none: the caller keeps the compatibility path.
        assertNull(VendorDialectTable.of(VendorFlavor.AUTO))
        assertNull(VendorDialectTable.of(VendorFlavor.GENERIC))
    }

    @Test
    fun `flavors without a dialect keep the OpenAI-native responses search`() {
        // The built-in OpenAI provider and hand-added relays resolve to GENERIC: nothing is known
        // about them, so the native switch must not be silenced by the fail-closed rule.
        assertTrue(VendorFlavor.GENERIC.supportsResponsesWebSearch)
        assertTrue(VendorFlavor.AUTO.supportsResponsesWebSearch)
    }
}
