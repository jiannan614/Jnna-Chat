package uk.jnna.chat.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.VendorFlavor

/**
 * Regression cover for the wire shape of hosted search tools.
 *
 * The GLM bug (Zhipu `1214: Tools[0].web_search 不能为空`) came from merging the vendor flags
 * into the tool object instead of nesting them under `web_search`; these tests assert the exact
 * JSON that goes on the wire, not the Kotlin object that produced it.
 */
class HostedSearchToolsTest {

    private val json = Json { encodeDefaults = true; explicitNulls = false }

    private fun wire(flavor: VendorFlavor, modelId: String = "glm-5.3-flash"): String {
        val tools = resolveHostedSearchTools(
            flavor = flavor,
            providerName = flavor.name,
            modelId = modelId,
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        )
        return json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ToolDefinition.serializer()), tools)
    }

    @Test
    fun glmNestsItsConfigUnderWebSearch() {
        val tool = json.parseToJsonElement(wire(VendorFlavor.GLM)).jsonArray.single().jsonObject
        assertEquals("web_search", tool["type"]?.toString()?.trim('"'))
        val nested = tool["web_search"]?.jsonObject
        assertEquals("{\"enable\":true,\"search_engine\":\"search_pro\",\"search_result\":true}", nested.toString())
        // The flags must not leak to the tool's own level; that is what Zhipu rejected.
        assertTrue(tool["enable"] == null)
    }

    @Test
    fun sparkNestsItsConfigUnderWebSearch() {
        val tool = json.parseToJsonElement(wire(VendorFlavor.SPARK, "spark-x2")).jsonArray.single().jsonObject
        assertEquals("{\"enable\":true,\"show_ref_label\":true}", tool["web_search"]?.toString())
        assertTrue(tool["enable"] == null)
    }

    @Test
    fun sparkReasoningEndpointUsesSearchModeInsteadOfRefLabel() {
        // xfyun.cn/doc/spark/X1http.html: X2 (/x2) and X1.5 (/v2) document
        // {"type":"web_search","web_search":{"enable":true,"search_mode":"deep"}}.
        val tools = resolveHostedSearchTools(
            flavor = VendorFlavor.SPARK,
            providerName = "讯飞星火",
            modelId = "spark-x",
            baseUrl = "https://spark-api-open.xf-yun.com/x2",
        )
        val tool = json.parseToJsonElement(
            json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(ToolDefinition.serializer()),
                tools,
            ),
        ).jsonArray.single().jsonObject
        assertEquals("{\"enable\":true,\"search_mode\":\"deep\"}", tool["web_search"]?.toString())
    }

    @Test
    fun deepSeekDeclaresABareToolOnFlashOnly() {
        val flash = json.parseToJsonElement(wire(VendorFlavor.DEEPSEEK, "deepseek-flash")).jsonArray
        assertEquals("{\"type\":\"deepseek_web_search\"}", flash.single().toString())
        val pro = resolveHostedSearchTools(
            flavor = VendorFlavor.DEEPSEEK,
            providerName = "DeepSeek",
            modelId = "deepseek-v4-pro",
            baseUrl = "https://api.deepseek.com",
        )
        assertTrue(pro.isEmpty())
    }

    @Test
    fun minimaxHasNoChatSideTool() {
        // MiniMax searches through the Responses transport; a Chat tool here would be ignored.
        assertTrue(
            resolveHostedSearchTools(
                flavor = VendorFlavor.MINIMAX,
                providerName = "MiniMax",
                modelId = "MiniMax-M3.1-Flash",
                baseUrl = "https://api.minimax.cn/v1",
            ).isEmpty(),
        )
    }

    @Test
    fun unknownVendorGetsNothing() {
        assertNull(
            resolveHostedSearchTools(
                flavor = VendorFlavor.SILICONFLOW,
                providerName = "SiliconFlow",
                modelId = "Qwen/Qwen4",
                baseUrl = "https://api.siliconflow.cn/v1",
            ).singleOrNull(),
        )
    }
}
