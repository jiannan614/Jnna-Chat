package uk.jnna.chat.api.google

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
 * Frame parser for one Gemini `streamGenerateContent?alt=sse` stream.
 *
 * Unlike Anthropic's typed event frames, every frame here is a whole `GenerateContentResponse`, so
 * one payload can carry answer text, a thought part, grounding metadata, usage and the finish
 * reason at once. Each frame is projected onto the app's existing [StreamEvent] set — no
 * protocol-specific event reaches the pipeline:
 *
 *  - `parts[].text`                    → [StreamEvent.TextChunk]
 *  - `parts[].text` with `thought:true` → [StreamEvent.ThoughtChunk]
 *  - `parts[].functionCall`            → [StreamEvent.ToolCallRequest]
 *  - `groundingMetadata`               → [StreamEvent.CitationUpdate] (+ a hosted-tool segment)
 *  - `usageMetadata`                   → [StreamEvent.UsageUpdate]
 *  - `finishReason` / `promptFeedback.blockReason` / `error` → terminal marker or a held error
 *
 * Completion is proven by `finishReason`, never by socket EOF: a relay that cuts the connection
 * between two frames leaves the socket in exactly the same state as a clean finish, which is what
 * [StreamTermination] turns into an incomplete-stream diagnostic.
 */
internal class GeminiStreamParser(private val providerName: String) {

    private val json = Json { ignoreUnknownKeys = true }

    private var latestUsage: TokenUsage? = null
    private var usageEmitted = false
    private val emittedCitationUrls = mutableSetOf<String>()
    private val emittedFunctionCallKeys = mutableSetOf<String>()
    private val pendingInlineImages = mutableListOf<PendingInlineImage>()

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
    var alreadyReportedError = false
        private set

    /** Routes one `data:` payload. A malformed payload becomes a held parse error, never a crash. */
    fun consume(payload: String): List<StreamEvent> {
        val root = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        if (root == null) {
            streamError = GenerationError.SseParse(
                rawLine = payload.take(512),
                cause = "Malformed Gemini SSE payload",
            )
            return emptyList()
        }
        val events = mutableListOf<StreamEvent>()
        root.field("error")?.let { errorElement ->
            onError(errorElement as? JsonObject)
            return emptyList()
        }
        root.field("promptFeedback")?.let { feedback ->
            (feedback as? JsonObject)?.field("blockReason")?.string()?.let { reason ->
                streamError = GenerationError.Api(
                    code = "BLOCKED",
                    type = "prompt_feedback",
                    message = "Gemini blocked the prompt (blockReason=$reason)",
                )
                retryableStreamError = false
                return emptyList()
            }
        }
        val candidate = (root.field("candidates") as? JsonArray)
            ?.firstOrNull() as? JsonObject
        candidate?.let { events += onCandidate(it) }
        root.field("usageMetadata")?.let { usage ->
            (usage as? JsonObject)?.let { latestUsage = it.toTokenUsage(previous = latestUsage) }
        }
        if (sawTerminalMarker) events += emitUsage()
        if (events.any { it.carriesModelOutput() }) producedContent = true
        // An image part carries no event of its own, but it is model output all the same: without
        // this a stream that drew a picture and said nothing would look empty and be replayed.
        if (pendingInlineImages.isNotEmpty()) producedContent = true
        return events
    }

    /**
     * Image parts collected since the last call, in arrival order. The provider drains them after
     * each frame so the picture lands on disk while the rest of the answer is still streaming.
     */
    fun drainInlineImages(): List<PendingInlineImage> {
        if (pendingInlineImages.isEmpty()) return emptyList()
        return pendingInlineImages.toList().also { pendingInlineImages.clear() }
    }

    /** Usage that arrived but was never emitted (a stream that ends without a finish reason). */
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

    private fun onCandidate(candidate: JsonObject): List<StreamEvent> {
        val events = mutableListOf<StreamEvent>()
        val content = candidate.field("content") as? JsonObject
        (content?.field("parts") as? JsonArray)?.forEach { element ->
            val part = element as? JsonObject ?: return@forEach
            events += onPart(part)
        }
        (candidate.field("groundingMetadata") as? JsonObject)?.let { events += onGrounding(it) }
        candidate.field("finishReason")?.string()?.let { reason ->
            sawTerminalMarker = true
            stopReason = reason.lowercase()
        }
        return events
    }

    private fun onPart(part: JsonObject): List<StreamEvent> {
        val text = part.field("text")?.string().orEmpty()
        val isThought = (part.field("thought") as? JsonPrimitive)?.let {
            it !is JsonNull && it.content.equals("true", ignoreCase = true)
        } == true
        val functionCall = part.field("functionCall") as? JsonObject
        if (functionCall != null) return onFunctionCall(functionCall)

        // The image tiers answer with an inline image part alongside (or instead of) text.
        (part.field("inlineData") as? JsonObject)?.let { inline ->
            val data = inline.field("data")?.string()?.takeIf(String::isNotBlank)
            if (data != null) {
                pendingInlineImages += PendingInlineImage(
                    mimeType = inline.field("mimeType")?.string() ?: DEFAULT_INLINE_MIME_TYPE,
                    base64 = data,
                )
            }
            return emptyList()
        }

        if (text.isEmpty()) return emptyList()
        return if (isThought) {
            listOf(StreamEvent.ThoughtChunk(thought = text))
        } else {
            listOf(StreamEvent.TextChunk(text))
        }
    }

    /**
     * A whole function call arrives in one part. This app never advertises a client callable on this
     * protocol, so a call can only come from a relay; it is surfaced rather than dropped, and the
     * key dedupe stops a frame that repeats the same call from requesting it twice.
     */
    private fun onFunctionCall(functionCall: JsonObject): List<StreamEvent> {
        val name = functionCall.field("name")?.string().orEmpty()
        val arguments = (functionCall.field("args") as? JsonObject)?.toString() ?: "{}"
        val id = functionCall.field("id")?.string()
            ?: uk.jnna.chat.api.util.buildToolCallId(name, arguments)
        if (!emittedFunctionCallKeys.add(id)) return emptyList()
        toolCallInFlight = false
        return listOf(
            StreamEvent.ToolCallUpdate(
                streamKey = id,
                id = id,
                name = name,
                arguments = arguments,
            ),
            StreamEvent.ToolCallRequest(
                id = id,
                name = name,
                arguments = arguments,
                streamKey = id,
            ),
        )
    }

    /**
     * Grounding metadata is repeated on several frames of one answer, so citations are deduplicated
     * by URL and the hosted-tool segment is refreshed rather than appended.
     *
     * `webSearchQueries` is surfaced verbatim: Google's terms require the search suggestions to be
     * shown when grounding is displayed.
     */
    private fun onGrounding(metadata: JsonObject): List<StreamEvent> {
        val events = mutableListOf<StreamEvent>()
        val chunks = metadata.field("groundingChunks") as? JsonArray
        chunks.orEmpty().forEach { element ->
            val chunk = element as? JsonObject ?: return@forEach
            val web = chunk.field("web") as? JsonObject ?: return@forEach
            val url = web.field("uri")?.string() ?: return@forEach
            if (!emittedCitationUrls.add(url)) return@forEach
            CitationPolicy.create(
                provider = providerName.lowercase(),
                kind = "url",
                title = web.field("title")?.string(),
                url = url,
            )?.let { events += StreamEvent.CitationUpdate(it) }
        }
        val queries = (metadata.field("webSearchQueries") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
            .orEmpty()
        if (events.isNotEmpty() || queries.isNotEmpty()) {
            events += StreamEvent.HostedToolCallUpdate(
                streamKey = HOSTED_SEARCH_KEY,
                name = GEMINI_SEARCH_TOOL_NAME,
                arguments = queries.joinToString(prefix = "[", postfix = "]") { "\"$it\"" },
                result = chunks?.toString() ?: "[]",
            )
        }
        return events
    }

    private fun onError(error: JsonObject?) {
        val status = error?.field("status")?.string()
        val code = error?.field("code")?.string()
        val message = error?.field("message")?.string() ?: "Gemini stream error"
        streamError = GenerationError.Api(code = code ?: status, type = status, message = message)
        // Only documented transient states are worth a replay; an invalid request or a bad key
        // would fail identically on the next attempt.
        retryableStreamError = status in TRANSIENT_STATUSES ||
            code?.toIntOrNull() in TRANSIENT_STATUS_CODES
    }

    private fun emitUsage(): List<StreamEvent> {
        val usage = latestUsage ?: return emptyList()
        usageEmitted = true
        return listOf(StreamEvent.UsageUpdate(usage))
    }

    private companion object {
        const val HOSTED_SEARCH_KEY = "gemini_google_search"
        const val DEFAULT_INLINE_MIME_TYPE = "image/png"
        val TRANSIENT_STATUSES = setOf(
            "RESOURCE_EXHAUSTED",
            "UNAVAILABLE",
            "INTERNAL",
            "DEADLINE_EXCEEDED",
        )
        val TRANSIENT_STATUS_CODES = setOf(429, 500, 502, 503, 504)
    }
}

/**
 * One image part of a chat-integrated reply, still base64. Decoding and writing it is the provider's
 * job so the parser stays free of IO.
 */
internal data class PendingInlineImage(
    val mimeType: String,
    val base64: String,
)

private fun JsonObject.field(name: String): JsonElement? {
    if (containsKey(name)) return this[name]
    val snake = buildString {
        name.forEach { char ->
            if (char.isUpperCase()) {
                append('_')
                append(char.lowercaseChar())
            } else {
                append(char)
            }
        }
    }
    return this[snake]
}

private fun JsonElement.string(): String? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.takeIf(String::isNotEmpty)

/**
 * Gemini reports usage once, on the frame that carries it; a later frame replaces the earlier one.
 * An unknown category stays null rather than becoming a false zero.
 */
private fun JsonObject.toTokenUsage(previous: TokenUsage?): TokenUsage? {
    val input = field("promptTokenCount")?.string()?.toIntOrNull()
    val output = field("candidatesTokenCount")?.string()?.toIntOrNull()
    val thoughts = field("thoughtsTokenCount")?.string()?.toIntOrNull()
    val cached = field("cachedContentTokenCount")?.string()?.toIntOrNull()
    val total = field("totalTokenCount")?.string()?.toIntOrNull()
    if (input == null && output == null && thoughts == null && cached == null && total == null) {
        return previous
    }
    return TokenUsage(
        totalTokenCount = (total ?: listOfNotNull(input, output).sum()).coerceAtLeast(0),
        inputTokenCount = input,
        cachedInputTokenCount = cached,
        uncachedInputTokenCount = if (input != null && cached != null) {
            (input - cached).coerceAtLeast(0)
        } else {
            null
        },
        outputTokenCount = output,
        reasoningTokenCount = thoughts,
    )
}
