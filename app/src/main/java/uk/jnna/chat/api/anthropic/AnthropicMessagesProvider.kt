package uk.jnna.chat.api.anthropic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ModelFetchEmptyResultException
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.decodeModelFetchResponse
import uk.jnna.chat.api.providerHttpError
import uk.jnna.chat.api.requireModelFetchBody
import uk.jnna.chat.api.resolveRequest
import uk.jnna.chat.api.util.Base64FileRegistry
import uk.jnna.chat.api.util.ProviderRetryPolicy
import uk.jnna.chat.api.util.RequestFormatException
import uk.jnna.chat.api.util.StreamTermination
import uk.jnna.chat.api.util.asRetryableResponseBodyReadError
import uk.jnna.chat.api.util.asRetryableTransportError
import uk.jnna.chat.api.util.requireValidSerializedRequest
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.ModelThinkingCapabilities
import uk.jnna.chat.util.DebugLog
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Native Anthropic Messages provider (`POST {base}/v1/messages`).
 *
 * This is a sibling of the OpenAI-compatible providers, not a subclass: the wire format, the
 * authentication header and the SSE framing are all different, so it implements [LlmProvider]
 * directly. What it deliberately shares is everything that is not protocol-shaped — the retry
 * budget and delays ([ProviderRetryPolicy]), the termination model ([StreamTermination]), the
 * streamed image registry ([Base64FileRegistry]), the error taxonomy ([GenerationError]) and the
 * downstream event set ([StreamEvent]).
 *
 * The request loop is the same shape as `BaseOpenAiProvider`'s (endpoint candidates → attempt loop
 * → semantic termination → replay only while nothing was surfaced), copied rather than refactored
 * so the shared provider keeps its own semantics untouched.
 */
class AnthropicMessagesProvider(
    override val name: String,
    override val defaultBaseUrl: String = ANTHROPIC_DEFAULT_BASE_URL,
) : LlmProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): Flow<StreamEvent> = flow {
        val baseUrl = config.baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
        val endpointUrls = anthropicEndpointCandidates(baseUrl, "messages")
        try {
            if (endpointUrls.isEmpty()) {
                throw RequestFormatException(name, listOf("no Messages endpoint for base URL"))
            }
            val capability = ModelThinkingCapabilities.forProvider(
                providerName = name,
                modelId = config.modelId,
                customProtocolWireValue = "anthropic",
            )
            val headers = anthropicRequestHeaders(config.apiKey, config.anthropicCacheTtl)
            val maxAttempts = ProviderRetryPolicy.MAX_ATTEMPTS
            var attempt = 0
            var finished = false

            while (attempt < maxAttempts && !finished) {
                attempt++
                var endpointIndex = 0
                var retryScheduled = false

                while (endpointIndex < endpointUrls.size && !finished && !retryScheduled) {
                    val endpointUrl = endpointUrls[endpointIndex]
                    val resolvedRequest = config.resolveRequest(messages)
                    val base64Files = Base64FileRegistry()
                    val conversation = convertToAnthropicMessages(
                        messages = resolvedRequest.messages,
                        systemPrompt = resolvedRequest.systemPrompt,
                        includeImages = config.includeImages,
                        base64Files = base64Files,
                        cacheControl = anthropicCacheControl(config),
                    )
                    val requestBodyJson = buildAnthropicRequestJson(config, conversation, capability)
                    requireValidSerializedRequest(
                        provider = name,
                        body = requestBodyJson,
                        requiredStringFields = setOf("model"),
                        requiredArrayFields = setOf("messages"),
                    )
                    val streamingRequest = base64Files.prepare(requestBodyJson)
                    DebugLog.d(
                        "AgoraAPI",
                        "[$name] request transport=messages model=${config.modelId} " +
                            "messages=${conversation.messages.size} " +
                            "search=${config.deepseekWebSearchEnabled}",
                    )
                    val handle = try {
                        if (streamingRequest != null) {
                            HttpClient.streamPostBody(
                                endpointUrl,
                                streamingRequest.body,
                                headers,
                                streamingRequest.diagnosticJson,
                                providerId = name,
                            )
                        } else {
                            HttpClient.streamPost(endpointUrl, requestBodyJson, headers, providerId = name)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val retryable = e.asRetryableTransportError()
                        if (retryable != null && attempt < maxAttempts) {
                            val retryDelayMs = ProviderRetryPolicy.delayMillis(attempt)
                            DebugLog.w(
                                "AgoraAPI",
                                "[$name] Transport failure opening stream on attempt " +
                                    "$attempt/$maxAttempts (${e.javaClass.simpleName}), " +
                                    "retrying in ${retryDelayMs}ms",
                            )
                            emit(StreamEvent.Retrying(attempt, ProviderRetryPolicy.MAX_RETRIES))
                            delay(retryDelayMs)
                            retryScheduled = true
                            continue
                        }
                        throw e
                    }
                    try {
                        if (handle.code == 200) {
                            val termination = consumeMessagesStream(handle) { emit(it) }
                            DebugLog.d(
                                "AgoraSSE",
                                "[$name] stream_end ${termination.describe()} " +
                                    "attempt=$attempt/$maxAttempts",
                            )
                            if (termination.isRetryable && attempt < maxAttempts) {
                                DebugLog.w(
                                    "AgoraAPI",
                                    "[$name] Incomplete stream on attempt $attempt/$maxAttempts, retrying",
                                )
                                emit(StreamEvent.Retrying(attempt, ProviderRetryPolicy.MAX_RETRIES))
                                delay(ProviderRetryPolicy.delayMillis(attempt))
                                retryScheduled = true
                            } else {
                                termination.toError(name)?.let { emit(StreamEvent.Error(it)) }
                                finished = true
                            }
                        } else {
                            val errorRaw = handle.errorBody.orEmpty()
                            if (endpointIndex + 1 < endpointUrls.size) {
                                DebugLog.w(
                                    "AgoraAPI",
                                    "[$name] HTTP ${handle.code}; trying endpoint candidate " +
                                        "${endpointIndex + 2}/${endpointUrls.size}",
                                )
                                endpointIndex++
                                continue
                            }
                            DebugLog.e("AgoraAPI", "[$name] HTTP ${handle.code}")
                            if (
                                ProviderRetryPolicy.shouldRetryHttp(
                                    handle.code,
                                    errorRaw,
                                    RETRYABLE_STATUS_CODES,
                                ) && attempt < maxAttempts
                            ) {
                                emit(StreamEvent.Retrying(attempt, ProviderRetryPolicy.MAX_RETRIES))
                                delay(ProviderRetryPolicy.delayMillis(attempt))
                                retryScheduled = true
                            } else {
                                emit(
                                    StreamEvent.Error(
                                        providerHttpError(handle.code, errorRaw).withEndpointHint(
                                            handle.code,
                                            endpointUrls,
                                        ),
                                    ),
                                )
                                finished = true
                            }
                        }
                    } finally {
                        handle.close()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RequestFormatException) {
            DebugLog.e("AgoraAPI", "[$name] blocked invalid request: ${e.violations.joinToString()}")
            emit(StreamEvent.Error(GenerationError.RequestFormat(name, e.violations.joinToString())))
        } catch (e: SocketTimeoutException) {
            emit(StreamEvent.Error(GenerationError.Timeout))
        } catch (e: ConnectException) {
            emit(
                StreamEvent.Error(
                    GenerationError.Network(
                        statusCode = 0,
                        message = e.localizedMessage ?: "Connection refused",
                    ),
                ),
            )
        } catch (e: UnknownHostException) {
            emit(StreamEvent.Error(GenerationError.Network(statusCode = 0, message = "Unknown host")))
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) {
                emit(StreamEvent.Error(GenerationError.Unknown(e)))
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Consumes one 200 SSE stream and reports HOW it ended.
     *
     * `message_stop` is the only proof of completion; socket EOF is produced identically by a clean
     * finish and by a relay cutting the connection between content blocks.
     */
    private suspend fun consumeMessagesStream(
        handle: HttpClient.StreamHandle,
        emit: suspend (StreamEvent) -> Unit,
    ): StreamTermination {
        val parser = AnthropicStreamParser(name)
        var timedOut = false
        var responseBodyReadError: GenerationError? = null
        var consecutiveReadTimeouts = 0
        val pending = StringBuilder()
        var sawFrame = false

        suspend fun flushPayload(payload: String) {
            if (payload.isBlank()) return
            parser.consume(payload).forEach { event -> emit(event) }
        }

        while (currentCoroutineContext().isActive) {
            val line = try {
                handle.readLine()
            } catch (error: SocketTimeoutException) {
                if (!currentCoroutineContext().isActive) break
                if (++consecutiveReadTimeouts >= MAX_CONSECUTIVE_READ_TIMEOUTS) {
                    timedOut = true
                    break
                }
                continue
            } catch (error: Exception) {
                if (!currentCoroutineContext().isActive) break
                responseBodyReadError = error.asRetryableResponseBodyReadError() ?: throw error
                break
            } ?: break
            consecutiveReadTimeouts = 0

            when {
                line.isBlank() -> {
                    flushPayload(pending.toString())
                    pending.setLength(0)
                    sawFrame = false
                }
                line.startsWith("data:") -> {
                    if (sawFrame) pending.append('\n')
                    pending.append(line.removePrefix("data:").trim())
                    sawFrame = true
                }
                // `event:` / `:` comments carry no payload; the `type` inside `data:` decides.
                else -> Unit
            }
            if (parser.streamError != null || parser.sawTerminalMarker) break
        }
        if (pending.isNotEmpty() && !timedOut && responseBodyReadError == null) {
            flushPayload(pending.toString())
        }
        parser.flushPendingUsage().forEach { emit(it) }

        if (!currentCoroutineContext().isActive) {
            throw CancellationException("Anthropic stream cancelled")
        }
        return parser.termination(
            timedOut = timedOut,
            responseBodyReadError = responseBodyReadError,
        )
    }

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        withContext(Dispatchers.IO) {
            val effectiveBaseUrl = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
            val endpointUrls = anthropicEndpointCandidates(effectiveBaseUrl, "models")
            val headers = anthropicModelListHeaders(apiKey)
            var lastFailure: Exception? = null

            for ((index, endpointUrl) in endpointUrls.withIndex()) {
                try {
                    val models = fetchModelPages(endpointUrl, headers)
                    if (models.isEmpty()) throw ModelFetchEmptyResultException()
                    return@withContext models
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastFailure = error
                    if (index < endpointUrls.lastIndex) {
                        DebugLog.w(
                            "AgoraAPI",
                            "Failed to fetch $name models; trying endpoint candidate " +
                                "${index + 2}/${endpointUrls.size}",
                        )
                    }
                }
            }

            val failure = lastFailure ?: ModelFetchEmptyResultException()
            DebugLog.e(
                "AgoraAPI",
                "Failed to fetch $name models exception=${failure.javaClass.simpleName}",
            )
            throw failure
        }

    private fun fetchModelPages(
        endpointUrl: String,
        headers: Map<String, String>,
    ): List<String> {
        val modelIds = linkedSetOf<String>()
        val seenCursors = mutableSetOf<String>()
        var pageUrl = endpointUrl

        repeat(MAX_MODEL_LIST_PAGES) { pageIndex ->
            val page = try {
                val responseText = HttpClient.fetchModelsResponse(pageUrl, headers, providerId = name)
                    .requireModelFetchBody()
                decodeModelFetchResponse {
                    json.decodeFromString<AnthropicModelListResponse>(responseText)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (pageIndex == 0) throw error
                DebugLog.w(
                    "AgoraAPI",
                    "Stopped paginating $name models after $pageIndex completed pages; " +
                        "returning ${modelIds.size} models",
                )
                return modelIds.sorted()
            }

            modelIds += page.data.map { it.id }
            if (!page.hasMore) return modelIds.sorted()

            val cursor = page.lastId?.takeIf(String::isNotBlank)
                ?: page.data.lastOrNull()?.id?.takeIf(String::isNotBlank)
            if (cursor == null || !seenCursors.add(cursor)) {
                DebugLog.w(
                    "AgoraAPI",
                    "$name model list reported has_more without a usable new cursor; " +
                        "returning ${modelIds.size} models",
                )
                return modelIds.sorted()
            }
            pageUrl = nextAnthropicModelPageUrl(endpointUrl, cursor)
        }

        DebugLog.w(
            "AgoraAPI",
            "$name model list exceeded $MAX_MODEL_LIST_PAGES pages; returning ${modelIds.size} models",
        )
        return modelIds.sorted()
    }

    private companion object {
        const val ANTHROPIC_DEFAULT_BASE_URL = "https://api.anthropic.com"
        const val MAX_MODEL_LIST_PAGES = 50
        const val MAX_CONSECUTIVE_READ_TIMEOUTS = 3

        /**
         * Anthropic adds `500` (internal) and `529` (overloaded) to the statuses worth replaying;
         * `429` and the gateway codes are the ones the OpenAI-compatible providers already use.
         */
        val RETRYABLE_STATUS_CODES = setOf(429, 500, 502, 503, 504, 529)
    }
}

@Serializable
private data class AnthropicModelListResponse(
    val data: List<AnthropicModelEntry> = emptyList(),
    @kotlinx.serialization.SerialName("has_more") val hasMore: Boolean = false,
    @kotlinx.serialization.SerialName("last_id") val lastId: String? = null,
)

@Serializable
private data class AnthropicModelEntry(
    val id: String,
    @kotlinx.serialization.SerialName("display_name") val displayName: String? = null,
)

/** A 404 with several candidates means the endpoint path was wrong, which the user must see. */
private fun GenerationError.Api.withEndpointHint(
    statusCode: Int,
    endpointUrls: List<String>,
): GenerationError.Api = if (statusCode == 404 && endpointUrls.size > 1) {
    copy(
        message = message + "\nTried ${endpointUrls.joinToString(" and ")}. " +
            "Anthropic Messages endpoints usually live at /v1/messages.",
    )
} else {
    this
}
