package uk.jnna.chat.api.google

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import uk.jnna.chat.api.BaseUrlResolver

/**
 * Gemini `generateContent` protocol constants plus endpoint / header construction.
 *
 * The native protocol is not an OpenAI dialect: the model is part of the **path**
 * (`/v1beta/models/{model}:streamGenerateContent`), authentication is an `x-goog-api-key` header,
 * search is a `googleSearch` tool rather than a body flag, and the stream is `alt=sse` frames that
 * each carry a whole `GenerateContentResponse`. Nothing here is derived from the OpenAI-compatible
 * helpers, because `Bearer` + `/chat/completions` would be rejected outright.
 */

/** Documented API version. `v1beta` is the version the official REST examples use. */
internal const val GEMINI_API_VERSION = "v1beta"

internal const val GEMINI_DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"

/** Server-side grounding. The tool object carries no configuration on this protocol. */
internal const val GEMINI_SEARCH_TOOL_NAME = "googleSearch"

/** Which thinking field a model family accepts. The two are mutually exclusive on the wire. */
internal enum class GeminiThinkingForm {
    /** Gemini 2.5 and older: `thinkingBudget` (0 disables, -1 is dynamic). */
    BUDGET,

    /** Gemini 3 and newer: `thinkingLevel`. `thinkingBudget` is deprecated and can 400. */
    LEVEL,
}

/**
 * Thinking form for one model id.
 *
 * The split is by documented family, not by a live capability probe: `thinking_level` on a 2.5 model
 * is an error, and `thinking_budget` on a Gemini 4 model is a hard 400. Anything that is not a 3.x
 * or 4.x id keeps the budget form, which is what every pre-3 model documents.
 */
internal fun geminiThinkingForm(modelId: String): GeminiThinkingForm {
    val model = modelId.trim().lowercase().removePrefix("models/")
    val isLevelFamily = model.startsWith("gemini-3") ||
        model.startsWith("gemini-4") ||
        model.contains("/gemini-3") ||
        model.contains("/gemini-4")
    return if (isLevelFamily) GeminiThinkingForm.LEVEL else GeminiThinkingForm.BUDGET
}

/** Headers for one streaming `generateContent` request. */
internal fun geminiRequestHeaders(apiKey: String): Map<String, String> {
    val headers = linkedMapOf(
        "Content-Type" to "application/json",
        "Accept" to "text/event-stream",
    )
    // The key travels in a header rather than a `?key=` query parameter so it never lands in a URL
    // log, a proxy access log or a crash report.
    if (apiKey.isNotBlank()) headers["x-goog-api-key"] = apiKey
    return headers
}

/** Headers for `GET /v1beta/models`; the list endpoint takes the same key header. */
internal fun geminiModelListHeaders(apiKey: String): Map<String, String> =
    if (apiKey.isBlank()) emptyMap() else mapOf("x-goog-api-key" to apiKey)

/**
 * Streaming endpoint candidates for one model.
 *
 * A user may paste any of the shapes this protocol is reached through: a bare host
 * (`https://generativelanguage.googleapis.com`), a versioned base (`.../v1beta`), the models
 * collection (`.../v1beta/models`), a single model path (`.../v1beta/models/gemini-3-pro`) or the
 * full endpoint (`...:streamGenerateContent`). The full endpoint is reused as written, a path that
 * already names the model only gains the method, and a bare host gets the documented version with
 * `v1` as the fallback candidate.
 *
 * `alt=sse` is mandatory for a stream: without it the response is a JSON array delivered at the
 * very end, which this pipeline cannot consume incrementally.
 */
internal fun geminiStreamEndpointCandidates(baseUrl: String, modelId: String): List<String> {
    val path = geminiEndpointPath(baseUrl)
    val model = modelId.trim().removePrefix("models/").trim('/')
    if (path.isBlank() || model.isBlank()) return emptyList()

    val withoutMethod = path.substringBeforeMethod()
    val modelPath = when {
        withoutMethod.endsWith("/models/$model") -> withoutMethod
        withoutMethod.endsWith("/models") -> "$withoutMethod/$model"
        BaseUrlResolver.hasVersionSegment(withoutMethod) -> "$withoutMethod/models/$model"
        else -> return listOf(
            streamUrl("$withoutMethod/$GEMINI_API_VERSION/models/$model:$STREAM_METHOD"),
            streamUrl("$withoutMethod/v1/models/$model:$STREAM_METHOD"),
        )
    }
    // The method is part of the path, so it is appended after the model segment rather than
    // replaced: a pasted `:generateContent` endpoint is upgraded to the streaming one.
    return listOf(streamUrl("$modelPath:$STREAM_METHOD"))
}

/** Method segment of the streaming endpoint. */
private const val STREAM_METHOD = "streamGenerateContent"

/**
 * A `429` whose body says the account's quota — not the per-minute rate — is used up.
 *
 * Both arrive as `RESOURCE_EXHAUSTED`, but only this one cannot be waited out: the project has no
 * requests left until the quota window resets or the plan changes. Retrying it burns whatever
 * budget is left against a wall, and the second endpoint candidate shares the same API key and
 * therefore the same quota, so trying `v1` after `v1beta` cannot help either.
 */
internal fun isExhaustedGeminiQuota(statusCode: Int, body: String?): Boolean =
    statusCode == 429 && body != null &&
        (body.contains("exceeded your current quota", ignoreCase = true) ||
            body.contains("check your plan and billing", ignoreCase = true))

/** Model-list endpoint candidates; the list never carries a model or a method. */
internal fun geminiModelListEndpointCandidates(baseUrl: String): List<String> {
    val path = geminiEndpointPath(baseUrl)
    if (path.isBlank()) return emptyList()
    modelsCollectionOf(path)?.let { return listOf(it) }
    return if (BaseUrlResolver.hasVersionSegment(path)) {
        listOf("$path/models")
    } else {
        listOf("$path/$GEMINI_API_VERSION/models", "$path/v1/models")
    }
}

/** Gemini paginates the model list with `pageToken`, not OpenAI's `after`. */
internal fun nextGeminiModelPageUrl(endpointUrl: String, pageToken: String): String =
    endpointUrl.toHttpUrl()
        .newBuilder()
        .addQueryParameter("pageToken", pageToken)
        .build()
        .toString()

/**
 * One page of `GET /v1beta/models`.
 *
 * Parsed by hand rather than with a typed serializer because the endpoint is reached through
 * relays too, and both the documented camelCase spelling and its snake_case proto alias must be
 * accepted; a typed class would silently decode a snake_case page into an empty list.
 */
internal data class GeminiModelPage(
    val ids: List<String>,
    val nextPageToken: String?,
)

private val modelListJson = Json { ignoreUnknownKeys = true }

internal fun parseGeminiModelPage(raw: String): GeminiModelPage {
    val root = modelListJson.parseToJsonElement(raw) as? JsonObject
        ?: return GeminiModelPage(emptyList(), null)
    val models = root.field("models") as? JsonArray
    val ids = models.orEmpty().mapNotNull { element ->
        val entry = element as? JsonObject ?: return@mapNotNull null
        val name = entry.field("name")?.string()?.removePrefix("models/")?.trim()
        if (name.isNullOrBlank()) return@mapNotNull null
        val methods = (entry.field("supportedGenerationMethods") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        // Embedding / retrieval / cached-content models answer the list endpoint but cannot chat.
        if (methods.isNotEmpty() && methods.none { it.equals("generateContent", ignoreCase = true) }) {
            return@mapNotNull null
        }
        name
    }
    return GeminiModelPage(
        ids = ids.distinct(),
        nextPageToken = root.field("nextPageToken")?.string()?.takeIf(String::isNotBlank),
    )
}

/** The endpoint path with any query string dropped; a pasted `?key=` must not become a request. */
private fun geminiEndpointPath(baseUrl: String): String =
    baseUrl.trim().substringBefore('?').trimEnd('/')

/** `.../models` for any URL that already names the collection, one model, or a method. */
private fun modelsCollectionOf(path: String): String? {
    val marker = path.lastIndexOf("/models")
    if (marker < 0) return null
    val tail = path.substring(marker + "/models".length)
    // `.../models`, `.../models/gemini-3-pro`, `.../models/gemini-3-pro:streamGenerateContent`
    if (tail.isNotEmpty() && !tail.startsWith("/") && !tail.startsWith(":")) return null
    return path.substring(0, marker + "/models".length)
}

/**
 * Drops a trailing `:method` from the last path segment.
 *
 * The colon must be searched after the final slash: a bare `substringBefore(':')` would cut the
 * scheme off every URL and leave `https`.
 */
private fun String.substringBeforeMethod(): String {
    val methodIndex = indexOf(':', lastIndexOf('/') + 1)
    return if (methodIndex > 0) substring(0, methodIndex) else this
}

private fun streamUrl(path: String): String = runCatching {
    path.toHttpUrl().newBuilder().addQueryParameter("alt", "sse").build().toString()
}.getOrElse { "$path?alt=sse" }

/** Reads a field under either its documented camelCase name or its snake_case proto alias. */
private fun JsonObject.field(name: String): kotlinx.serialization.json.JsonElement? {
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
    return this[name] ?: this[snake]
}

private fun kotlinx.serialization.json.JsonElement.string(): String? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.takeIf(String::isNotEmpty)
