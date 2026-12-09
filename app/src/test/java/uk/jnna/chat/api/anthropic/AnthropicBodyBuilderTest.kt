package uk.jnna.chat.api.anthropic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.model.ModelThinkingCapabilities

/** Thinking / sampling / tool / cache projection of one Messages request body. */
class AnthropicBodyBuilderTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val conversation = AnthropicConversation(
        system = null,
        messages = buildJsonArray {
            add(
                buildJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "hi") })
                        },
                    )
                },
            )
        },
    )

    private fun config(
        model: String = "claude-opus-5-5",
        thinkingEnabled: Boolean = true,
        thinkingLevel: String = "medium",
        thinkingBudgetEnabled: Boolean = false,
        thinkingBudgetTokens: Int = 4096,
        maxTokens: Int? = null,
        temperature: Float? = null,
        topP: Float? = null,
        search: Boolean = false,
        cacheEnabled: Boolean = true,
        cacheTtl: String = "1h",
    ) = ProviderConfig(
        apiKey = "sk-test",
        modelId = model,
        thinkingEnabled = thinkingEnabled,
        thinkingLevel = thinkingLevel,
        thinkingBudgetEnabled = thinkingBudgetEnabled,
        thinkingBudgetTokens = thinkingBudgetTokens,
        maxTokens = maxTokens,
        temperature = temperature,
        topP = topP,
        deepseekWebSearchEnabled = search,
        anthropicCacheEnabled = cacheEnabled,
        anthropicCacheTtl = cacheTtl,
    )

    private fun body(config: ProviderConfig): JsonObject {
        val capability = ModelThinkingCapabilities.forProvider(
            providerName = "Claude",
            modelId = config.modelId,
            customProtocolWireValue = "anthropic",
        )
        return json.parseToJsonElement(buildAnthropicRequestJson(config, conversation, capability)) as JsonObject
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    @Test
    fun `the mandatory fields are always present`() {
        val root = body(config())
        assertEquals("claude-opus-5-5", root.string("model"))
        assertTrue(root["messages"] is kotlinx.serialization.json.JsonArray)
        assertEquals(ANTHROPIC_DEFAULT_MAX_TOKENS, root.string("max_tokens")?.toInt())
        assertEquals("true", root.string("stream"))
    }

    @Test
    fun `a budget request sends thinking enabled and lifts max_tokens above the budget`() {
        val root = body(
            config(
                model = "claude-3-7-sonnet",
                thinkingBudgetEnabled = true,
                thinkingBudgetTokens = 4096,
                maxTokens = 1024,
            ),
        )
        val thinking = requireNotNull(root.obj("thinking"))
        assertEquals("enabled", thinking.string("type"))
        assertEquals(4096, thinking.string("budget_tokens")?.toInt())
        assertEquals(5120, root.string("max_tokens")?.toInt())
        assertNull("a budget-only model must not receive output_config", root["output_config"])
    }

    @Test
    fun `a budget below the protocol floor is raised to it`() {
        val root = body(
            config(
                model = "claude-3-7-sonnet",
                thinkingBudgetEnabled = true,
                thinkingBudgetTokens = 16,
            ),
        )
        assertEquals(
            ANTHROPIC_MIN_BUDGET_TOKENS,
            requireNotNull(root.obj("thinking")).string("budget_tokens")?.toInt(),
        )
    }

    @Test
    fun `an effort-selector model states depth in output_config and sends no thinking object`() {
        val root = body(config(model = "claude-opus-4-6", thinkingLevel = "high"))
        assertNull(root["thinking"])
        assertEquals("high", requireNotNull(root.obj("output_config")).string("effort"))
    }

    @Test
    fun `an effort level the model does not accept is clamped to its nearest one`() {
        val root = body(config(model = "claude-opus-4-6", thinkingLevel = "minimal"))
        // 4.6 documents low/medium/high/xhigh/max; "minimal" does not exist on Anthropic.
        assertEquals("low", requireNotNull(root.obj("output_config")).string("effort"))
    }

    @Test
    fun `thinking off sends the disabled shape`() {
        val root = body(config(thinkingEnabled = false))
        assertEquals("disabled", requireNotNull(root.obj("thinking")).string("type"))
        assertNull(root["output_config"])
    }

    @Test
    fun `a model that predates extended thinking receives no thinking field at all`() {
        val root = body(config(model = "claude-3-5-sonnet", thinkingEnabled = true))
        assertNull(root["thinking"])
        assertNull(root["output_config"])

        val off = body(config(model = "claude-3-5-sonnet", thinkingEnabled = false))
        assertNull(off["thinking"])
    }

    @Test
    fun `budget and effort are never sent together`() {
        val root = body(
            config(
                // An undocumented id gets the permissive capability, which claims both are allowed.
                model = "claude-opus-5-5",
                thinkingBudgetEnabled = true,
                thinkingBudgetTokens = 2048,
                thinkingLevel = "high",
            ),
        )
        assertEquals(2048, requireNotNull(root.obj("thinking")).string("budget_tokens")?.toInt())
        assertNull(root["output_config"])
    }

    @Test
    fun `sampling parameters are withheld from models that reject them`() {
        val modern = body(config(model = "claude-opus-5-5", temperature = 0.7f, topP = 0.9f))
        assertTrue(modern["temperature"] != null)

        val legacy = body(config(model = "claude-3-7-sonnet", temperature = 0.7f, topP = 0.9f))
        assertEquals(0.7f, legacy.string("temperature")?.toFloat())
    }

    @Test
    fun `hosted search is declared as the server tool`() {
        val withSearch = body(config(search = true))
        val tools = requireNotNull(withSearch["tools"] as? kotlinx.serialization.json.JsonArray)
        val tool = tools.single() as JsonObject
        assertEquals(ANTHROPIC_WEB_SEARCH_TOOL_TYPE, tool.string("type"))
        assertEquals(ANTHROPIC_WEB_SEARCH_TOOL_NAME, tool.string("name"))
        assertEquals(ANTHROPIC_WEB_SEARCH_MAX_USES, tool.string("max_uses")?.toInt())

        assertNull("search off must declare no tools", body(config(search = false))["tools"])
    }

    @Test
    fun `cache control is emitted only for the two documented TTLs`() {
        assertEquals(
            buildJsonObject { put("type", "ephemeral"); put("ttl", "1h") },
            anthropicCacheControl(config(cacheTtl = "1h")),
        )
        assertEquals(
            buildJsonObject { put("type", "ephemeral"); put("ttl", "5m") },
            anthropicCacheControl(config(cacheTtl = "5m")),
        )
        assertEquals(
            buildJsonObject { put("type", "ephemeral") },
            anthropicCacheControl(config(cacheTtl = "2h")),
        )
        assertNull(anthropicCacheControl(config(cacheEnabled = false)))
    }

    @Test
    fun `a function tool is translated to the input_schema form`() {
        val toolConfig = config().copy(
            tools = listOf(
                uk.jnna.chat.api.ToolDefinition(
                    type = "function",
                    function = uk.jnna.chat.api.ToolFunction(
                        name = "memory_search",
                        description = "search memory",
                        parameters = uk.jnna.chat.api.ToolParameters(
                            type = "object",
                            properties = mapOf(
                                "query" to uk.jnna.chat.api.ToolProperty(
                                    type = "string",
                                    description = "the query",
                                ),
                            ),
                            required = listOf("query"),
                        ),
                    ),
                ),
            ),
        )
        val tools = requireNotNull(body(toolConfig)["tools"] as? kotlinx.serialization.json.JsonArray)
        val tool = tools.single() as JsonObject
        assertEquals("memory_search", tool.string("name"))
        assertEquals("search memory", tool.string("description"))
        val schema = requireNotNull(tool.obj("input_schema"))
        assertEquals("object", schema.string("type"))
        assertTrue(schema.toString().contains("query"))
        assertFalse("a function tool must not keep its OpenAI type field", tool.containsKey("type"))
    }
}
