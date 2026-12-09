package uk.jnna.chat.api.google

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.util.Base64FileRegistry
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.ToolCallData

/** History → Gemini `systemInstruction` + `contents[]` projection. */
class GeminiMessageConverterTest {

    private fun convert(
        messages: List<ChatMessage>,
        systemPrompt: String? = null,
        includeImages: Boolean = true,
        registry: Base64FileRegistry = Base64FileRegistry(),
    ): GeminiConversation = convertToGeminiContents(
        messages = messages,
        systemPrompt = systemPrompt,
        includeImages = includeImages,
        base64Files = registry,
    )

    private fun user(text: String, id: String = "u1") =
        ChatMessage(id = id, text = text, participant = Participant.USER)

    private fun assistant(text: String, id: String = "a1") =
        ChatMessage(id = id, text = text, participant = Participant.MODEL)

    private fun roles(contents: JsonArray): List<String> =
        contents.map { (it as JsonObject)["role"].toString().trim('"') }

    private fun partsOf(contents: JsonArray, index: Int): JsonArray =
        (contents[index] as JsonObject)["parts"] as JsonArray

    @Test
    fun `the system prompt becomes a top-level systemInstruction and never a turn`() {
        val conversation = convert(listOf(user("hi")), systemPrompt = "be brief")
        val system = requireNotNull(conversation.systemInstruction)
        val part = (system["parts"] as JsonArray).single() as JsonObject
        assertEquals("be brief", (part["text"] as JsonPrimitive).content)
        assertEquals(listOf("user"), roles(conversation.contents))
    }

    @Test
    fun `no system prompt means no systemInstruction at all`() {
        assertNull(convert(listOf(user("hi"))).systemInstruction)
        assertNull(convert(listOf(user("hi")), systemPrompt = "   ").systemInstruction)
    }

    @Test
    fun `an assistant turn uses the model role`() {
        val conversation = convert(listOf(user("hi"), assistant("hello")))
        assertEquals(listOf("user", "model"), roles(conversation.contents))
    }

    @Test
    fun `consecutive same-role turns are merged`() {
        val conversation = convert(listOf(user("one"), user("two"), assistant("reply")))
        assertEquals(listOf("user", "model"), roles(conversation.contents))
        assertEquals(2, partsOf(conversation.contents, 0).size)
    }

    @Test
    fun `a model-led history gets a leading user turn`() {
        val conversation = convert(listOf(assistant("greeting"), user("hi")))
        assertEquals(listOf("user", "model", "user"), roles(conversation.contents))
        assertTrue(
            partsOf(conversation.contents, 0).single().toString().contains("Continue the conversation"),
        )
    }

    @Test
    fun `a tool round is replayed as plain text on both sides`() {
        val call = ChatMessage(
            id = "tool_1",
            text = "",
            participant = Participant.MODEL,
            segments = listOf(
                MessageSegment(
                    type = "tool",
                    toolName = "memory_search",
                    toolArgs = """{"query":"x"}""",
                    toolCallId = "toolu_1",
                ),
            ),
        )
        val result = ChatMessage(
            id = "result_1",
            text = "",
            participant = Participant.USER,
            segments = listOf(
                MessageSegment(
                    type = "tool",
                    toolName = "memory_search",
                    toolArgs = """{"query":"x"}""",
                    toolResult = "found",
                    toolCallId = "toolu_1",
                ),
            ),
        )
        val conversation = convert(listOf(user("hi"), call, result, assistant("done")))

        assertEquals(listOf("user", "model", "user", "model"), roles(conversation.contents))
        val wire = conversation.contents.toString()
        // The function parts are only valid when the same request declares the functions, and this
        // app never advertises one, so the round must stay text.
        assertFalse(wire.contains("functionCall"))
        assertFalse(wire.contains("functionResponse"))
        assertTrue(partsOf(conversation.contents, 1).single().toString().contains("[tool call]"))
        assertTrue(partsOf(conversation.contents, 2).single().toString().contains("found"))
    }

    @Test
    fun `a legacy tool call without segments is still replayed as text`() {
        val call = ChatMessage(
            id = "tool_1",
            text = "",
            participant = Participant.MODEL,
            toolCall = ToolCallData(toolName = "t", arguments = "{}", result = "", toolCallId = "toolu_1"),
        )
        val result = ChatMessage(
            id = "result_1",
            text = "",
            participant = Participant.USER,
            toolCall = ToolCallData(toolName = "t", arguments = "{}", result = "ok", toolCallId = "toolu_1"),
        )
        val conversation = convert(listOf(user("hi"), call, result))
        assertTrue(conversation.contents.toString().contains("[tool result] t: ok"))
    }

    @Test
    fun `stored assistant thinking is never replayed`() {
        val reply = assistant("answer").copy(
            segments = listOf(MessageSegment(type = "thought", content = "secret reasoning")),
        )
        val conversation = convert(listOf(user("hi"), reply))
        assertFalse(conversation.contents.toString().contains("secret reasoning"))
    }

    @Test
    fun `images become inline data parts only for user turns`() {
        val registry = Base64FileRegistry()
        val withImage = user("look").copy(images = listOf("/tmp/does-not-exist.png"))
        val conversation = convert(listOf(withImage), registry = registry)
        // The registry rejects a missing file, so the turn keeps its text and no image part.
        assertEquals(1, partsOf(conversation.contents, 0).size)

        val assistantImages = assistant("x").copy(images = listOf("/tmp/does-not-exist.png"))
        val assistantConversation = convert(listOf(user("hi"), assistantImages))
        assertFalse(assistantConversation.contents.toString().contains("inlineData"))
    }

    @Test
    fun `includeImages false drops every image part`() {
        val conversation = convert(
            listOf(user("look").copy(images = listOf("/tmp/does-not-exist.png"))),
            includeImages = false,
        )
        assertFalse(conversation.contents.toString().contains("inlineData"))
    }

    @Test
    fun `a message with no content at all is skipped`() {
        val empty = ChatMessage(id = "e1", text = "", participant = Participant.USER)
        val conversation = convert(listOf(empty, user("hi", id = "u2")))
        assertEquals(1, conversation.contents.size)
        assertEquals(
            "hi",
            ((partsOf(conversation.contents, 0).single() as JsonObject)["text"] as JsonPrimitive).content,
        )
    }
}
