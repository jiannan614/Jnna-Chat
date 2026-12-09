package uk.jnna.chat.api.anthropic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

/** History → Anthropic `system` + `messages[]` projection. */
class AnthropicMessageConverterTest {

    private fun convert(
        messages: List<ChatMessage>,
        systemPrompt: String? = null,
        includeImages: Boolean = true,
        cacheControl: JsonObject? = null,
        registry: Base64FileRegistry = Base64FileRegistry(),
    ): AnthropicConversation = convertToAnthropicMessages(
        messages = messages,
        systemPrompt = systemPrompt,
        includeImages = includeImages,
        base64Files = registry,
        cacheControl = cacheControl,
    )

    private fun user(text: String, id: String = "u1") =
        ChatMessage(id = id, text = text, participant = Participant.USER)

    private fun assistant(text: String, id: String = "a1") =
        ChatMessage(id = id, text = text, participant = Participant.MODEL)

    private fun roles(messages: JsonArray): List<String> =
        messages.map { (it as JsonObject)["role"].toString().trim('"') }

    private fun blocksOf(messages: JsonArray, index: Int): JsonArray =
        (messages[index] as JsonObject)["content"] as JsonArray

    @Test
    fun `the system prompt becomes a top-level block and carries the cache breakpoint`() {
        val cache = buildJsonObject { put("type", "ephemeral") }
        val conversation = convert(listOf(user("hi")), systemPrompt = "be brief", cacheControl = cache)

        val system = requireNotNull(conversation.system).single() as JsonObject
        assertEquals("text", system["type"].toString().trim('"'))
        assertEquals("be brief", system["text"].toString().trim('"'))
        assertEquals(cache, system["cache_control"])
    }

    @Test
    fun `no system prompt means no system field at all`() {
        assertNull(convert(listOf(user("hi"))).system)
        assertNull(convert(listOf(user("hi")), systemPrompt = "   ").system)
    }

    @Test
    fun `the cache breakpoint lands on the last block of the last message`() {
        val cache = buildJsonObject { put("type", "ephemeral") }
        val conversation = convert(
            listOf(user("first"), assistant("answer"), user("second")),
            cacheControl = cache,
        )
        val lastBlock = blocksOf(conversation.messages, 2).last() as JsonObject
        assertEquals(cache, lastBlock["cache_control"])
        val firstBlock = blocksOf(conversation.messages, 0).first() as JsonObject
        assertFalse(firstBlock.containsKey("cache_control"))
    }

    @Test
    fun `consecutive same-role turns are merged`() {
        val conversation = convert(listOf(user("one"), user("two"), assistant("reply")))
        assertEquals(listOf("user", "assistant"), roles(conversation.messages))
        assertEquals(2, blocksOf(conversation.messages, 0).size)
    }

    @Test
    fun `an assistant-led history gets a leading user turn`() {
        val conversation = convert(listOf(assistant("greeting"), user("hi")))
        assertEquals(listOf("user", "assistant", "user"), roles(conversation.messages))
        assertTrue(
            blocksOf(conversation.messages, 0).single().toString().contains("Continue the conversation"),
        )
    }

    @Test
    fun `a tool round becomes tool_use answered by tool_result`() {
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

        assertEquals(listOf("user", "assistant", "user", "assistant"), roles(conversation.messages))
        val toolUse = blocksOf(conversation.messages, 1).single() as JsonObject
        assertEquals("tool_use", toolUse["type"].toString().trim('"'))
        assertEquals("toolu_1", toolUse["id"].toString().trim('"'))
        assertEquals("memory_search", toolUse["name"].toString().trim('"'))
        assertEquals("""{"query":"x"}""", toolUse["input"].toString())

        val toolResult = blocksOf(conversation.messages, 2).single() as JsonObject
        assertEquals("tool_result", toolResult["type"].toString().trim('"'))
        assertEquals("toolu_1", toolResult["tool_use_id"].toString().trim('"'))
        assertTrue(toolResult["content"].toString().contains("found"))
    }

    @Test
    fun `an unanswered tool_use and an orphan tool_result are both dropped`() {
        val call = ChatMessage(
            id = "tool_1",
            text = "",
            participant = Participant.MODEL,
            toolCall = ToolCallData(toolName = "t", arguments = "{}", result = "", toolCallId = "toolu_1"),
        )
        val orphan = ChatMessage(
            id = "result_1",
            text = "",
            participant = Participant.USER,
            toolCall = ToolCallData(toolName = "t", arguments = "{}", result = "x", toolCallId = "toolu_9"),
        )
        val conversation = convert(listOf(user("hi"), call, orphan, assistant("done")))
        val wire = conversation.messages.toString()
        assertFalse("an unanswered tool_use must not reach the wire", wire.contains("tool_use"))
        assertFalse("an orphan tool_result must not reach the wire", wire.contains("tool_result"))
        assertEquals(listOf("user", "assistant"), roles(conversation.messages))
    }

    @Test
    fun `tool arguments that are not a JSON object degrade to an empty object`() {
        val call = ChatMessage(
            id = "tool_1",
            text = "",
            participant = Participant.MODEL,
            toolCall = ToolCallData(toolName = "t", arguments = "not json", result = "", toolCallId = "toolu_1"),
        )
        val result = ChatMessage(
            id = "result_1",
            text = "",
            participant = Participant.USER,
            toolCall = ToolCallData(toolName = "t", arguments = "not json", result = "ok", toolCallId = "toolu_1"),
        )
        val conversation = convert(listOf(user("hi"), call, result))
        val toolUse = blocksOf(conversation.messages, 1).single() as JsonObject
        assertEquals("{}", toolUse["input"].toString())
    }

    @Test
    fun `stored assistant thinking is never replayed`() {
        val reply = assistant("answer").copy(
            segments = listOf(MessageSegment(type = "thought", content = "secret reasoning")),
        )
        val conversation = convert(listOf(user("hi"), reply))
        assertFalse(conversation.messages.toString().contains("secret reasoning"))
    }

    @Test
    fun `images become inline base64 blocks only for user turns`() {
        val registry = Base64FileRegistry()
        val withImage = user("look").copy(images = listOf("/tmp/does-not-exist.png"))
        val conversation = convert(listOf(withImage), registry = registry)
        // The registry rejects a missing file, so the turn keeps its text and no image block.
        assertEquals(1, blocksOf(conversation.messages, 0).size)

        val assistantImages = assistant("x").copy(images = listOf("/tmp/does-not-exist.png"))
        val assistantConversation = convert(listOf(user("hi"), assistantImages))
        assertFalse(assistantConversation.messages.toString().contains("image"))
    }

    @Test
    fun `includeImages false drops every image block`() {
        val conversation = convert(
            listOf(user("look").copy(images = listOf("/tmp/does-not-exist.png"))),
            includeImages = false,
        )
        assertFalse(conversation.messages.toString().contains("image"))
    }

    @Test
    fun `a message with no content at all is skipped`() {
        val empty = ChatMessage(id = "e1", text = "", participant = Participant.USER)
        val conversation = convert(listOf(empty, user("hi", id = "u2")))
        assertEquals(1, conversation.messages.size)
        assertEquals("hi", (blocksOf(conversation.messages, 0).single() as JsonObject)["text"]
            .let { (it as JsonPrimitive).content })
    }
}
