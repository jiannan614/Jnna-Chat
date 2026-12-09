package uk.jnna.chat.api.anthropic

import okhttp3.HttpUrl.Companion.toHttpUrl
import uk.jnna.chat.api.BaseUrlResolver

/**
 * Anthropic Messages protocol constants plus endpoint / header construction.
 *
 * The native protocol is not an OpenAI dialect: it has its own path (`/v1/messages`), its own
 * authentication header (`x-api-key`) and a mandatory `anthropic-version` header. Nothing here is
 * derived from the OpenAI-compatible helpers, because `Bearer` + `/chat/completions` would be
 * rejected outright.
 */

/** Documented `anthropic-version` value; every Messages feature used by this provider is GA on it. */
internal const val ANTHROPIC_VERSION = "2023-06-01"

/**
 * Beta that enables the extended (`1h`) prompt-cache TTL.
 *
 * `cache_control.ttl` is only accepted with this beta on older deployments; unknown beta values are
 * ignored by the API, so sending it is safe either way and keeps the app's own `1h` setting usable.
 */
internal const val ANTHROPIC_EXTENDED_CACHE_BETA = "extended-cache-ttl-2025-04-11"

/** Server-side web search. Decision H: this version first, no client-executed search round. */
internal const val ANTHROPIC_WEB_SEARCH_TOOL_TYPE = "web_search_20250305"
internal const val ANTHROPIC_WEB_SEARCH_TOOL_NAME = "web_search"
internal const val ANTHROPIC_WEB_SEARCH_MAX_USES = 5

/** Protocol-wide floor: `thinking.budget_tokens` below this is rejected by the API. */
internal const val ANTHROPIC_MIN_BUDGET_TOKENS = 1024

/**
 * `max_tokens` is mandatory and the protocol has no default for it, so a request that carries no
 * output cap of its own uses this value. It must stay above any thinking budget the request sends.
 */
internal const val ANTHROPIC_DEFAULT_MAX_TOKENS = 8192

/**
 * Endpoint candidates for one Messages path.
 *
 * A user may paste any of the three shapes this protocol is reached through: a bare host
 * (`https://api.anthropic.com`), a versioned base (`https://api.anthropic.com/v1`, or a vendor's
 * `/anthropic/v1` compatibility prefix), or the full endpoint
 * (`https://api.xiaomimimo.com/anthropic/v1/messages`). The full endpoint is used verbatim, a
 * versioned base only gets the path, and a bare host gets `/v1/<path>` with the unversioned form as
 * a fallback candidate — the same "try the canonical path, then the bare one" shape the
 * OpenAI-compatible providers use for a missing `/v1`.
 */
internal fun anthropicEndpointCandidates(baseUrl: String, path: String): List<String> {
    val normalized = baseUrl.trim().trimEnd('/')
    val cleanPath = path.trim('/')
    if (normalized.isBlank() || cleanPath.isBlank()) return emptyList()
    if (normalized.endsWith("/$cleanPath")) return listOf(normalized)
    if (BaseUrlResolver.hasVersionSegment(normalized)) return listOf("$normalized/$cleanPath")
    return listOf("$normalized/v1/$cleanPath", "$normalized/$cleanPath")
}

/** Headers for one streaming Messages request. */
internal fun anthropicRequestHeaders(apiKey: String, cacheTtl: String): Map<String, String> {
    val headers = linkedMapOf(
        "Content-Type" to "application/json",
        "Accept" to "text/event-stream",
        "anthropic-version" to ANTHROPIC_VERSION,
    )
    if (apiKey.isNotBlank()) headers["x-api-key"] = apiKey
    if (cacheTtl.trim().lowercase() == "1h") headers["anthropic-beta"] = ANTHROPIC_EXTENDED_CACHE_BETA
    return headers
}

/** Headers for `GET /v1/models`; the list endpoint takes the same key and version headers. */
internal fun anthropicModelListHeaders(apiKey: String): Map<String, String> = buildMap {
    put("anthropic-version", ANTHROPIC_VERSION)
    if (apiKey.isNotBlank()) put("x-api-key", apiKey)
}

/** Anthropic paginates the model list with `after_id`, not OpenAI's `after`. */
internal fun nextAnthropicModelPageUrl(endpointUrl: String, cursor: String): String =
    endpointUrl.toHttpUrl()
        .newBuilder()
        .addQueryParameter("after_id", cursor)
        .build()
        .toString()
