package uk.jnna.chat.api.anthropic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.util.StreamTermination
import uk.jnna.chat.api.util.carriesModelOutput
import uk.jnna.chat.model.CitationPolicy
import uk.jnna.chat.model.TokenUsage

/**
 * Frame parser for one Anthropic Messages SSE stream.
 *
 * The protocol frames by `event:` name and carries a self-describing `type` inside each `data:`
 * payload, so the payload alone decides what happens. Every frame is projected onto the app's
 * existing [StreamEvent] set — no protocol-specific event reaches the pipeline:
 *
 *  - `text_delta`                       → [StreamEvent.TextChunk]
 *  - `thinking_delta` / `signature_delta` → [StreamEvent.ThoughtChunk]
 *  - `tool_use` (+ `input_json_delta`)  → [StreamEvent.ToolCallUpdate] … [StreamEvent.ToolCallRequest]
 *  - `server_tool_use` + `web_search_tool_result` → [StreamEvent.HostedToolCallUpdate] (+ citations)
 *  - `message_delta` / `message_stop`   → usage + terminal marker
 *  - `error`                            → a held [GenerationError] so the retry decision can be made
 *
 * Completion is proven by `message_stop`, never by socket EOF: a relay that cuts the connection at
 * a content-block boundary must be reported as incomplete, which is what [StreamTermination] does
 * with the state collected here.
 */
internal class AnthropicStreamParser(private val providerName: String) {

    private val json = Json { ignoreUnknownKeys = true }
    private val blocks = mutableMapOf<Int, Block>()
    private var latestUsage: TokenUsage? = null
    private var usageEmitted = false

    var producedContent = false
        private set
    var sawTerminalMarker = false
        private set
    var stopReason: String? = null
        private set
    var toolCallInFlight = false
        private set
    var streamError: GenerationError? = null
        private set
    var retryableStreamError = true
        private set

    /** True once a fatal diagnostic has been surfaced to the consumer for this attempt. */
    var alreadyReportedError = false
        private set

    private sealed class Block {
        class Text : Block()
        class Thinking : Block()
        class ToolUse(val id: String, val name: String, val hosted: Boolean) : Block() {
            val arguments = StringBuilder()
        }
        class SearchResult(val toolUseId: String) : Block()
    }

    /** Routes one `data:` payload. Malformed payloads become a held parse error, never a crash. */
    fun consume(payload: String): List<StreamEvent> {
        val root = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        if (root == null) {
            streamError = GenerationError.SseParse(
                rawLine = payload.take(512),
                cause = "Malformed Anthropic SSE payload",
            )
            return emptyList()
        }
        val events = when (root.str("type")) {
            "message_start" -> onMessageStart(root)
            "content_block_start" -> onContentBlockStart(root)
            "content_block_delta" -> onContentBlockDelta(root)
            "content_block_stop" -> onContentBlockStop(root)
            "message_delta" -> onMessageDelta(root)
            "message_stop" -> onMessageStop()
            "error" -> onError(root)
            else -> emptyList()
        }
        if (events.any { it.carriesModelOutput() }) producedContent = true
        return events
    }

    /** Usage that arrived but was never emitted (a stream that ends without `message_delta`). */
    fun flushPendingUsage(): List<StreamEvent> =
        if (usageEmitted) emptyList() else emitUsage()

    fun termination(
        timedOut: Boolean,
        responseBodyReadError: GenerationError?,
    ): StreamTermination = StreamTermination(
        sawTerminalMarker = sawTerminalMarker,
        stopReason = stopReason,
        producedContent = producedContent,
        toolCallInFlight = toolCallInFlight,
        streamError = responseBodyReadError ?: streamError,
        alreadyReportedError = alreadyReportedError,
        timedOut = timedOut,
        retryableStreamError = retryableStreamError && responseBodyReadError == null,
    )

    private fun onMessageStart(root: JsonObject): List<StreamEvent> {
        val message = root.obj("message") ?: return emptyList()
        message.obj("usage")?.let { latestUsage = it.toTokenUsage(previous = latestUsage) }
        return emptyList()
    }

    private fun onContentBlockStart(root: JsonObject): List<StreamEvent> {
        val index = root.int("index") ?: return emptyList()
        val block = root.obj("content_block") ?: return emptyList()
        return when (block.str("type")) {
            "text" -> {
                blocks[index] = Block.Text()
                emptyList()
            }
            "thinking", "redacted_thinking" -> {
                blocks[index] = Block.Thinking()
                emptyList()
            }
            "tool_use" -> {
                val id = block.str("id") ?: "toolu_$index"
                val name = block.str("name").orEmpty()
                blocks[index] = Block.ToolUse(id = id, name = name, hosted = false)
                toolCallInFlight = true
                listOf(
                    StreamEvent.ToolCallUpdate(
                        streamKey = id,
                        id = id,
                        name = name,
                        arguments = "",
                    ),
                )
            }
            "server_tool_use" -> {
                val id = block.str("id") ?: "srvtoolu_$index"
                val name = block.str("name").orEmpty()
                blocks[index] = Block.ToolUse(id = id, name = name, hosted = true)
                listOf(
                    StreamEvent.HostedToolCallUpdate(
                        streamKey = id,
                        name = name,
                        arguments = block.obj("input")?.toString() ?: "{}",
                    ),
                )
            }
            "web_search_tool_result" -> {
                val toolUseId = block.str("tool_use_id").orEmpty()
                blocks[index] = Block.SearchResult(toolUseId)
                hostedSearchResult(toolUseId, block)
            }
            else -> emptyList()
        }
    }

    private fun onContentBlockDelta(root: JsonObject): List<StreamEvent> {
        val index = root.int("index") ?: return emptyList()
        val delta = root.obj("delta") ?: return emptyList()
        val block = blocks[index]
        return when (delta.str("type")) {
            "text_delta" -> delta.str("text")?.takeIf(String::isNotEmpty)
                ?.let { listOf(StreamEvent.TextChunk(it)) } ?: emptyList()

            "thinking_delta" -> delta.str("thinking")?.takeIf(String::isNotEmpty)
                ?.let { listOf(StreamEvent.ThoughtChunk(it)) } ?: emptyList()

            "signature_delta" -> delta.str("signature")?.takeIf(String::isNotEmpty)
                ?.let { listOf(StreamEvent.ThoughtChunk(thought = "", signature = it)) }
                ?: emptyList()

            "input_json_delta" -> {
                val tool = block as? Block.ToolUse ?: return emptyList()
                delta.str("partial_json")?.let { tool.arguments.append(it) }
                val arguments = tool.arguments.toString()
                if (tool.hosted) {
                    listOf(
                        StreamEvent.HostedToolCallUpdate(
                            streamKey = tool.id,
                            name = tool.name,
                            arguments = arguments,
                        ),
                    )
                } else {
                    listOf(
                        StreamEvent.ToolCallUpdate(
                            streamKey = tool.id,
                            id = tool.id,
                            name = tool.name,
                            arguments = arguments,
                        ),
                    )
                }
            }

            "citations_delta" -> citationEvents(delta.obj("citation"))

            else -> emptyList()
        }
    }

    private fun onContentBlockStop(root: JsonObject): List<StreamEvent> {
        val index = root.int("index") ?: return emptyList()
        val block = blocks.remove(index) ?: return emptyList()
        toolCallInFlight = blocks.values.any { it is Block.ToolUse && !it.hosted }
        return when (block) {
            is Block.ToolUse -> if (block.hosted) {
                emptyList()
            } else {
                listOf(
                    StreamEvent.ToolCallRequest(
                        id = block.id,
                        name = block.name,
                        arguments = block.arguments.toString().ifBlank { "{}" },
                        streamKey = block.id,
                    ),
                )
            }
            else -> emptyList()
        }
    }

    private fun onMessageDelta(root: JsonObject): List<StreamEvent> {
        root.obj("delta")?.str("stop_reason")?.let { stopReason = it.lowercase() }
        root.obj("usage")?.let { latestUsage = it.toTokenUsage(previous = latestUsage) }
        return emitUsage()
    }

    private fun onMessageStop(): List<StreamEvent> {
        sawTerminalMarker = true
        return emitUsage()
    }

    private fun onError(root: JsonObject): List<StreamEvent> {
        val error = root.obj("error")
        val type = error?.str("type")
        val message = error?.str("message") ?: "Anthropic stream error"
        streamError = GenerationError.Api(code = type, type = type, message = message)
        // Only the documented transient failures are worth a replay; an explicit terminal error
        // (invalid request, authentication) would fail identically on the next attempt.
        retryableStreamError = type in TRANSIENT_ERROR_TYPES
        return emptyList()
    }

    private fun hostedSearchResult(toolUseId: String, block: JsonObject): List<StreamEvent> {
        val content = block.arr("content")
        val isError = block.str("type") == "web_search_tool_result" &&
            content?.firstOrNull()?.let { (it as? JsonObject)?.str("type") == "web_search_tool_result_error" } == true
        val events = mutableListOf<StreamEvent>()
        content.orEmpty().forEach { element ->
            val entry = element as? JsonObject ?: return@forEach
            if (entry.str("type") != "web_search_result") return@forEach
            CitationPolicy.create(
                provider = providerName.lowercase(),
                kind = "url",
                title = entry.str("title"),
                url = entry.str("url"),
            )?.let { events += StreamEvent.CitationUpdate(it) }
        }
        events += StreamEvent.HostedToolCallUpdate(
            streamKey = toolUseId,
            name = ANTHROPIC_WEB_SEARCH_TOOL_NAME,
            arguments = "{}",
            result = content?.toString() ?: "[]",
            isError = isError,
        )
        return events
    }

    private fun citationEvents(citation: JsonObject?): List<StreamEvent> {
        val source = citation ?: return emptyList()
        val record = CitationPolicy.create(
            provider = providerName.lowercase(),
            kind = "url",
            title = source.str("title"),
            url = source.str("url"),
            excerpt = source.str("cited_text"),
        ) ?: return emptyList()
        return listOf(StreamEvent.CitationUpdate(record))
    }

    private fun emitUsage(): List<StreamEvent> {
        val usage = latestUsage ?: return emptyList()
        usageEmitted = true
        return listOf(StreamEvent.UsageUpdate(usage))
    }

    private companion object {
        val TRANSIENT_ERROR_TYPES = setOf("overloaded_error", "api_error", "rate_limit_error")
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.takeIf(String::isNotEmpty)

private fun JsonObject.int(key: String): Int? = str(key)?.toIntOrNull()

/**
 * Anthropic reports usage in three places (`message_start` input, `message_delta` output, and the
 * cache counters on either), so a later frame is merged onto the earlier one instead of replacing
 * it: an unknown category stays null rather than becoming a false zero.
 */
private fun JsonObject.toTokenUsage(previous: TokenUsage?): TokenUsage? {
    val input = int("input_tokens")
    val output = int("output_tokens")
    val cacheWrite = int("cache_creation_input_tokens")
    val cacheRead = int("cache_read_input_tokens")
    if (input == null && output == null && cacheWrite == null && cacheRead == null) return previous
    val resolvedInput = input ?: previous?.inputTokenCount
    val resolvedOutput = output ?: previous?.outputTokenCount
    val resolvedWrite = cacheWrite ?: previous?.cacheWriteInputTokenCount
    val resolvedRead = cacheRead ?: previous?.cachedInputTokenCount
    val total = listOfNotNull(resolvedInput, resolvedOutput).sum()
    return TokenUsage(
        totalTokenCount = total.coerceAtLeast(0),
        inputTokenCount = resolvedInput,
        cachedInputTokenCount = resolvedRead,
        cacheWriteInputTokenCount = resolvedWrite,
        uncachedInputTokenCount = resolvedInput?.let { total ->
            (total - (resolvedRead ?: 0)).coerceAtLeast(0)
        },
        outputTokenCount = resolvedOutput,
    )
}
