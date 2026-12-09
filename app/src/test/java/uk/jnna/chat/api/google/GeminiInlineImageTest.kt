package uk.jnna.chat.api.google

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.model.ModelThinkingCapabilities

/**
 * W5 · G14 范式 B: a Gemini image tier answers inside the chat turn.
 *
 * The body must ask for the image modality (without it the reply is text only and reads as a
 * refusal to draw), and the parser must collect the image parts without inventing a new event for
 * them — the provider turns them into the pipeline's own `ImageGenerated`.
 */
class GeminiInlineImageTest {

    private fun config(modelId: String) = ProviderConfig(
        apiKey = "key",
        modelId = modelId,
        thinkingEnabled = false,
    )

    private fun capability(modelId: String) = ModelThinkingCapabilities.forProvider(
        providerName = "Gemini",
        modelId = modelId,
        customProtocolWireValue = "google",
    )

    private fun body(modelId: String): String = buildGeminiRequestJson(
        config = config(modelId),
        conversation = GeminiConversation(
            systemInstruction = null,
            contents = buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "parts",
                            buildJsonArray {
                                add(buildJsonObject { put("text", "draw a cat") })
                            },
                        )
                    },
                )
            },
        ),
        capability = capability(modelId),
    )

    @Test
    fun `an image tier asks for the image modality`() {
        val json = body("gemini-2.5-flash-image")
        assertTrue(json, json.contains("\"responseModalities\""))
        assertTrue(json, json.contains("\"TEXT\""))
        assertTrue(json, json.contains("\"IMAGE\""))
    }

    @Test
    fun `a chat model is never asked for an image`() {
        val json = body("gemini-2.5-flash")
        assertFalse(json, json.contains("responseModalities"))
    }

    @Test
    fun `an inline image part is collected, not turned into an event`() {
        val parser = GeminiStreamParser("Gemini")
        val events = parser.consume(
            """{"candidates":[{"content":{"role":"model","parts":[""" +
                """{"text":"here you go"},""" +
                """{"inlineData":{"mimeType":"image/png","data":"aGk="}}""" +
                """]}}]}""",
        )

        assertEquals(listOf(StreamEvent.TextChunk("here you go")), events)
        val pending = parser.drainInlineImages()
        assertEquals(1, pending.size)
        assertEquals("image/png", pending.single().mimeType)
        assertEquals("aGk=", pending.single().base64)
    }

    @Test
    fun `draining twice yields each image once`() {
        val parser = GeminiStreamParser("Gemini")
        parser.consume(
            """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/jpeg","data":"QQ=="}}]}}]}""",
        )

        assertEquals(1, parser.drainInlineImages().size)
        assertTrue(parser.drainInlineImages().isEmpty())
    }

    @Test
    fun `an image-only reply counts as produced content so it is not replayed`() {
        val parser = GeminiStreamParser("Gemini")
        val events = parser.consume(
            """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"aGk="}}]}}]}""",
        )

        assertTrue(events.isEmpty())
        assertTrue("an image part is model output", parser.producedContent)
    }

    @Test
    fun `an inline part without data is ignored`() {
        val parser = GeminiStreamParser("Gemini")
        parser.consume("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png"}}]}}]}""")

        assertTrue(parser.drainInlineImages().isEmpty())
    }

    @Test
    fun `a missing mime type falls back to png`() {
        val parser = GeminiStreamParser("Gemini")
        parser.consume("""{"candidates":[{"content":{"parts":[{"inlineData":{"data":"aGk="}}]}}]}""")

        assertEquals("image/png", parser.drainInlineImages().single().mimeType)
    }
}
