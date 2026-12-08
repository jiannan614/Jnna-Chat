package uk.jnna.chat.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorFlavorTest {

    @Test
    fun infer_pinsVendorByEndpointHost() {
        listOf(
            "https://api.deepseek.com" to VendorFlavor.DEEPSEEK,
            "https://tokenhub.tencentmaas.com/v1" to VendorFlavor.HUNYUAN,
            "https://api.hunyuan.cloud.tencent.com/v1" to VendorFlavor.HUNYUAN,
            "https://dashscope.aliyuncs.com/compatible-mode/v1" to VendorFlavor.QWEN,
            "https://ark.cn-beijing.volces.com/api/v3" to VendorFlavor.DOUBAO,
            "https://api.moonshot.cn/v1" to VendorFlavor.KIMI,
            "https://open.bigmodel.cn/api/paas/v4" to VendorFlavor.GLM,
            "https://qianfan.baidubce.com/v2" to VendorFlavor.ERNIE,
            "https://spark-api-open.xf-yun.com/x2" to VendorFlavor.SPARK,
            "https://api.minimax.cn/v1" to VendorFlavor.MINIMAX,
            "https://api.stepfun.com/v1" to VendorFlavor.STEP,
            "https://api.siliconflow.cn/v1" to VendorFlavor.SILICONFLOW,
        ).forEach { (url, expected) ->
            assertEquals("host $url", expected, VendorFlavorResolver.infer(url, ""))
        }
    }

    @Test
    fun infer_acceptsRegionalAndSchemelessOfficialHosts() {
        // One vendor, several regions: a fixed domain list would drop these into GENERIC.
        assertEquals(
            VendorFlavor.DOUBAO,
            VendorFlavorResolver.infer("https://ark.cn-shanghai.volces.com/api/v3", "anything"),
        )
        assertEquals(
            VendorFlavor.QWEN,
            VendorFlavorResolver.infer("https://dashscope-us.aliyuncs.com/compatible-mode/v1", "anything"),
        )
        assertEquals(
            VendorFlavor.QWEN,
            VendorFlavorResolver.infer("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", "anything"),
        )
        // A base URL typed without a scheme still resolves.
        assertEquals(VendorFlavor.DEEPSEEK, VendorFlavorResolver.infer("api.deepseek.com", "anything"))
    }

    @Test
    fun infer_neverGuessesFromTheModelNameOnAnUnknownHost() {
        // A relay may rename models and may not implement a vendor's private fields, so the model
        // name alone must never select a dialect.
        listOf(
            "deepseek-flash",
            "qwen4-max",
            "glm-5.3",
            "hy4",
            "doubao-seed-2-1-pro",
            "kimi-k3.1-pro",
            "llama-3.3-70b",
        ).forEach { model ->
            assertEquals(model, VendorFlavor.GENERIC, VendorFlavorResolver.infer("https://relay.example.com", model))
        }
        // A vendor name inside a relay's own domain is not proof of identity either.
        assertEquals(
            VendorFlavor.GENERIC,
            VendorFlavorResolver.infer("https://my-deepseek-relay.com/v1", "deepseek-flash"),
        )
        assertEquals(
            VendorFlavor.GENERIC,
            VendorFlavorResolver.infer("https://qwen.example.com/v1", "qwen4-max"),
        )
    }

    @Test
    fun explicitFlavorWinsOverInference() {
        assertEquals(
            VendorFlavor.QWEN,
            VendorFlavorResolver.resolve(VendorFlavor.QWEN, "https://api.deepseek.com", "deepseek-flash"),
        )
        assertEquals(
            VendorFlavor.DEEPSEEK,
            VendorFlavorResolver.resolve(VendorFlavor.AUTO, "https://api.deepseek.com", "deepseek-flash"),
        )
    }

    @Test
    fun capabilities_matchVendorDocumentedEffortEnums() {
        assertEquals(listOf("low", "high", "max"), VendorFlavor.DEEPSEEK.thinkingCapability("").supportedEfforts)
        // TokenHub: hy4 is high / no_think, hy3 is low / high / no_think, and the pre-TokenHub
        // hunyuan-* ids document no reasoning_effort at all.
        assertEquals(listOf("high"), VendorFlavor.HUNYUAN.thinkingCapability("hy4-flash").supportedEfforts)
        assertEquals(listOf("low", "high"), VendorFlavor.HUNYUAN.thinkingCapability("hy3").supportedEfforts)
        assertTrue(VendorFlavor.HUNYUAN.thinkingCapability("hunyuan-turbos-latest").supportedEfforts.isEmpty())
        assertFalse(VendorFlavor.HUNYUAN.thinkingCapability("hunyuan-turbos-latest").canDisableThinking)
        assertEquals(listOf("low", "medium", "xhigh"), VendorFlavor.QWEN.thinkingCapability("").supportedEfforts)
        // DashScope hosts other vendors' models behind the same host.
        assertEquals(
            listOf("low", "high", "max"),
            VendorFlavor.QWEN.thinkingCapability("deepseek-v4.1-flash").supportedEfforts,
        )
        assertEquals(listOf("low", "high", "max"), VendorFlavor.KIMI.thinkingCapability("").supportedEfforts)
        assertTrue(VendorFlavor.KIMI.thinkingCapability("").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.KIMI.thinkingCapability("kimi-k2.6").canDisableThinking)
        // k2.7-code: thinking and preserved thinking are always on.
        assertTrue(VendorFlavor.KIMI.thinkingCapability("kimi-k2.7-code").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.STEP.thinkingCapability("").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.SPARK.thinkingCapability("").supportedEfforts.isEmpty())
        // GLM: 5.3 rejects thinking.type=disabled, 5.2 takes all seven levels, and below 5.2 the
        // effort parameter does not exist.
        assertFalse(VendorFlavor.GLM.thinkingCapability("glm-5.3").canDisableThinking)
        assertEquals(
            listOf("minimal", "low", "medium", "high", "xhigh", "max"),
            VendorFlavor.GLM.thinkingCapability("glm-5.2").supportedEfforts,
        )
        assertTrue(VendorFlavor.GLM.thinkingCapability("glm-4.6").supportedEfforts.isEmpty())
        // Ark: Doubao's own models take four levels and document a third switch state, while the
        // DeepSeek and GLM models it hosts keep their own enums.
        assertEquals(
            listOf("minimal", "low", "medium", "high"),
            VendorFlavor.DOUBAO.thinkingCapability("doubao-seed-2-1-pro-260628").supportedEfforts,
        )
        assertTrue(VendorFlavor.DOUBAO.thinkingCapability("doubao-seed-2-1-pro-260628").supportsAutoMode)
        assertEquals(
            listOf("minimal", "low", "high", "max"),
            VendorFlavor.DOUBAO.thinkingCapability("deepseek-v4-pro-ga-260813").supportedEfforts,
        )
        // M3.1-Flash cannot disable thinking; M3 can.
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M3.1-Flash").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M3").canDisableThinking)
        // M2.x cannot disable thinking at all, and the OpenAI-compatible reference documents no
        // reasoning_effort for MiniMax, so no effort selector exists.
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M2.7").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M3").supportedEfforts.isEmpty())
        // 千帆 深度思考 (2026-12-04): ernie-5.1 is enable_thinking + thinking_budget (最小值 100) only,
        // ernie-5.5-flash-preview takes thinking + low/medium/high, ernie-light-dt-1.0 low/high/max.
        assertTrue(VendorFlavor.ERNIE.thinkingCapability("ernie-5.1").supportedEfforts.isEmpty())
        assertTrue(VendorFlavor.ERNIE.thinkingCapability("ernie-5.1").supportsThinkingBudget)
        assertEquals(100, VendorFlavor.ERNIE.thinkingCapability("ernie-5.1").minBudgetTokens)
        assertEquals(
            listOf("low", "medium", "high"),
            VendorFlavor.ERNIE.thinkingCapability("ernie-5.5-flash-preview").supportedEfforts,
        )
        assertTrue(VendorFlavor.ERNIE.thinkingCapability("ernie-5.5-flash-preview").canDisableThinking)
        assertEquals(
            listOf("low", "high", "max"),
            VendorFlavor.ERNIE.thinkingCapability("ernie-light-dt-1.0").supportedEfforts,
        )
        // GLM on Qianfan: glm-5.3 is 仅支持开启，不支持关闭 and no GLM model has an effort enum there.
        assertFalse(VendorFlavor.ERNIE.thinkingCapability("glm-5.3").canDisableThinking)
        assertTrue(VendorFlavor.ERNIE.thinkingCapability("glm-5.2").supportedEfforts.isEmpty())
    }

    @Test
    fun chatWebSearchSupport_followsVendorDocumentation() {
        listOf(
            VendorFlavor.DEEPSEEK, VendorFlavor.HUNYUAN, VendorFlavor.QWEN,
            VendorFlavor.GLM, VendorFlavor.ERNIE, VendorFlavor.SPARK,
        ).forEach { assertTrue("$it", it.supportsChatWebSearch) }
        listOf(
            VendorFlavor.DOUBAO, VendorFlavor.KIMI, VendorFlavor.MINIMAX,
            VendorFlavor.STEP, VendorFlavor.SILICONFLOW,
            // A hand-added endpoint is offered no search at all: the app cannot verify that the
            // endpoint implements OpenAI's search field, and a switch that silently does nothing is
            // worse than no switch.
            VendorFlavor.GENERIC,
        ).forEach { assertFalse("$it", it.supportsChatWebSearch) }
    }

    @Test
    fun flavorWireValuesRoundTripThroughJson() {
        val json = Json
        VendorFlavor.entries.forEach { flavor ->
            val encoded = json.encodeToString(VendorFlavor.serializer(), flavor)
            assertEquals(flavor, json.decodeFromString(VendorFlavor.serializer(), encoded))
        }
        // Legacy/unknown wire values fall back to AUTO instead of failing deserialization.
        assertEquals(VendorFlavor.AUTO, json.decodeFromString(VendorFlavor.serializer(), "\"does-not-exist\""))
    }
}
