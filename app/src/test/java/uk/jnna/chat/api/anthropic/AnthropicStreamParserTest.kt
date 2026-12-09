package uk.jnna.chat.api.anthropic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.StreamEvent

/** SSE frame → StreamEvent projection and the termination state it produces. */
class AnthropicStreamParserTest {

    private fun parser() = AnthropicStreamParser("Claude")

    private fun consumeAll(parser: AnthropicStreamParser, vararg payloads: String): List<StreamEvent> =
        payloads.flatMap { parser.consume(it) }

    @Test
    fun `text deltas become text chunks and message_stop closes the stream`() {
        val parser = parser()
        val events = consumeAll(
            parser,
            """{"type":"message_start","message":{"usage":{"input_tokens":12,"output_tokens":1}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hel"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"lo"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}""",
            """{"type":"message_stop"}""",
        )

        val text = events.filterIsInstance<StreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Hello", text)
        assertTrue(parser.sawTerminalMarker)
        assertEquals("end_turn", parser.stopReason)
        assertTrue(parser.producedContent)
        assertFalse(parser.toolCallInFlight)

        val termination = parser.termination(timedOut = false, responseBodyReadError = null)
        assertNull("a clean finish reports no error", termination.toError("Claude"))
        assertFalse(termination.isRetryable)
    }

    @Test
    fun `usage merges the input frame with the output frame`() {
        val parser = parser()
        val events = consumeAll(
            parser,
            """{"type":"message_start","message":{"usage":{"input_tokens":100,"cache_read_input_tokens":40,"cache_creation_input_tokens":10}}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":25}}""",
            """{"type":"message_stop"}""",
        )
        val usage = events.filterIsInstance<StreamEvent.UsageUpdate>().last().usage
        assertEquals(125, usage.totalTokenCount)
        assertEquals(100, usage.inputTokenCount)
        assertEquals(25, usage.outputTokenCount)
        assertEquals(40, usage.cachedInputTokenCount)
        assertEquals(10, usage.cacheWriteInputTokenCount)
        assertEquals(60, usage.uncachedInputTokenCount)
    }

    @Test
    fun `thinking and its signature become thought chunks`() {
        val parser = parser()
        val events = consumeAll(
            parser,
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"weigh"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-1"}}""",
            """{"type":"content_block_stop","index":0}""",
        )
        val thoughts = events.filterIsInstance<StreamEvent.ThoughtChunk>()
        assertEquals("weigh", thoughts.first().thought)
        assertEquals("sig-1", thoughts.last().signature)
    }

    @Test
    fun `a client tool_use accumulates its arguments and completes as a request`() {
        val parser = parser()
        val events = consumeAll(
            parser,
            """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"memory_search","input":{}}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"q\":"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"\"x\"}"}}""",
        )
        assertTrue(parser.toolCallInFlight)
        assertTrue(events.filterIsInstance<StreamEvent.ToolCallUpdate>().isNotEmpty())

        val completed = parser.consume("""{"type":"content_block_stop","index":0}""")
        val request = completed.filterIsInstance<StreamEvent.ToolCallRequest>().single()
        assertEquals("toolu_1", request.id)
        assertEquals("memory_search", request.name)
        assertEquals("""{"q":"x"}""", request.arguments)
        assertFalse(parser.toolCallInFlight)
    }

    @Test
    fun `a hosted server search closes into a hosted tool update with citations`() {
        val parser = parser()
        val events = consumeAll(
            parser,
            """{"type":"content_block_start","index":0,"content_block":{"type":"server_tool_use","id":"srvtoolu_1","name":"web_search","input":{"query":"kotlin"}}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"web_search_tool_result","tool_use_id":"srvtoolu_1","content":[{"type":"web_search_result","url":"https://example.com/a","title":"A","page_age":"1 day"}]}}""",
        )
        val hosted = events.filterIsInstance<StreamEvent.HostedToolCallUpdate>()
        assertEquals("web_search", hosted.first().name)
        val closed = hosted.last()
        assertEquals("srvtoolu_1", closed.streamKey)
        assertTrue(closed.result.orEmpty().contains("example.com"))
        assertFalse(closed.isError)

        val citation = events.filterIsInstance<StreamEvent.CitationUpdate>().single().citation
        assertEquals("https://example.com/a", citation.url)
        assertEquals("A", citation.title)
        assertEquals("claude", citation.provider)
    }

    @Test
    fun `a stream that never reaches message_stop is incomplete and replayable`() {
        val parser = parser()
        // Nothing has been surfaced yet, so a replay cannot duplicate visible output.
        parser.consume("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        val termination = parser.termination(timedOut = false, responseBodyReadError = null)
        assertFalse(termination.sawTerminalMarker)
        assertTrue(termination.isRetryable)
        assertTrue(termination.toError("Claude") is GenerationError.IncompleteStream)
    }

    @Test
    fun `a stream that produced output is never replayed`() {
        val parser = parser()
        parser.consume("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"partial"}}""")
        val termination = parser.termination(timedOut = true, responseBodyReadError = null)
        assertFalse("visible output must not be duplicated by a retry", termination.isRetryable)
    }

    @Test
    fun `an in-stream error is held and only transient types are replayable`() {
        val transient = parser()
        transient.consume("""{"type":"error","error":{"type":"overloaded_error","message":"busy"}}""")
        assertTrue(transient.streamError is GenerationError.Api)
        assertTrue(transient.retryableStreamError)

        val terminal = parser()
        terminal.consume("""{"type":"error","error":{"type":"invalid_request_error","message":"bad"}}""")
        assertFalse(terminal.retryableStreamError)
        assertEquals(
            "bad",
            (terminal.streamError as GenerationError.Api).message,
        )
    }

    @Test
    fun `a malformed payload becomes a held parse error`() {
        val parser = parser()
        assertTrue(parser.consume("not json").isEmpty())
        assertTrue(parser.streamError is GenerationError.SseParse)
    }

    @Test
    fun `an unknown frame type is ignored`() {
        val parser = parser()
        assertTrue(parser.consume("""{"type":"ping"}""").isEmpty())
        assertNull(parser.streamError)
        assertFalse(parser.sawTerminalMarker)
    }
}
