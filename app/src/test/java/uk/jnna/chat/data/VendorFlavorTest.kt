package uk.jnna.chat.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun infer_fallsBackToModelIdForUnknownHosts() {
        assertEquals(VendorFlavor.DEEPSEEK, VendorFlavorResolver.infer("https://relay.example.com", "deepseek-flash"))
        assertEquals(VendorFlavor.QWEN, VendorFlavorResolver.infer("https://relay.example.com", "qwen4-max"))
        assertEquals(VendorFlavor.GLM, VendorFlavorResolver.infer("https://relay.example.com", "glm-5.3"))
        assertEquals(VendorFlavor.HUNYUAN, VendorFlavorResolver.infer("https://relay.example.com", "hy4"))
        assertEquals(VendorFlavor.GENERIC, VendorFlavorResolver.infer("https://relay.example.com", "llama-3.3-70b"))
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
        assertEquals(listOf("low", "medium", "high"), VendorFlavor.HUNYUAN.thinkingCapability("").supportedEfforts)
        assertEquals(listOf("low", "medium", "xhigh"), VendorFlavor.QWEN.thinkingCapability("").supportedEfforts)
        assertEquals(listOf("low", "high", "max"), VendorFlavor.KIMI.thinkingCapability("").supportedEfforts)
        assertTrue(VendorFlavor.KIMI.thinkingCapability("").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.STEP.thinkingCapability("").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.SPARK.thinkingCapability("").supportedEfforts.isEmpty())
        // M3.1-Flash cannot disable thinking; M3 can.
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M3.1-Flash").let { !it.canDisableThinking })
        assertTrue(VendorFlavor.MINIMAX.thinkingCapability("MiniMax-M3").canDisableThinking)
    }

    @Test
    fun chatWebSearchSupport_followsVendorDocumentation() {
        listOf(
            VendorFlavor.DEEPSEEK, VendorFlavor.HUNYUAN, VendorFlavor.QWEN,
            VendorFlavor.GLM, VendorFlavor.ERNIE, VendorFlavor.SPARK,
            // Compatibility mode sends OpenAI's own `web_search_options`, so the switch exists
            // for any hand-added endpoint even though the vendor may ignore it.
            VendorFlavor.GENERIC,
        ).forEach { assertTrue("$it", it.supportsChatWebSearch) }
        listOf(
            VendorFlavor.DOUBAO, VendorFlavor.KIMI, VendorFlavor.MINIMAX,
            VendorFlavor.STEP, VendorFlavor.SILICONFLOW,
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
