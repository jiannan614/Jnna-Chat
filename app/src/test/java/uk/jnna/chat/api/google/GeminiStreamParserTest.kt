package uk.jnna.chat.api.google

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.StreamEvent

/** Frame projection of one `streamGenerateContent?alt=sse` stream. */
class GeminiStreamParserTest {

    private fun parser() = GeminiStreamParser("Gemini")

    private fun frame(vararg parts: String): String = buildString {
        append("""{"candidates":[{"content":{"role":"model","parts":[""")
        append(parts.joinToString(","))
        append("""]}}]}""")
    }

    @Test
    fun `a text part becomes a text chunk`() {
        val events = parser().consume(frame("""{"text":"hello"}"""))
        assertEquals(listOf(StreamEvent.TextChunk("hello")), events)
    }

    @Test
    fun `a thought part becomes a thought chunk and never answer text`() {
        val events = parser().consume(
            frame("""{"text":"reasoning","thought":true}""", """{"text":"answer"}"""),
        )
        assertEquals(
            listOf(
                StreamEvent.ThoughtChunk(thought = "reasoning"),
                StreamEvent.TextChunk("answer"),
            ),
            events,
        )
    }

    @Test
    fun `an empty text part produces nothing`() {
        assertTrue(parser().consume(frame("""{"text":""}""")).isEmpty())
    }

    @Test
    fun `a finish reason is the terminal marker and carries the stop reason`() {
        val parser = parser()
        parser.consume("""{"candidates":[{"content":{"parts":[{"text":"hi"}]},"finishReason":"STOP"}]}""")
        assertTrue(parser.sawTerminalMarker)
        assertEquals("stop", parser.stopReason)
        assertTrue(parser.producedContent)
    }

    @Test
    fun `a stream that ends without a finish reason is incomplete and replayable`() {
        val parser = parser()
        parser.consume(frame("""{"text":"partial"}"""))
        val termination = parser.termination(timedOut = false, responseBodyReadError = null)
        assertFalse(termination.sawTerminalMarker)
        // Content already reached the consumer, so a replay would duplicate it.
        assertFalse(termination.isRetryable)
        assertTrue(termination.toError("Gemini") is GenerationError.IncompleteStream)
    }

    @Test
    fun `an empty stream that ends without a finish reason is replayable`() {
        val parser = parser()
        val termination = parser.termination(timedOut = false, responseBodyReadError = null)
        assertTrue(termination.isRetryable)
    }

    @Test
    fun `a token cap stop is reported as truncation and never replayed`() {
        val parser = parser()
        parser.consume("""{"candidates":[{"content":{"parts":[]},"finishReason":"MAX_TOKENS"}]}""")
        val termination = parser.termination(timedOut = false, responseBodyReadError = null)
        assertTrue(termination.truncatedByTokenCap)
        assertFalse(termination.isRetryable)
        assertTrue(termination.toError("Gemini") is GenerationError.OutputTruncated)
    }

    @Test
    fun `usage is emitted with the terminal frame`() {
        val parser = parser()
        val events = parser.consume(
            """
            {"candidates":[{"content":{"parts":[{"text":"hi"}]},"finishReason":"STOP"}],
             "usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":7,"thoughtsTokenCount":3,
             "totalTokenCount":21}}
            """.trimIndent(),
        )
        val usage = events.filterIsInstance<StreamEvent.UsageUpdate>().single().usage
        assertEquals(21, usage.totalTokenCount)
        assertEquals(11, usage.inputTokenCount)
        assertEquals(7, usage.outputTokenCount)
        assertEquals(3, usage.reasoningTokenCount)
    }

    @Test
    fun `pending usage is flushed when no terminal frame arrives`() {
        val parser = parser()
        parser.consume("""{"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":2}}""")
        val flushed = parser.flushPendingUsage()
        assertEquals(1, flushed.size)
        assertTrue(parser.flushPendingUsage().isEmpty())
    }

    @Test
    fun `grounding chunks become citations once and expose the search queries`() {
        val parser = parser()
        val payload = """
            {"candidates":[{"content":{"parts":[{"text":"answer"}]},
              "groundingMetadata":{"webSearchQueries":["who won euro 2024"],
              "groundingChunks":[{"web":{"uri":"https://example.com/a","title":"A"}},
                                 {"web":{"uri":"https://example.com/b","title":"B"}}]}}]}
        """.trimIndent()
        val events = parser.consume(payload)
        assertEquals(2, events.filterIsInstance<StreamEvent.CitationUpdate>().size)
        val hosted = events.filterIsInstance<StreamEvent.HostedToolCallUpdate>().single()
        assertEquals(GEMINI_SEARCH_TOOL_NAME, hosted.name)
        assertTrue(hosted.arguments.contains("who won euro 2024"))

        // The same metadata repeated on a later frame must not duplicate citations.
        val repeat = parser.consume(payload)
        assertTrue(repeat.filterIsInstance<StreamEvent.CitationUpdate>().isEmpty())
    }

    @Test
    fun `an error frame is held and only a transient status is replayable`() {
        val transient = parser()
        transient.consume("""{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"slow down"}}""")
        val heldTransient = requireNotNull(transient.streamError) as GenerationError.Api
        assertEquals("RESOURCE_EXHAUSTED", heldTransient.type)
        assertTrue(transient.retryableStreamError)

        val terminal = parser()
        terminal.consume("""{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"bad request"}}""")
        assertFalse(terminal.retryableStreamError)
        assertTrue(terminal.termination(false, null).toError("Gemini") is GenerationError.Api)
    }

    @Test
    fun `a blocked prompt is terminal`() {
        val parser = parser()
        val events = parser.consume("""{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertTrue(events.isEmpty())
        val error = requireNotNull(parser.streamError) as GenerationError.Api
        assertEquals("BLOCKED", error.code)
        assertFalse(parser.retryableStreamError)
    }

    @Test
    fun `a malformed payload becomes a held parse error instead of a crash`() {
        val parser = parser()
        assertTrue(parser.consume("not json").isEmpty())
        assertTrue(parser.streamError is GenerationError.SseParse)
    }

    @Test
    fun `a function call is surfaced once`() {
        val parser = parser()
        val payload = """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup","args":{"q":"x"}}}]}}]}"""
        val events = parser.consume(payload)
        val request = events.filterIsInstance<StreamEvent.ToolCallRequest>().single()
        assertEquals("lookup", request.name)
        assertEquals("""{"q":"x"}""", request.arguments)
        assertTrue(parser.consume(payload).isEmpty())
        assertNull(parser.streamError)
    }

    @Test
    fun `snake_case response aliases are accepted`() {
        val parser = parser()
        val events = parser.consume(
            """
            {"candidates":[{"content":{"parts":[{"text":"hi"}]},"finish_reason":"STOP"}],
             "usage_metadata":{"prompt_token_count":4,"candidates_token_count":2}}
            """.trimIndent(),
        )
        assertTrue(parser.sawTerminalMarker)
        assertEquals(6, events.filterIsInstance<StreamEvent.UsageUpdate>().single().usage.totalTokenCount)
    }
}
