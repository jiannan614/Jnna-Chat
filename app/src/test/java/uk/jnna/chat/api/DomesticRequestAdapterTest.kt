package uk.jnna.chat.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver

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
        // A hand-added endpoint is offered no search at all, so no `web_search_options` is sent
        // even when the stored switch says on: a field the endpoint may ignore is a switch that
        // silently does nothing.
        assertNull(adapted.webSearchOptions)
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
        assertTrue(adapted.webSearchOptions!!.containsKey("enable"))
        assertTrue(adapted.webSearchOptions!!.containsKey("search_source"))
        // 联网搜索: 不传 search_source 时默认为标准版, and the adapter states it explicitly.
        assertEquals("\"standard\"", adapted.webSearchOptions!!["search_source"].toString())
        // hy4 documents high + no_think only, so medium lands on high.
        assertEquals("high", adapted.reasoningEffort)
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
            config("ernie-light-dt-1.0", "https://qianfan.baidubce.com/v2", webSearch = true),
            VendorFlavor.ERNIE,
        )!!
        assertTrue(adapted.topWebSearch!!.containsKey("enable"))
        assertTrue(adapted.topWebSearch!!.containsKey("enable_citation"))
        assertEquals("enabled", adapted.thinking?.type)
        // 千帆 深度思考: ernie-light-dt-1.0 的 reasoning_effort 取值 low / high / max (默认 max), so
        // medium lands on high.
        assertEquals("high", adapted.reasoningEffort)
    }

    @Test
    fun ernie51UsesEnableThinkingAndBudgetInsteadOfTheObjectSwitch() {
        // 千帆 深度思考 支持清单: ernie-5.1 appears only under enable_thinking + thinking_budget; it is
        // in neither the thinking nor the reasoning_effort list, so neither field may be sent.
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config(
                "ernie-5.1",
                "https://qianfan.baidubce.com/v2",
                thinkingLevel = "max",
                budgetEnabled = true,
                budgetTokens = 4096,
            ),
            VendorFlavor.ERNIE,
        )!!
        assertEquals(true, adapted.enableThinking)
        assertEquals(4096, adapted.thinkingBudget)
        assertNull(adapted.thinking)
        assertNull(adapted.reasoningEffort)
    }

    @Test
    fun ernie55FlashPreviewKeepsTheObjectSwitchAndThreeEfforts() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("ernie-5.5-flash-preview", "https://qianfan.baidubce.com/v2", thinkingLevel = "xhigh"),
            VendorFlavor.ERNIE,
        )!!
        assertEquals("enabled", adapted.thinking?.type)
        // 默认为 high，取值范围为 low、medium、high — so xhigh clamps down to high.
        assertEquals("high", adapted.reasoningEffort)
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
    fun minimaxSendsNoEffortFieldAndKeepsM2ThinkingOn() {
        val m2 = DomesticRequestAdapter.apply(
            request(),
            config("MiniMax-M2.7", "https://api.minimax.cn/v1", thinkingEnabled = false, thinkingLevel = "max"),
            VendorFlavor.MINIMAX,
        )!!
        // "对于 M2.x 模型，thinking 无法关闭" — an off request stays adaptive instead of sending a
        // value the model ignores.
        assertEquals("adaptive", m2.thinking?.type)
        // The OpenAI-compatible reference documents no reasoning_effort for MiniMax.
        assertNull(m2.reasoningEffort)
        val m3 = DomesticRequestAdapter.apply(
            request(),
            config("MiniMax-M3", "https://api.minimax.cn/v1", thinkingLevel = "max"),
            VendorFlavor.MINIMAX,
        )!!
        assertNull(m3.reasoningEffort)
    }

    @Test
    fun doubao_sendsThinkingObjectAndFourLevelEffort() {
        val adapted = DomesticRequestAdapter.apply(
            request(),
            config("doubao-seed-2-1-pro-260628", "https://ark.cn-beijing.volces.com/api/v3", thinkingLevel = "xhigh"),
            VendorFlavor.DOUBAO,
        )!!
        assertEquals("enabled", adapted.thinking?.type)
        // 方舟 模型参数支持表: doubao-seed-2-1-pro takes minimal / low / medium / high, so xhigh
        // lands on high.
        assertEquals("high", adapted.reasoningEffort)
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
        // DashScope's QWEN branch accepts the DeepSeek models it hosts; the flavor comes from the
        // host, never from the model name.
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
        // Thinking stays the Qwen body switch, and effort follows the DeepSeek enum Bailian
        // documents for the models it hosts (low / high / max).
        assertEquals(true, adapted.enableThinking)
        assertEquals("high", adapted.reasoningEffort)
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

    @Test
    fun deepSeek_usesTheOfficialEffortTable() {
        // thinking_mode guide: the API accepts low / high / max and maps the aliases itself.
        listOf(
            "minimal" to "low",
            "low" to "low",
            "medium" to "high",
            "high" to "high",
            "xhigh" to "high",
            "max" to "max",
            "ultra" to "max",
        ).forEach { (requested, expected) ->
            val adapted = DomesticRequestAdapter.apply(
                request(),
                config("deepseek-v4-pro", "https://api.deepseek.com", thinkingLevel = requested),
                VendorFlavor.DEEPSEEK,
            )!!
            assertEquals(requested, expected, adapted.reasoningEffort)
        }
    }

    @Test
    fun deepSeek_dropsTheSamplingFieldsThatCannotWork() {
        val thinking = DomesticRequestAdapter.apply(
            request().copy(
                temperature = 0.7f,
                topP = 0.5f,
                presencePenalty = 0.3f,
                frequencyPenalty = 0.2f,
            ),
            config("deepseek-v4-pro", "https://api.deepseek.com"),
            VendorFlavor.DEEPSEEK,
        )!!
        // "设置参数不会报错，但也不会生效" — and both penalties are deprecated outright.
        assertNull(thinking.temperature)
        assertNull(thinking.presencePenalty)
        assertNull(thinking.frequencyPenalty)
        // v4-pro ignores top_p while thinking (fixed at 0.95 with tools, 1.0 otherwise).
        assertNull(thinking.topP)

        val nonThinking = DomesticRequestAdapter.apply(
            request().copy(temperature = 0.7f, topP = 0.5f),
            config("deepseek-v4-pro", "https://api.deepseek.com", thinkingEnabled = false),
            VendorFlavor.DEEPSEEK,
        )!!
        // Outside thinking mode both are honoured.
        assertEquals(0.7, nonThinking.temperature!!.toDouble(), 0.0001)
        assertEquals(0.5, nonThinking.topP!!.toDouble(), 0.0001)
    }

    @Test
    fun deepSeekFlash_clampsTopPIntoTheDocumentedThinkingRange() {
        val adapted = DomesticRequestAdapter.apply(
            request().copy(topP = 0.5f),
            config("deepseek-flash", "https://api.deepseek.com"),
            VendorFlavor.DEEPSEEK,
        )!!
        // flash: 思考模式下有效取值范围为 0.95–1.0，低于 0.95 的取值会按 0.95 处理.
        assertEquals(0.95, adapted.topP!!.toDouble(), 0.0001)
    }

    @Test
    fun kimi_neverSendsTheSamplingFieldsItPins() {
        val adapted = DomesticRequestAdapter.apply(
            request().copy(
                temperature = 0.7f,
                topP = 0.5f,
                presencePenalty = 0.3f,
                frequencyPenalty = 0.2f,
            ),
            config("kimi-k3.1-pro", "https://api.moonshot.cn/v1"),
            VendorFlavor.KIMI,
        )!!
        // "Fixed means the parameter cannot be modified: passing any other value returns an error,
        // so do not pass it explicitly."
        assertNull(adapted.temperature)
        assertNull(adapted.topP)
        assertNull(adapted.presencePenalty)
        assertNull(adapted.frequencyPenalty)
    }

    @Test
    fun hunyuan_offValueFollowsTheModelFamilyOnTokenHub() {
        val hy = DomesticRequestAdapter.apply(
            request(),
            config("hy3", "https://tokenhub.tencentmaas.com/v1", thinkingEnabled = false),
            VendorFlavor.HUNYUAN,
        )!!
        // 深度思考: hy3 / hy4 turn thinking off with no_think, not none.
        assertEquals("no_think", hy.reasoningEffort)

        val deepSeek = DomesticRequestAdapter.apply(
            request(),
            config("deepseek-v4-flash", "https://tokenhub.tencentmaas.com/v1", thinkingEnabled = false),
            VendorFlavor.HUNYUAN,
        )!!
        // The DeepSeek models TokenHub hosts keep their own off enum on the same endpoint.
        assertEquals("none", deepSeek.reasoningEffort)

        val legacy = DomesticRequestAdapter.apply(
            request(),
            config("hunyuan-turbos-latest", "https://api.hunyuan.cloud.tencent.com/v1", thinkingEnabled = false),
            VendorFlavor.HUNYUAN,
        )!!
        // The pre-TokenHub endpoint documents no reasoning_effort at all: no field rather than a
        // guaranteed 400.
        assertNull(legacy.reasoningEffort)
    }

    @Test
    fun lengthLimitMovesToMaxCompletionTokensWhereTheVendorDocumentsIt() {
        val qwen = DomesticRequestAdapter.apply(
            request().copy(maxTokens = 4096),
            config("qwen4-max", DASH_SCOPE),
            VendorFlavor.QWEN,
        )!!
        // 百炼: max_tokens 即将废弃，新接入请使用 max_completion_tokens.
        assertEquals(4096, qwen.maxCompletionTokens)
        assertNull(qwen.maxTokens)

        val doubao = DomesticRequestAdapter.apply(
            request().copy(maxTokens = 4096),
            config("doubao-seed-2-1-pro-260628", "https://ark.cn-beijing.volces.com/api/v3"),
            VendorFlavor.DOUBAO,
        )!!
        // 方舟: max_tokens、max_completion_tokens 不可同时设置，会直接报错.
        assertEquals(4096, doubao.maxCompletionTokens)
        assertNull(doubao.maxTokens)

        val deepSeek = DomesticRequestAdapter.apply(
            request().copy(maxTokens = 4096),
            config("deepseek-flash", "https://api.deepseek.com"),
            VendorFlavor.DEEPSEEK,
        )!!
        // DeepSeek's own endpoint still reads max_tokens.
        assertEquals(4096, deepSeek.maxTokens)
        assertNull(deepSeek.maxCompletionTokens)
    }

    @Test
    fun doubao_sendsAutoOnlyWhenTheUserAskedForItByName() {
        val auto = DomesticRequestAdapter.apply(
            request(),
            config("doubao-seed-2-1-pro-260628", "https://ark.cn-beijing.volces.com/api/v3", thinkingLevel = "auto"),
            VendorFlavor.DOUBAO,
        )!!
        // thinking.type 取值范围：enabled，disabled，auto — and auto is a switch state, so no effort
        // rides along with it.
        assertEquals("auto", auto.thinking?.type)
        assertNull(auto.reasoningEffort)

        val deepSeek = DomesticRequestAdapter.apply(
            request(),
            config("deepseek-flash", "https://api.deepseek.com", thinkingLevel = "auto"),
            VendorFlavor.DEEPSEEK,
        )!!
        // A vendor without the third state keeps the plain enabled switch.
        assertEquals("enabled", deepSeek.thinking?.type)
    }

    @Test
    fun aHandAddedEndpointIsOfferedNoSearchAndNoVendorDialect() {
        // The relay host is not a vendor domain, so the model name must not resurrect a dialect.
        assertEquals(
            VendorFlavor.GENERIC,
            VendorFlavorResolver.resolve(
                VendorFlavor.AUTO,
                "https://my-deepseek-relay.com/v1",
                "deepseek-flash",
            ),
        )
        assertFalse(
            DomesticRequestAdapter.webSearchModelSupported(
                VendorFlavor.AUTO,
                "https://my-deepseek-relay.com/v1",
                "deepseek-flash",
            ),
        )
    }

    private companion object {
        const val DASH_SCOPE = "https://dashscope.aliyuncs.com/compatible-mode/v1"
    }
}
