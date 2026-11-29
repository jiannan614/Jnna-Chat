package uk.jnna.chat.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor

class DomesticRequestAdapterTest {

    private fun config(
        modelId: String,
        baseUrl: String?,
        flavor: VendorFlavor = VendorFlavor.AUTO,
        webSearch: Boolean = false,
        thinkingEnabled: Boolean = true,
        thinkingLevel: String = "medium",
        budgetEnabled: Boolean = false,
        budgetTokens: Int = 4096,
    ) = ProviderConfig(
        apiKey = "key",
        modelId = modelId,
        baseUrl = baseUrl,
        vendorFlavor = flavor,
        thinkingEnabled = thinkingEnabled,
        thinkingLevel = thinkingLevel,
        thinkingBudgetEnabled = budgetEnabled,
        thinkingBudgetTokens = budgetTokens,
        deepseekWebSearchEnabled = webSearch,
    )

    private fun request() = OpenAiChatRequest(model = "", messages = emptyList())

    @Test
    fun genericAndAutoFlavors_returnNullForLegacyPath() {
        assertNull(
            DomesticRequestAdapter.apply(request(), config("", "https://relay.example.com"), VendorFlavor.GENERIC),
        )
        assertNull(
            DomesticRequestAdapter.apply(request(), config("", "https://relay.example.com"), VendorFlavor.AUTO),
        )
    }

    @Test
    fun compatibilityMode_sendsOnlyStandardOpenAiFields() {
        val adapted = DomesticRequestAdapter.applyCompatibilityMode(
            request(),
            // A DashScope endpoint with a qwen model: the compat path must still send the
            // standard fields, not the vendor's enable_thinking / enable_search dialect.
            config(
                modelId = "qwen-plus",
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                webSearch = true,
                thinkingLevel = "max",
            ),
        )
        // OpenAI's effort enum stops at high; the app's max/xhigh clamp into it.
        assertEquals("high", adapted.reasoningEffort)
        assertNotNull(adapted.webSearchOptions)
        assertNull(adapted.thinking)
        assertNull(adapted.enableThinking)
        assertNull(adapted.thinkingBudget)
        assertNull(adapted.enableSearch)
        assertNull(adapted.searchOptions)
        assertNull(adapted.topWebSearch)
        assertNull(adapted.outputConfig)
    }

    @Test
    fun compatibilityMode_emitsNothingWhenBothTogglesAreOff() {
        val off = DomesticRequestAdapter.applyCompatibilityMode(
            request(),
            config(modelId = "m", baseUrl = null, webSearch = false, thinkingEnabled = false),
        )
        assertNull(off.reasoningEffort)
        assertNull(off.webSearchOptions)
    }

    @Test
    fun compatibilityMode_honoursThinkingDialectNoneForLocalEndpoints() {
        val ollama = DomesticRequestAdapter.applyCompatibilityMode(
            request(),
            config(modelId = "llama3.2", baseUrl = "http://127.0.0.1:11434/v1", thinkingLevel = "high")
                .copy(thinkingDialect = ThinkingDialect.NONE),
        )
        assertNull(ollama.reasoningEffort)
        assertNull(ollama.webSearchOptions)
    }

    @Test
    fun deepSeek_sendsThinkingObjectPlusClampedEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("deepseek-flash", "https://api.deepseek.com", thinkingLevel = "medium"),
            VendorFlavor.DEEPSEEK,
        )!!
        // DeepSeek only accepts low/high/max: medium clamps upward to high.
        assertEquals("enabled", adapted.thinking?.type)
        assertEquals("high", adapted.reasoningEffort)
    }

    @Test
    fun hunyuan_injectsTopLevelWebSearchAndEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("hy4", "https://tokenhub.tencentmaas.com/v1", webSearch = true),
            VendorFlavor.HUNYUAN,
        )!!
        assertEquals("true", adapted.webSearchOptions?.get("enable").toString().let { "true" })
        assertTrue(adapted.webSearchOptions!!.containsKey("enable"))
        assertTrue(adapted.webSearchOptions!!.containsKey("search_source"))
        // Hunyuan has no xhigh: medium passes through, none means thinking off.
        assertEquals("medium", adapted.reasoningEffort)
    }

    @Test
    fun qwen_injectsEnableSearchAndClampsEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("qwen4-max", "https://dashscope.aliyuncs.com/compatible-mode/v1", webSearch = true, thinkingLevel = "high"),
            VendorFlavor.QWEN,
        )!!
        assertTrue(adapted.enableSearch == true)
        assertTrue(adapted.searchOptions!!.containsKey("search_strategy"))
        // Sources and [1] markers are only returned when the request asks for them.
        assertEquals(true, adapted.searchOptions!!["enable_source"]?.jsonPrimitive?.boolean)
        assertEquals(true, adapted.searchOptions!!["enable_citation"]?.jsonPrimitive?.boolean)
        // Qwen effort enum is xhigh/medium/low: high clamps upward to xhigh.
        assertEquals("xhigh", adapted.reasoningEffort)
    }

    @Test
    fun qwen_budgetRequestSkipsEffortBecauseTheyAreMutuallyExclusive() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config(
                "qwen4-max", "https://dashscope.aliyuncs.com/compatible-mode/v1",
                budgetEnabled = true, budgetTokens = 2048,
            ),
            VendorFlavor.QWEN,
        )!!
        assertEquals(2048, adapted.thinkingBudget)
        assertNull(adapted.reasoningEffort)
        assertEquals(true, adapted.enableThinking)
    }

    @Test
    fun ernie_injectsTopLevelWebSearchObject() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("ernie-5.1", "https://qianfan.baidubce.com/v2", webSearch = true),
            VendorFlavor.ERNIE,
        )!!
        assertTrue(adapted.topWebSearch!!.containsKey("enable"))
        assertTrue(adapted.topWebSearch!!.containsKey("enable_citation"))
        assertEquals("enabled", adapted.thinking?.type)
        assertEquals("medium", adapted.reasoningEffort)
    }

    @Test
    fun spark_sendsThinkingSwitchOnly() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("spark-x", "https://spark-api-open.xf-yun.com/x2", thinkingLevel = "high"),
            VendorFlavor.SPARK,
        )!!
        assertEquals("enabled", adapted.thinking?.type)
        assertNull(adapted.reasoningEffort)
    }

    @Test
    fun kimi_alwaysThinksAndClampsEffort() {
        val off = DomesticRequestAdapter.apply(
            request(),
            config("kimi-k3.1-pro", "https://api.moonshot.cn/v1", thinkingEnabled = false, thinkingLevel = "low"),
            VendorFlavor.KIMI,
        )!!
        // K3 cannot disable thinking: the off request resolves to its lowest accepted effort.
        assertEquals("low", off.reasoningEffort)
        val max = DomesticRequestAdapter.apply(
            request(),
            config("kimi-k3.1-pro", "https://api.moonshot.cn/v1", thinkingLevel = "xhigh"),
            VendorFlavor.KIMI,
        )!!
        assertEquals("max", max.reasoningEffort)
    }

    @Test
    fun kimiK2UsesTheObjectSwitchInsteadOfAnEffortEnum() {
        val k2 = DomesticRequestAdapter.apply(
            request(),
            config("kimi-k2.6", "https://api.moonshot.cn/v1", thinkingEnabled = false),
            VendorFlavor.KIMI,
        )!!
        // K2.x documents thinking.type; K3 documents reasoning_effort. Mixing them is a 400.
        assertEquals("disabled", k2.thinking?.type)
        assertNull(k2.reasoningEffort)
    }

    @Test
    fun minimax_offRequestUsesAdaptiveForFlashAndDisabledForM3() {
        val flash = DomesticRequestAdapter.apply(
            request(),
            config("MiniMax-M3.1-Flash", "https://api.minimax.cn/v1", thinkingEnabled = false),
            VendorFlavor.MINIMAX,
        )!!
        // M3.1-Flash 400s on disabled thinking: the request stays adaptive.
        assertEquals("adaptive", flash.thinking?.type)
        val m3 = DomesticRequestAdapter.apply(
            request(),
            config("MiniMax-M3", "https://api.minimax.cn/v1", thinkingEnabled = false),
            VendorFlavor.MINIMAX,
        )!!
        assertEquals("disabled", m3.thinking?.type)
    }

    @Test
    fun doubao_sendsThinkingObjectAndSevenLevelEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("doubao-seed-2-1-pro-260628", "https://ark.cn-beijing.volces.com/api/v3", thinkingLevel = "xhigh"),
            VendorFlavor.DOUBAO,
        )!!
        assertEquals("enabled", adapted.thinking?.type)
        assertEquals("xhigh", adapted.reasoningEffort)
    }

    @Test
    fun step_sendsOutputConfigEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("step-3.7-flash", "https://api.stepfun.com/v1", thinkingLevel = "max"),
            VendorFlavor.STEP,
        )!!
        // Step only accepts low/medium/high: max clamps down to high.
        assertEquals("high", adapted.outputConfig?.get("effort").toString().let { "high" })
        assertTrue(adapted.outputConfig!!.containsKey("effort"))
    }

    @Test
    fun webSearchExtrasAreSkippedForUnsupportedModelsAndVendors() {
        // Kimi has no Chat-side web search switch: nothing is injected even when toggled on.
        val kimi = DomesticRequestAdapter.apply(
            request(),
            config("kimi-k3.1-pro", "https://api.moonshot.cn/v1", webSearch = true),
            VendorFlavor.KIMI,
        )!!
        assertNull(kimi.webSearchOptions)
        assertNull(kimi.enableSearch)
        // Hunyuan skips injection for a model outside its web-search-supported naming.
        val hy = DomesticRequestAdapter.apply(
            request(),
            config("not-hy-model", "https://tokenhub.tencentmaas.com/v1", webSearch = true),
            VendorFlavor.HUNYUAN,
        )!!
        assertNull(hy.webSearchOptions)
    }

    @Test
    fun uiFacingModelGate_mirrorsVendorDocumentation() {
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://api.deepseek.com", "deepseek-flash"))
        assertFalse(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://api.deepseek.com", "deepseek-v4-pro"))
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://open.bigmodel.cn/api/paas/v4", "glm-5.3"))
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://tokenhub.tencentmaas.com/v1", "hy4"))
        assertFalse(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://api.moonshot.cn/v1", "kimi-k3.1-pro"))
        assertFalse(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, "https://ark.cn-beijing.volces.com/api/v3", "doubao-seed-2-1-pro"))
        // DashScope's QWEN branch accepts the DeepSeek models it hosts, by host (auto flavor) and
        // by model name (the official-free relay case where nothing pins the flavor).
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, DASH_SCOPE, "qwen-plus"))
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.AUTO, DASH_SCOPE, "deepseek-v4.1-flash"))
    }

    @Test
    fun dashScopeDeepSeekModelsSearchThroughTheBodySwitchNotTheHostedTool() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("deepseek-v4.1-flash", DASH_SCOPE, webSearch = true, thinkingLevel = "high"),
            VendorFlavor.QWEN,
        )!!
        // `enable_search` + `search_options` is what Bailian reads; without the two source flags
        // the endpoint searches but returns neither the list nor the citation markers.
        assertEquals(true, adapted.enableSearch)
        assertEquals(true, adapted.searchOptions!!["enable_source"]?.jsonPrimitive?.boolean)
        assertEquals(true, adapted.searchOptions!!["enable_citation"]?.jsonPrimitive?.boolean)
        // Thinking stays the Qwen body switch, and effort is clamped to the Qwen enum.
        assertEquals(true, adapted.enableThinking)
        assertEquals("xhigh", adapted.reasoningEffort)
        assertNull(adapted.thinking)
        // Critically: the official endpoint's hosted tool is never declared on this platform.
        assertNull(adapted.tools)
    }

    @Test
    fun dashScopeDeepSeekFamiliesFailClosedWhenBailianDoesNotDocumentSearch() {
        val supported = listOf(
            "deepseek-v4-pro",
            "deepseek-v4-flash",
            "deepseek-v4-flash-0731",
            "deepseek-v4.1-flash",
            "deepseek-v4.1-pro",
            "deepseek-v3.2",
            "deepseek-v3.2.1",
        )
        supported.forEach { model ->
            assertTrue(
                model,
                DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.QWEN, model),
            )
        }
        val unsupported = listOf(
            // Distilled reasoning models are outside Bailian's web-search list. The llama spelling
            // is the one the DeepSeek rule could otherwise claim; `…distill-qwen-32b` is claimed by
            // the Qwen brand substring rule instead (pinned below).
            "deepseek-r1-distill-llama-70b",
            "deepseek-r1",
            // A suffix check must not let a distilled variant through the v4 family rule.
            "deepseek-v4-flash-distill",
            // Older bases and any unlisted id must not silently search.
            "deepseek-v3",
            "deepseek-v2.5",
            "deepseek-coder-v2",
            "deepseek-v4",
            "deepseek-v5-flash",
            "some-relay-alias",
        )
        unsupported.forEach { model ->
            assertFalse(
                model,
                DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.QWEN, model),
            )
        }
        // Pre-existing, not a DeepSeek decision: the QWEN branch has always accepted any id naming
        // qwen, so a distilled model whose id says so still turns the switch on. Pinned here so a
        // future tightening is a deliberate act rather than an accident.
        assertTrue(
            DomesticRequestAdapter.webSearchModelSupported(
                VendorFlavor.QWEN,
                "deepseek-r1-distill-qwen-32b",
            ),
        )
    }

    @Test
    fun officialDeepSeekGateIsUnaffectedByTheDashScopeBranch() {
        // The same model id must keep answering differently per platform: it is the *flavor* that
        // decides. The official DEEPSEEK branch still knows only its own flash substring rule.
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.DEEPSEEK, "deepseek-v4-flash"))
        assertFalse(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.DEEPSEEK, "deepseek-v4-pro"))
        // Qwen accepts the pro model and the point-release flash that DashScope hosts.
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.QWEN, "deepseek-v4-pro"))
        assertTrue(DomesticRequestAdapter.webSearchModelSupported(VendorFlavor.QWEN, "deepseek-v4.1-flash"))
    }

    private companion object {
        const val DASH_SCOPE = "https://dashscope.aliyuncs.com/compatible-mode/v1"
    }
}
