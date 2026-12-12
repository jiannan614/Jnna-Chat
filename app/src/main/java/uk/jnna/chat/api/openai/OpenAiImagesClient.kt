package uk.jnna.chat.api.openai

import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.openAiAuthHeaders
import uk.jnna.chat.api.openAiEndpointCandidates
import uk.jnna.chat.api.providerHttpError
import uk.jnna.chat.api.util.GeneratedImageStore
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID

/**
 * One image-generation request against an OpenAI-compatible `/images/generations` endpoint.
 *
 * [owner] is the object the persisted files are registered to (see `AttachmentFiles`); the caller
 * decides what owns a generated image, this client only records the claim.
 */
data class OpenAiImagesRequest(
    val modelId: String,
    val prompt: String,
    val count: Int = 1,
    val size: String = DEFAULT_SIZE,
    val owner: Any,
    /** Stable key shared by this request's progress and result events. */
    val streamKey: String = "image_${UUID.randomUUID()}",
) {
    companion object {
        const val DEFAULT_SIZE: String = "1024x1024"
    }
}

/**
 * Network seam of [OpenAiImagesClient]. Public so tests can drive both wire shapes without a
 * socket; production uses [HttpOpenAiImagesTransport].
 */
interface OpenAiImagesTransport {
    fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String? = null,
    ): HttpClient.TextResponse

    /** Raw bytes of a vendor-hosted image URL, or null when the download failed. */
    fun getBytes(
        url: String,
        callTimeoutMillis: Long,
        readTimeoutMillis: Long,
        providerId: String? = null,
    ): ByteArray?
}

/** Delegates to the shared OkHttp client, with image-specific timeouts supplied per call. */
object HttpOpenAiImagesTransport : OpenAiImagesTransport {
    override fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String?,
    ): HttpClient.TextResponse =
        HttpClient.postTextResponse(url, body, headers, callTimeoutMillis, providerId = providerId)

    // No credential headers: a vendor image URL is a pre-signed public link, and forwarding the
    // API key to a third-party host would leak it.
    override fun getBytes(
        url: String,
        callTimeoutMillis: Long,
        readTimeoutMillis: Long,
        providerId: String?,
    ): ByteArray? = HttpClient.getBytes(
        url = url,
        headers = emptyMap(),
        callTimeoutMillis = callTimeoutMillis,
        readTimeoutMillis = readTimeoutMillis,
        providerId = providerId,
    )
}

/**
 * Wire shape of one vendor's image endpoint.
 *
 * The dialect is resolved once, from the provider's [VendorFlavor] — never from a model-name check
 * at a call site. Field names below follow each vendor's documented image API; an unrecognised
 * vendor keeps the plain OpenAI shape.
 */
enum class ImagesWireDialect(
    val countField: String?,
    val sizeField: String?,
    val responseFormatField: String?,
) {
    /** OpenAI and every plain compatible endpoint. */
    OPENAI("n", "size", "response_format"),

    /** Volcengine Ark / Seedream — same OpenAI shape. */
    ARK_SEEDREAM("n", "size", "response_format"),

    /**
     * xAI `grok-imagine-image-*` — same endpoint and same `n` / `response_format`, but the output
     * geometry is `aspect_ratio` + `resolution` and **`size` is explicitly unsupported**, so the
     * app's `WxH` size is translated instead of forwarded. `b64_json` is requested on purpose: the
     * `url` form is a temporary link that would need a second download.
     */
    XAI("n", null, "response_format"),

    /**
     * DashScope / Qwen — same `n` + `size`, but no `response_format`: the compatible endpoint
     * answers with `data[].url`, and asking for `b64_json` is not part of its documented shape.
     */
    DASHSCOPE("n", "size", null),

    /** Zhipu CogView — no per-request count and no response_format; returns `data[].url`. */
    ZHIPU_COGVIEW(null, "size", null),

    /** SiliconFlow — `batch_size` / `image_size`, no response_format; returns `images[].url`. */
    SILICONFLOW("batch_size", "image_size", null);

    companion object {
        fun forFlavor(flavor: VendorFlavor): ImagesWireDialect = when (flavor) {
            VendorFlavor.DOUBAO -> ARK_SEEDREAM
            VendorFlavor.QWEN -> DASHSCOPE
            VendorFlavor.GLM -> ZHIPU_COGVIEW
            VendorFlavor.SILICONFLOW -> SILICONFLOW
            VendorFlavor.XAI -> XAI
            else -> OPENAI
        }
    }
}

/**
 * Text-to-image client for OpenAI-compatible endpoints.
 *
 * Guarantees:
 *  - every `StreamEvent.ImageGenerated` it emits describes bytes that are already durable on disk
 *    and ownership-registered;
 *  - any failure — validation, transport, decode, download, persist — surfaces as exactly one
 *    `StreamEvent.Error` and never as a half-finished image event;
 *  - network and disk work never runs on the UI thread and never holds a lock.
 *
 * Image-to-image is intentionally not implemented (see [edit]).
 */
class OpenAiImagesClient(
    private val providerName: String,
    private val baseUrl: String,
    private val apiKey: String,
    private val store: GeneratedImageStore,
    private val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    private val transport: OpenAiImagesTransport = HttpOpenAiImagesTransport,
    /** Whole-call budget. Deliberately independent of the chat first-token timeout. */
    private val callTimeoutMillis: Long = DEFAULT_CALL_TIMEOUT_MILLIS,
    private val downloadTimeoutMillis: Long = DEFAULT_DOWNLOAD_TIMEOUT_MILLIS,
    private val progressIntervalMillis: Long = DEFAULT_PROGRESS_INTERVAL_MILLIS,
) {

    fun generate(request: OpenAiImagesRequest): Flow<StreamEvent> = channelFlow {
        val streamKey = request.streamKey
        val startedAtNanos = System.nanoTime()
        fun elapsedMillis(): Long = (System.nanoTime() - startedAtNanos) / 1_000_000L

        val rejection = validate(request)
        if (rejection != null) {
            send(StreamEvent.Error(rejection))
            return@channelFlow
        }

        send(StreamEvent.ImageProgress(streamKey, elapsedMillis()))
        val heartbeat = launch {
            while (isActive) {
                delay(progressIntervalMillis)
                send(StreamEvent.ImageProgress(streamKey, elapsedMillis()))
            }
        }
        try {
            withContext(Dispatchers.IO) {
                runRequest(request) { event -> send(event) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            send(StreamEvent.Error(failure.toGenerationError()))
        } finally {
            heartbeat.cancel()
        }
    }

    /** Reserved for image-to-image; this build does not implement it. */
    fun edit(request: OpenAiImagesRequest): Flow<StreamEvent> = flow {
        emit(
            StreamEvent.Error(
                GenerationError.Configuration(
                    "Image-to-image is not supported in this build."
                )
            )
        )
    }

    private suspend fun runRequest(
        request: OpenAiImagesRequest,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val dialect = ImagesWireDialect.forFlavor(
            VendorFlavorResolver.resolve(
                explicit = vendorFlavor,
                baseUrl = baseUrl,
                modelId = request.modelId,
            )
        )
        val body = buildRequestBody(request, dialect)
        val headers = buildMap<String, String> {
            put("Content-Type", "application/json")
            putAll(openAiAuthHeaders(apiKey))
        }
        val endpointUrls = imageEndpointCandidates()
        DebugLog.d(
            "AgoraImages",
            "[$providerName] images request model=${request.modelId} count=${request.count} " +
                "candidates=${endpointUrls.joinToString()}",
        )

        val response = resolveResponse(request, body, headers, emit) ?: return

        val payloads = parseImagePayloads(response.body, request.count, emit) ?: return

        val unannounced = mutableListOf<String>()
        try {
            payloads.forEachIndexed { index, payload ->
                val bytes = payload.resolveBytes(emit) ?: run {
                    discardAll(unannounced, request.owner)
                    return
                }
                val mimeType = GeneratedImageStore.sniffMimeType(bytes)
                    ?: GeneratedImageStore.DEFAULT_MIME_TYPE
                val persisted = store.persist(bytes, request.owner, mimeType)
                unannounced += persisted.path
                emit(
                    StreamEvent.ImageGenerated(
                        streamKey = request.streamKey,
                        path = persisted.path,
                        mimeType = persisted.mimeType,
                        sizeBytes = persisted.sizeBytes,
                        width = persisted.width,
                        height = persisted.height,
                        sha256 = persisted.sha256,
                        revisedPrompt = payload.revisedPrompt,
                        index = index,
                    )
                )
                unannounced.remove(persisted.path)
            }
        } catch (failure: Throwable) {
            // Only images this request has not announced yet are ours to delete; an announced image
            // already belongs to the pipeline downstream.
            discardAll(unannounced, request.owner)
            throw failure
        }
    }

    /**
     * Every URL this base URL could serve an OpenAI-shaped image request from, in order.
     *
     * A 404 is a **path** problem, not a credentials or body problem, and it is the failure a
     * misconfigured base URL produces: a provider saved as `…/api/v1` (DashScope native) or as a
     * relay root has no `images/generations` at all. So a DashScope host also gets its documented
     * compatible path, whatever the saved base URL happens to be.
     */
    private fun imageEndpointCandidates(): List<String> {
        val candidates = openAiEndpointCandidates(
            baseUrl = baseUrl,
            path = IMAGES_PATH,
            retryMissingV1BaseUrl = true,
        ).toMutableList()
        val origin = originOf(baseUrl) ?: return candidates
        if (isDashScope(origin)) {
            val compatible = "$origin$DASHSCOPE_COMPATIBLE_PREFIX/$IMAGES_PATH"
            if (compatible !in candidates) candidates += compatible
        }
        return candidates
    }

    /**
     * Returns the first response that is not a 404, or null after emitting the terminal error.
     *
     * The compatible paths are tried first; only when **all** of them answer 404 does a DashScope
     * host fall back to the native multimodal-generation endpoint, which is the other documented
     * way to call Qwen image models and has a completely different body and response shape.
     */
    private suspend fun resolveResponse(
        request: OpenAiImagesRequest,
        body: String,
        headers: Map<String, String>,
        emit: suspend (StreamEvent) -> Unit,
    ): HttpClient.TextResponse? {
        val tried = mutableListOf<String>()
        for (endpointUrl in imageEndpointCandidates()) {
            tried += endpointUrl
            val response = transport.post(endpointUrl, body, headers, callTimeoutMillis, providerId = providerName)
            if (response.isSuccessful) return response
            if (response.code != HTTP_NOT_FOUND) {
                emit(
                    StreamEvent.Error(
                        providerHttpError(response.code, response.body)
                            .withAttempt(endpointUrl)
                            .withVerificationHint(),
                    ),
                )
                return null
            }
        }
        val nativeUrl = dashScopeNativeUrl()
        if (nativeUrl != null) {
            tried += nativeUrl
            val nativeResponse = transport.post(
                nativeUrl,
                buildDashScopeNativeBody(request),
                headers,
                callTimeoutMillis,
                providerId = providerName,
            )
            if (nativeResponse.isSuccessful) return nativeResponse
            if (nativeResponse.code != HTTP_NOT_FOUND) {
                emit(
                    StreamEvent.Error(
                        providerHttpError(nativeResponse.code, nativeResponse.body).withAttempt(nativeUrl),
                    ),
                )
                return null
            }
        }
        emit(StreamEvent.Error(endpointNotFound(tried)))
        return null
    }

    /** The native DashScope image endpoint for this base URL, or null when it is not DashScope. */
    private fun dashScopeNativeUrl(): String? =
        originOf(baseUrl)?.takeIf(::isDashScope)?.let { it + DASHSCOPE_NATIVE_PATH }

    /**
     * Native DashScope T2I body. Note `size` uses `*` here (`1024*1024`) while the compatible
     * endpoint uses `x` — the same request cannot be sent to both shapes unchanged.
     */
    private fun buildDashScopeNativeBody(request: OpenAiImagesRequest): String = buildJsonObject {
        put("model", request.modelId)
        putJsonObject("input") {
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("text", request.prompt) }
                    }
                }
            }
        }
        putJsonObject("parameters") {
            put("size", request.size.replace('x', '*'))
            put("n", request.count)
            put("prompt_extend", true)
        }
    }.toString()

    /** The failure that must be readable: which URLs were tried, and what to set instead. */
    private fun endpointNotFound(tried: List<String>): GenerationError.Api = GenerationError.Api(
        code = HTTP_NOT_FOUND.toString(),
        type = "image_endpoint_not_found",
        message = "No image endpoint answered on this base URL. Tried: ${tried.joinToString(", ")}. " +
            "For Qwen image models the provider base URL must be " +
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
    )

    private fun GenerationError.Api.withAttempt(url: String): GenerationError.Api =
        copy(message = "$message (POST $url)")

    /**
     * 决定 L：the vendor's own text stays first and untranslated; a one-line Chinese note is appended
     * only when the failure is the documented OpenAI account gate, because that one is otherwise
     * indistinguishable from a wrong key or a bad prompt.
     */
    private fun GenerationError.Api.withVerificationHint(): GenerationError.Api {
        val haystack = listOfNotNull(code, type, message).joinToString(" ").lowercase()
        if (!haystack.contains("verif") && !haystack.contains("organization")) return this
        return copy(message = "$message\n$OPENAI_VERIFICATION_HINT")
    }

    private suspend fun parseImagePayloads(
        rawBody: String,
        requestedCount: Int,
        emit: suspend (StreamEvent) -> Unit,
    ): List<RawImagePayload>? {
        val root = runCatching { JSON.parseToJsonElement(rawBody) as? JsonObject }.getOrNull()
        if (root == null) {
            emit(StreamEvent.Error(invalidResponse("The image endpoint did not return a JSON object.")))
            return null
        }
        val errorObject = root["error"] as? JsonObject
        if (root.containsKey("error")) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = errorObject?.stringOrNull("code"),
                        type = errorObject?.stringOrNull("type") ?: "image_api_error",
                        message = errorObject?.stringOrNull("message")
                            ?: errorObject?.stringOrNull("detail")
                            ?: root["error"].toString(),
                    ).withVerificationHint(),
                )
            )
            return null
        }
        // xAI reports a moderation refusal on a 200: there is no image to show and no error status.
        root.stringOrNull("block_reason")?.takeIf { it.isNotBlank() }?.let { reason ->
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = null,
                        type = "image_blocked",
                        message = "The image request was blocked by moderation (block_reason=$reason).",
                    ),
                ),
            )
            return null
        }
        // Native DashScope failures are flat: {"code":"InvalidApiKey","message":"…"}.
        if (root.containsKey("output").not() && root.containsKey("message")) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = root.stringOrNull("code"),
                        type = "image_api_error",
                        message = root.stringOrNull("message") ?: "The image endpoint returned an error.",
                    )
                )
            )
            return null
        }
        val nativeEntries = dashScopeNativeEntries(root)
        if (nativeEntries != null) {
            if (nativeEntries.isEmpty()) {
                emit(StreamEvent.Error(invalidResponse("The image endpoint returned no images.")))
                return null
            }
            if (nativeEntries.size > requestedCount) {
                emit(
                    StreamEvent.Error(
                        invalidResponse(
                            "The image endpoint returned ${nativeEntries.size} images for a request of " +
                                "$requestedCount; refusing to persist more than were paid for."
                        )
                    )
                )
                return null
            }
            return nativeEntries.map { RawImagePayload.Url(it, null) }
        }
        val entries = (root["data"] as? JsonArray) ?: (root["images"] as? JsonArray)
        if (entries == null || entries.isEmpty()) {
            emit(StreamEvent.Error(invalidResponse("The image endpoint returned no images.")))
            return null
        }
        if (entries.size > requestedCount) {
            emit(
                StreamEvent.Error(
                    invalidResponse(
                        "The image endpoint returned ${entries.size} images for a request of " +
                            "$requestedCount; refusing to persist more than were paid for."
                    )
                )
            )
            return null
        }
        val payloads = entries.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val base64 = obj.stringOrNull("b64_json") ?: obj.stringOrNull("b64")
            val url = obj.stringOrNull("url")
            val revisedPrompt = obj.stringOrNull("revised_prompt")
            when {
                !base64.isNullOrBlank() -> RawImagePayload.Base64(base64, revisedPrompt)
                !url.isNullOrBlank() -> RawImagePayload.Url(url, revisedPrompt)
                else -> null
            }
        }
        if (payloads.size != entries.size) {
            emit(
                StreamEvent.Error(
                    invalidResponse("The image endpoint returned an entry with neither b64_json nor url.")
                )
            )
            return null
        }
        return payloads
    }

    /**
     * Native DashScope image URLs: `output.choices[0].message.content[].image`.
     *
     * Returns null when the body is not a native response at all, so the caller falls through to
     * the OpenAI `data` / `images` shapes.
     */
    private fun dashScopeNativeEntries(root: JsonObject): List<String>? {
        val output = root["output"] as? JsonObject ?: return null
        val choices = output["choices"] as? JsonArray ?: return emptyList()
        val message = (choices.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: return emptyList()
        val content = message["content"] as? JsonArray ?: return emptyList()
        return content.mapNotNull { part ->
            (part as? JsonObject)?.stringOrNull("image")?.takeIf { it.isNotBlank() }
        }
    }

    private suspend fun RawImagePayload.resolveBytes(
        emit: suspend (StreamEvent) -> Unit,
    ): ByteArray? = when (this) {
        is RawImagePayload.Base64 -> {
            val decoded = runCatching { BASE64.decode(value) }.getOrNull()
            if (decoded == null || decoded.isEmpty()) {
                emit(
                    StreamEvent.Error(
                        invalidResponse("The image endpoint returned undecodable base64 image data.")
                    )
                )
                null
            } else {
                decoded
            }
        }

        is RawImagePayload.Url -> {
            val downloaded = runCatching {
                transport.getBytes(
                    value,
                    downloadTimeoutMillis,
                    downloadTimeoutMillis,
                    providerId = providerName,
                )
            }.getOrNull()
            if (downloaded == null || downloaded.isEmpty()) {
                emit(
                    StreamEvent.Error(
                        GenerationError.Api(
                            code = null,
                            type = "image_download_failed",
                            message = "Downloading the generated image failed.",
                        )
                    )
                )
                null
            } else {
                downloaded
            }
        }
    }

    private fun discardAll(paths: List<String>, owner: Any) {
        paths.forEach { path -> store.discard(path, owner) }
    }

    private fun validate(request: OpenAiImagesRequest): GenerationError? = when {
        request.modelId.isBlank() ->
            GenerationError.Configuration("No image model is selected.")
        request.prompt.isBlank() ->
            GenerationError.Configuration("An image prompt is required.")
        request.count < 1 ->
            GenerationError.Configuration("An image request needs at least one image.")
        request.count > MAX_IMAGES_PER_REQUEST ->
            GenerationError.Configuration(
                "An image request is limited to $MAX_IMAGES_PER_REQUEST images; " +
                    "${request.count} were requested."
            )
        else -> null
    }

    private fun buildRequestBody(
        request: OpenAiImagesRequest,
        dialect: ImagesWireDialect,
    ): String = buildJsonObject {
        put("model", request.modelId)
        put("prompt", request.prompt)
        dialect.countField?.let { put(it, request.count) }
        dialect.sizeField?.let { put(it, request.size) }
        dialect.responseFormatField?.let { put(it, DEFAULT_RESPONSE_FORMAT) }
        if (dialect == ImagesWireDialect.XAI) {
            // xAI rejects `size`; geometry is an aspect ratio plus a resolution tier.
            put("aspect_ratio", xaiAspectRatio(request.size))
            put("resolution", XAI_RESOLUTION_TIER)
        }
    }.toString()

    /**
     * The app's three protocol sizes expressed as an xAI aspect ratio.
     *
     * `1024x1792` and `1792x1024` are the closest documented ratios `9:16` / `16:9`; anything else
     * (including a size a caller invented) falls back to square rather than being rejected.
     */
    private fun xaiAspectRatio(size: String): String = when (size.trim().lowercase()) {
        "1024x1792", "9:16" -> "9:16"
        "1792x1024", "16:9" -> "16:9"
        else -> "1:1"
    }

    private fun invalidResponse(message: String): GenerationError.Api = GenerationError.Api(
        code = null,
        type = "invalid_image_response",
        message = message,
    )

    private fun Throwable.toGenerationError(): GenerationError = when (this) {
        is SocketTimeoutException -> GenerationError.Timeout
        is ConnectException -> GenerationError.Network(
            statusCode = 0,
            message = "Connection refused",
        )
        is UnknownHostException -> GenerationError.Network(statusCode = 0, message = "Unknown host")
        is IOException -> GenerationError.Network(
            statusCode = 0,
            message = javaClass.simpleName,
        )
        else -> GenerationError.Unknown(this)
    }

    private sealed class RawImagePayload(val revisedPrompt: String?) {
        class Base64(val value: String, revisedPrompt: String?) : RawImagePayload(revisedPrompt)
        class Url(val value: String, revisedPrompt: String?) : RawImagePayload(revisedPrompt)
    }

    companion object {
        const val IMAGES_PATH: String = "images/generations"
        const val MAX_IMAGES_PER_REQUEST: Int = 4
        const val DEFAULT_RESPONSE_FORMAT: String = "b64_json"

        /**
         * xAI's output tier. The app never asks for more than `1024` on its longest edge, so `1k` is
         * the tier that matches it; sending `2k` would silently raise the bill.
         */
        const val XAI_RESOLUTION_TIER: String = "1k"

        /**
         * 决定 L: appended — never substituted — to the vendor's own error text when the failure is
         * OpenAI's documented organization-verification gate for the image models.
         */
        const val OPENAI_VERIFICATION_HINT: String =
            "（提示：OpenAI 生图模型要求账号完成 organization verification，未验证的 key 会返回该错误；" +
                "原始错误见上。）"

        /** DashScope's OpenAI-compatible prefix, added for any DashScope host. */
        const val DASHSCOPE_COMPATIBLE_PREFIX: String = "/compatible-mode/v1"

        /** DashScope's native image endpoint (different body and response shape). */
        const val DASHSCOPE_NATIVE_PATH: String =
            "/api/v1/services/aigc/multimodal-generation/generation"

        /** Image generation routinely needs 30–90 s; never the chat first-token budget. */
        const val DEFAULT_CALL_TIMEOUT_MILLIS: Long = 180_000L
        const val DEFAULT_DOWNLOAD_TIMEOUT_MILLIS: Long = 60_000L
        const val DEFAULT_PROGRESS_INTERVAL_MILLIS: Long = 1_000L

        private const val HTTP_NOT_FOUND = 404

        private val JSON = Json { ignoreUnknownKeys = true }
        private val BASE64 = java.util.Base64.getMimeDecoder()

        /** `scheme://host[:port]`, or null when the base URL is not a URL at all. */
        private fun originOf(url: String): String? = runCatching {
            val uri = java.net.URI(url.trim())
            val scheme = uri.scheme ?: return@runCatching null
            val host = uri.host ?: return@runCatching null
            if (uri.port > 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
        }.getOrNull()

        private fun isDashScope(origin: String): Boolean =
            origin.contains("aliyuncs.com", ignoreCase = true) ||
                origin.contains("dashscope", ignoreCase = true)

        private fun JsonObject.stringOrNull(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    }
}
