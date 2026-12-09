package uk.jnna.chat.api.google

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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

/** Thinking / sampling / tool projection of one `generateContent` request body. */
class GeminiBodyBuilderTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val conversation = GeminiConversation(
        systemInstruction = null,
        contents = buildJsonArray {
            add(
                buildJsonObject {
                    put("role", "user")
                    put(
                        "parts",
                        buildJsonArray { add(buildJsonObject { put("text", "hi") }) },
                    )
                },
            )
        },
    )

    private fun config(
        model: String = "gemini-2.5-flash",
        thinkingEnabled: Boolean = true,
        thinkingLevel: String = "medium",
        thinkingBudgetEnabled: Boolean = false,
        thinkingBudgetTokens: Int = 4096,
        maxTokens: Int? = null,
        temperature: Float? = null,
        topP: Float? = null,
        search: Boolean = false,
    ) = ProviderConfig(
        apiKey = "test-key",
        modelId = model,
        thinkingEnabled = thinkingEnabled,
        thinkingLevel = thinkingLevel,
        thinkingBudgetEnabled = thinkingBudgetEnabled,
        thinkingBudgetTokens = thinkingBudgetTokens,
        maxTokens = maxTokens,
        temperature = temperature,
        topP = topP,
        deepseekWebSearchEnabled = search,
    )

    private fun body(config: ProviderConfig): JsonObject {
        val capability = ModelThinkingCapabilities.forProvider(
            providerName = "Gemini",
            modelId = config.modelId,
            customProtocolWireValue = "google",
        )
        return json.parseToJsonElement(
            buildGeminiRequestJson(config, conversation, capability),
        ) as JsonObject
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.thinking(): JsonObject? = obj("generationConfig")?.obj("thinkingConfig")

    @Test
    fun `contents and the generation config are always present`() {
        val root = body(config())
        assertTrue(root["contents"] is JsonArray)
        assertTrue(root.obj("generationConfig") != null)
    }

    @Test
    fun `a 2_5 model takes thinkingBudget and never thinkingLevel`() {
        val thinking = requireNotNull(body(config(model = "gemini-2.5-flash")).thinking())
        assertNull(thinking["thinkingLevel"])
        assertEquals("true", thinking.string("includeThoughts"))
    }

    @Test
    fun `a requested budget is clamped into the model's own range`() {
        val flash = requireNotNull(
            body(
                config(
                    model = "gemini-2.5-flash",
                    thinkingBudgetEnabled = true,
                    thinkingBudgetTokens = 99999,
                ),
            ).thinking(),
        )
        assertEquals(24576, flash.string("thinkingBudget")?.toInt())

        val pro = requireNotNull(
            body(
                config(
                    model = "gemini-2.5-pro",
                    thinkingBudgetEnabled = true,
                    thinkingBudgetTokens = 1,
                ),
            ).thinking(),
        )
        assertEquals(128, pro.string("thinkingBudget")?.toInt())
    }

    @Test
    fun `thinking off sends budget zero only on a model that allows it`() {
        val flash = requireNotNull(
            body(config(model = "gemini-2.5-flash", thinkingEnabled = false)).thinking(),
        )
        assertEquals(0, flash.string("thinkingBudget")?.toInt())

        // 2.5 Pro cannot disable thinking: the resolution keeps it on and the body must not send 0.
        val pro = requireNotNull(
            body(config(model = "gemini-2.5-pro", thinkingEnabled = false)).thinking(),
        )
        assertNull(pro["thinkingBudget"])
        assertEquals("true", pro.string("includeThoughts"))
    }

    @Test
    fun `a 3 model takes thinkingLevel and never thinkingBudget`() {
        val thinking = requireNotNull(
            body(config(model = "gemini-3-flash", thinkingLevel = "high")).thinking(),
        )
        assertEquals("HIGH", thinking.string("thinkingLevel"))
        assertNull(thinking["thinkingBudget"])
    }

    @Test
    fun `a level the model does not accept is clamped to its nearest one`() {
        // 3.8 documents LOW / MEDIUM / HIGH only; MINIMAL is rejected there.
        val thinking = requireNotNull(
            body(config(model = "gemini-3.8-flash", thinkingLevel = "minimal")).thinking(),
        )
        assertEquals("LOW", thinking.string("thinkingLevel"))
    }

    @Test
    fun `a 4 model cannot be turned off and never receives MINIMAL`() {
        val thinking = requireNotNull(
            body(config(model = "gemini-4-carbon", thinkingEnabled = false, thinkingLevel = "minimal"))
                .thinking(),
        )
        assertEquals("LOW", thinking.string("thinkingLevel"))
        assertNull(thinking["thinkingBudget"])
    }

    @Test
    fun `a 4 model that documents XHIGH accepts it`() {
        val thinking = requireNotNull(
            body(config(model = "gemini-4-neon", thinkingLevel = "xhigh")).thinking(),
        )
        assertEquals("XHIGH", thinking.string("thinkingLevel"))
    }

    @Test
    fun `a 1_x model receives no thinking config at all`() {
        assertNull(body(config(model = "gemini-1.5-pro")).obj("generationConfig")?.obj("thinkingConfig"))
    }

    @Test
    fun `sampling parameters are withheld from the model that removed them`() {
        val modern = body(config(model = "gemini-3.8-flash", temperature = 0.7f, topP = 0.9f))
        assertNull(modern.obj("generationConfig")?.string("temperature"))
        assertNull(modern.obj("generationConfig")?.string("topP"))

        val legacy = body(config(model = "gemini-2.5-flash", temperature = 0.7f, topP = 0.9f))
        assertEquals(0.7f, legacy.obj("generationConfig")?.string("temperature")?.toFloat())
        assertEquals(0.9f, legacy.obj("generationConfig")?.string("topP")?.toFloat())
    }

    @Test
    fun `the output cap is mapped to maxOutputTokens`() {
        assertEquals(
            2048,
            body(config(maxTokens = 2048)).obj("generationConfig")?.string("maxOutputTokens")?.toInt(),
        )
        assertNull(body(config(maxTokens = 0)).obj("generationConfig")?.string("maxOutputTokens"))
    }

    @Test
    fun `grounding is declared as the googleSearch tool only when search is on`() {
        val withSearch = body(config(search = true))
        val tool = requireNotNull(withSearch.arr("tools")).single() as JsonObject
        assertTrue(tool.containsKey(GEMINI_SEARCH_TOOL_NAME))
        assertNull(body(config(search = false))["tools"])
    }

    @Test
    fun `the system instruction rides at the top level`() {
        val capability = ModelThinkingCapabilities.forProvider(
            providerName = "Gemini",
            modelId = "gemini-2.5-flash",
            customProtocolWireValue = "google",
        )
        val root = json.parseToJsonElement(
            buildGeminiRequestJson(
                config(),
                conversation.copy(systemInstruction = buildJsonObject { put("parts", buildJsonArray { }) }),
                capability,
            ),
        ) as JsonObject
        assertTrue(root.containsKey("systemInstruction"))
        assertFalse(root.toString().contains("\"role\":\"system\""))
    }
}
