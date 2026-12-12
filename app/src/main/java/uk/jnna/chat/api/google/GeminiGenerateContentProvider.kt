package uk.jnna.chat.api.google

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ModelFetchEmptyResultException
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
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
 * Native Gemini provider (`POST {base}/v1beta/models/{model}:streamGenerateContent?alt=sse`).
 *
 * This is a sibling of the OpenAI-compatible providers, not a subclass: the model lives in the path,
 * the key travels in `x-goog-api-key`, search is a `googleSearch` tool and every SSE frame is a whole
 * `GenerateContentResponse`. What it deliberately shares is everything that is not protocol-shaped —
 * the retry budget and delays ([ProviderRetryPolicy]), the termination model ([StreamTermination]),
 * the streamed image registry ([Base64FileRegistry]), the error taxonomy ([GenerationError]) and the
 * downstream event set ([StreamEvent]).
 *
 * The request loop is the same shape as `BaseOpenAiProvider`'s (endpoint candidates → attempt loop →
 * semantic termination → replay only while nothing was surfaced), copied rather than refactored so
 * the shared provider keeps its own semantics untouched.
 */
class GeminiGenerateContentProvider(
    override val name: String,
    override val defaultBaseUrl: String = GEMINI_DEFAULT_BASE_URL,
) : LlmProvider {

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): Flow<StreamEvent> = flow {
        val baseUrl = config.baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
        val endpointUrls = geminiStreamEndpointCandidates(baseUrl, config.modelId)
        try {
            if (endpointUrls.isEmpty()) {
                throw RequestFormatException(name, listOf("no generateContent endpoint for base URL"))
            }
            val capability = ModelThinkingCapabilities.forProvider(
                providerName = name,
                modelId = config.modelId,
                customProtocolWireValue = "google",
            )
            val headers = geminiRequestHeaders(config.apiKey)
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
                    val conversation = convertToGeminiContents(
                        messages = resolvedRequest.messages,
                        systemPrompt = resolvedRequest.systemPrompt,
                        includeImages = config.includeImages,
                        base64Files = base64Files,
                    )
                    val requestBodyJson = buildGeminiRequestJson(config, conversation, capability)
                    requireValidSerializedRequest(
                        provider = name,
                        body = requestBodyJson,
                        requiredArrayFields = setOf("contents"),
                    )
                    val streamingRequest = base64Files.prepare(requestBodyJson)
                    DebugLog.d(
                        "AgoraAPI",
                        "[$name] request transport=generateContent model=${config.modelId} " +
                            "contents=${conversation.contents.size} " +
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
                            val termination = consumeGenerateContentStream(handle, config) { emit(it) }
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
                            val quotaGone = isExhaustedGeminiQuota(handle.code, errorRaw)
                            if (quotaGone) {
                                // Fail fast: no other candidate and no further attempt can succeed,
                                // and every extra request is one more the exhausted project pays for.
                                DebugLog.e("AgoraAPI", "[$name] HTTP ${handle.code}; quota exhausted, not retrying")
                                emit(
                                    StreamEvent.Error(
                                        providerHttpError(handle.code, errorRaw).withEndpointHint(
                                            handle.code,
                                            endpointUrls,
                                        ),
                                    ),
                                )
                                finished = true
                            } else if (endpointIndex + 1 < endpointUrls.size) {
                                DebugLog.w(
                                    "AgoraAPI",
                                    "[$name] HTTP ${handle.code}; trying endpoint candidate " +
                                        "${endpointIndex + 2}/${endpointUrls.size}",
                                )
                                endpointIndex++
                                continue
                            } else {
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
     * A `finishReason` on any frame is the only proof of completion; socket EOF is produced
     * identically by a clean finish and by a relay cutting the connection between frames.
     */
    private suspend fun consumeGenerateContentStream(
        handle: HttpClient.StreamHandle,
        config: ProviderConfig,
        emit: suspend (StreamEvent) -> Unit,
    ): StreamTermination {
        val parser = GeminiStreamParser(name)
        var timedOut = false
        var responseBodyReadError: GenerationError? = null
        var consecutiveReadTimeouts = 0
        val pending = StringBuilder()
        var sawFrame = false
        var surfacedAnything = false

        suspend fun flushPayload(payload: String) {
            if (payload.isBlank()) return
            parser.consume(payload).forEach { event ->
                surfacedAnything = true
                emit(event)
            }
            persistInlineImages(parser, config, surfacedAnything) { event ->
                surfacedAnything = true
                emit(event)
            }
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
                // `event:` / `:` comments carry no payload; the JSON inside `data:` decides.
                else -> Unit
            }
            if (parser.streamError != null || parser.sawTerminalMarker) break
        }
        if (pending.isNotEmpty() && !timedOut && responseBodyReadError == null) {
            flushPayload(pending.toString())
        }
        // A frame that closed the stream can still be carrying the picture: drain what is left.
        persistInlineImages(parser, config, surfacedAnything) { event ->
            surfacedAnything = true
            emit(event)
        }
        parser.flushPendingUsage().forEach { emit(it) }

        if (!currentCoroutineContext().isActive) {
            throw CancellationException("Gemini stream cancelled")
        }
        return parser.termination(
            timedOut = timedOut,
            responseBodyReadError = responseBodyReadError,
        )
    }

    /**
     * Writes the image parts of a chat-integrated reply and announces each one as the pipeline's own
     * [StreamEvent.ImageGenerated] — the same event the standalone image endpoint emits, so the card,
     * the viewer and the ownership release need no second code path.
     *
     * A part that cannot be decoded or written is never silently dropped: when nothing else has been
     * surfaced the stream fails with the reason, otherwise the failure is logged and the rest of the
     * answer survives — an error event after visible text would discard the text too.
     */
    private suspend fun persistInlineImages(
        parser: GeminiStreamParser,
        config: ProviderConfig,
        surfacedAnything: Boolean,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val store = config.inlineImageStore ?: return
        val owner = config.inlineImageOwner ?: return
        val pendingImages = parser.drainInlineImages()
        if (pendingImages.isEmpty()) return

        pendingImages.forEachIndexed { index, pendingImage ->
            val bytes = runCatching { java.util.Base64.getMimeDecoder().decode(pendingImage.base64) }
                .getOrNull()
            val persisted = bytes?.let {
                runCatching { store.persist(it, owner, pendingImage.mimeType) }.getOrNull()
            }
            if (persisted == null) {
                val reason = "Gemini returned an inline image that could not be stored " +
                    "(${pendingImage.mimeType}, ${pendingImage.base64.length} base64 chars)."
                DebugLog.e("AgoraAPI", "[$name] $reason")
                if (!surfacedAnything) {
                    emit(
                        StreamEvent.Error(
                            GenerationError.Api(
                                code = null,
                                type = "inline_image_persist_failed",
                                message = reason,
                            ),
                        ),
                    )
                }
                return@forEachIndexed
            }
            emit(
                StreamEvent.ImageGenerated(
                    streamKey = INLINE_IMAGE_STREAM_KEY,
                    path = persisted.path,
                    mimeType = persisted.mimeType,
                    sizeBytes = persisted.sizeBytes,
                    width = persisted.width,
                    height = persisted.height,
                    sha256 = persisted.sha256,
                    revisedPrompt = null,
                    index = index,
                ),
            )
        }
    }

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        withContext(Dispatchers.IO) {
            val effectiveBaseUrl = baseUrl?.trimEnd('/')?.ifBlank { null } ?: defaultBaseUrl
            val endpointUrls = geminiModelListEndpointCandidates(effectiveBaseUrl)
            val headers = geminiModelListHeaders(apiKey)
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
        val seenTokens = mutableSetOf<String>()
        var pageUrl = endpointUrl

        repeat(MAX_MODEL_LIST_PAGES) { pageIndex ->
            val page = try {
                val responseText = HttpClient.fetchModelsResponse(pageUrl, headers, providerId = name)
                    .requireModelFetchBody()
                parseGeminiModelPage(responseText)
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

            modelIds += page.ids
            val token = page.nextPageToken ?: return modelIds.sorted()
            if (!seenTokens.add(token)) {
                DebugLog.w(
                    "AgoraAPI",
                    "$name model list repeated a page token; returning ${modelIds.size} models",
                )
                return modelIds.sorted()
            }
            pageUrl = nextGeminiModelPageUrl(endpointUrl, token)
        }

        DebugLog.w(
            "AgoraAPI",
            "$name model list exceeded $MAX_MODEL_LIST_PAGES pages; returning ${modelIds.size} models",
        )
        return modelIds.sorted()
    }

    private companion object {
        const val MAX_MODEL_LIST_PAGES = 50
        const val MAX_CONSECUTIVE_READ_TIMEOUTS = 3

        /** Stream key of the chat-integrated image events; one turn can carry several pictures. */
        const val INLINE_IMAGE_STREAM_KEY = "gemini_inline_image"

        /**
         * Gemini's transient statuses: rate limit, the gateway codes and `500` (INTERNAL). `429` and
         * the gateway codes are the ones the OpenAI-compatible providers already use.
         *
         * `429` is in here only because a per-minute rate limit is worth one more try — see
         * [isExhaustedQuota], which stops the loop when the body says the account's quota is gone.
         */
        val RETRYABLE_STATUS_CODES = setOf(429, 500, 502, 503, 504)
    }
}

/** A 404 with several candidates means the endpoint path was wrong, which the user must see. */
private fun GenerationError.Api.withEndpointHint(
    statusCode: Int,
    endpointUrls: List<String>,
): GenerationError.Api = if (statusCode == 404 && endpointUrls.size > 1) {
    copy(
        message = message + "\nTried ${endpointUrls.joinToString(" and ")}. " +
            "Gemini endpoints usually live at /v1beta/models/{model}:streamGenerateContent.",
    )
} else {
    this
}
