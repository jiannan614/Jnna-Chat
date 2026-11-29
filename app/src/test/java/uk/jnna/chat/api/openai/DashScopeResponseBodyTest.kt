package uk.jnna.chat.api.openai

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.OpenAiChoice
import uk.jnna.chat.api.OpenAiDelta
import uk.jnna.chat.api.OpenAiPromptTokensDetails
import uk.jnna.chat.api.OpenAiStreamResponse
import uk.jnna.chat.api.OpenAiUsage
import uk.jnna.chat.api.StreamEvent

/**
 * DashScope (百炼) compatible-mode response bodies, exercised through a real SSE socket so the
 * whole read loop runs: delta projection, terminal detection, the usage-only tail that follows
 * `finish_reason: "stop"`, and the vendor source fields.
 *
 * These are characterisation tests for behaviour that already existed — the request parameters are
 * adapted elsewhere — so that a later change to the shared streaming loop cannot silently drop a
 * Qwen thought block, a chunk's answer text, the final usage, or a source.
 */
class DashScopeResponseBodyTest : OpenAiSseTestFixture() {
    @Test
    fun thoughtAndAnswerInOneChunkSurviveAndUsageLandsAfterStop() {
        withServer(
            terminalGraceMillis = 1_500L,
            response = { socket, _ ->
                // Bailian mixes both fields into the same delta; the reasoning text must not
                // replace the answer or vice versa.
                socket.writeSse(
                    WIRE_JSON.encodeToString(
                        OpenAiStreamResponse(
                            choices = listOf(
                                OpenAiChoice(
                                    index = 0,
                                    delta = OpenAiDelta(reasoningContent = "先想一步", content = "答案甲"),
                                ),
                            ),
                        ),
                    ),
                )
                socket.writeSse(
                    WIRE_JSON.encodeToString(
                        OpenAiStreamResponse(
                            choices = listOf(
                                OpenAiChoice(
                                    index = 0,
                                    delta = OpenAiDelta(reasoningContent = "再想一步", content = "答案乙"),
                                    finishReason = "stop",
                                ),
                            ),
                        ),
                    ),
                )
                // The final chunk carries usage only: `choices: []`, no delta, no `[DONE]` at all.
                socket.writeSse(
                    WIRE_JSON.encodeToString(
                        OpenAiStreamResponse(
                            choices = emptyList(),
                            usage = OpenAiUsage(
                                promptTokens = 120,
                                completionTokens = 30,
                                totalTokens = 150,
                                promptTokensDetails = OpenAiPromptTokensDetails(cachedTokens = 40),
                            ),
                        ),
                    ),
                )
            },
        ) { provider, config, _ ->
            val events = collect(provider, config, timeoutMillis = 5_000L)

            assertEquals(
                "先想一步再想一步",
                events.filterIsInstance<StreamEvent.ThoughtChunk>().joinToString("") { it.thought },
            )
            assertEquals(
                "答案甲答案乙",
                events.filterIsInstance<StreamEvent.TextChunk>().joinToString("") { it.text },
            )
            // Exactly one terminal usage event, carrying the cached breakdown DashScope reports
            // only through `prompt_tokens_details.cached_tokens`.
            val usage = events.filterIsInstance<StreamEvent.UsageUpdate>().single().usage
            assertEquals(150, usage.totalTokenCount)
            assertEquals(30, usage.outputTokenCount)
            assertEquals(40, usage.cachedInputTokenCount)
            assertEquals(80, usage.uncachedInputTokenCount)
            // The usage-only tail must not be read as a malformed stream.
            assertTrue(events.none { it is StreamEvent.Error })
        }
    }

    @Test
    fun searchInfoFillsTheSourceStripWithoutInventingInlineAnchors() {
        withServer(
            terminalGraceMillis = 1_500L,
            providerFactory = { baseUrl ->
                object : BaseOpenAiProvider() {
                    override val name: String = "Qwen"
                    override val defaultBaseUrl: String = baseUrl
                    override val terminalSseGraceMillis: Long = 1_500L
                    override fun retryDelayMillis(attempt: Int): Long = 1L
                }
            },
            response = { socket, _ ->
                socket.writeContentSse("今天杭州多云。")
                val sources =
                    """{"choices":[{"index":0,"delta":{"search_info":{"search_results":[""" +
                        """{"title":"百炼联网搜索文档","url":"https://help.aliyun.com/zh/model-studio/web-search"}""" +
                        """]}}}]}"""
                // Bailian repeats the source block on later chunks; the strip must stay deduped.
                socket.writeSse(sources)
                socket.writeSse(sources)
                socket.writeSse(
                    """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""",
                )
            },
        ) { provider, config, _ ->
            val events = collect(provider, config, timeoutMillis = 5_000L)
            val citations = events.filterIsInstance<StreamEvent.CitationUpdate>().map { it.citation }

            assertEquals(1, citations.size)
            val citation = citations.single()
            assertEquals("https://help.aliyun.com/zh/model-studio/web-search", citation.url)
            assertEquals("百炼联网搜索文档", citation.title)
            // DashScope reports no text offsets, so nothing may be anchored into the answer.
            assertTrue(citation.anchors.isEmpty())
            assertEquals("qwen", citation.provider)
            assertEquals(
                "今天杭州多云。",
                events.filterIsInstance<StreamEvent.TextChunk>().joinToString("") { it.text },
            )
        }
    }
}
