package uk.jnna.chat.api.video

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.VideoGenerated
import uk.jnna.chat.api.VideoJobUnsettled
import uk.jnna.chat.api.VideoProgress
import uk.jnna.chat.api.providerHttpError
import uk.jnna.chat.api.util.GeneratedVideoStore
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.util.DebugLog

/** One text-to-video request. */
data class VideoGenerationRequest(
    val modelId: String,
    val prompt: String,
    val owner: Any,
    val streamKey: String,
    /** Clip length in seconds. Vendors accept a small set of values; the caller picks a legal one. */
    val seconds: Int = VideoGenerationClient.DEFAULT_SECONDS,
)

/**
 * Network seam, so the whole job model is unit-testable without a socket.
 *
 * Every method returns the raw response instead of throwing on HTTP status: the client decides what
 * a status means, and a test can assert that decision.
 */
interface VideoGenerationTransport {
    fun post(
        url: String,
        body: String,
        contentType: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String? = null,
    ): HttpClient.TextResponse

    fun get(
        url: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String? = null,
    ): HttpClient.TextResponse

    fun getBytes(
        url: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        readTimeoutMillis: Long,
        providerId: String? = null,
    ): ByteArray?
}

/** Production transport: the app's shared OkHttp client, proxy and cleartext guard. */
object HttpVideoGenerationTransport : VideoGenerationTransport {
    override fun post(
        url: String,
        body: String,
        contentType: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String?,
    ): HttpClient.TextResponse = HttpClient.postTextResponse(
        url = url,
        bodyText = body,
        headers = headers,
        callTimeoutMillis = callTimeoutMillis,
        contentType = contentType,
        providerId = providerId,
    )

    override fun get(
        url: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        providerId: String?,
    ): HttpClient.TextResponse =
        HttpClient.fetchModelsResponse(url, headers, callTimeoutMillis, providerId = providerId)

    override fun getBytes(
        url: String,
        headers: Map<String, String>,
        callTimeoutMillis: Long,
        readTimeoutMillis: Long,
        providerId: String?,
    ): ByteArray? =
        HttpClient.getBytes(url, headers, callTimeoutMillis, readTimeoutMillis, providerId = providerId)
}

/**
 * Text-to-video client for the three vendor dialects (决定 G).
 *
 * One job model for all of them: submit → poll → download → persist. The guarantees are the ones the
 * image client already gives, because the pipeline downstream is the same:
 *
 *  - a [VideoGenerated] event is only emitted for bytes that are durable on disk and
 *    ownership-registered;
 *  - any failure — validation, transport, decode, download, persist — surfaces as exactly one
 *    [StreamEvent.Error] and never as a half-finished video;
 *  - the poll ceiling is **not** a failure (决定 Q): a job still pending at the ceiling is reported
 *    as [VideoJobUnsettled] with its job id and poll URL, so the card keeps the job and a later
 *    pass can check on it once. Only a vendor-reported error fails the job;
 *  - a vendor error is surfaced with the vendor's own wording plus its `usage` block when it sends
 *    one, since a failed video job may still be billed.
 */
class VideoGenerationClient(
    private val providerName: String,
    private val baseUrl: String,
    private val apiKey: String,
    private val store: GeneratedVideoStore,
    private val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    private val transport: VideoGenerationTransport = HttpVideoGenerationTransport,
    private val pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
    private val jobCeilingMillis: Long = DEFAULT_JOB_CEILING_MILLIS,
    private val callTimeoutMillis: Long = DEFAULT_CALL_TIMEOUT_MILLIS,
    private val downloadTimeoutMillis: Long = DEFAULT_DOWNLOAD_TIMEOUT_MILLIS,
    private val progressIntervalMillis: Long = DEFAULT_PROGRESS_INTERVAL_MILLIS,
) {

    fun generate(request: VideoGenerationRequest): Flow<StreamEvent> = channelFlow {
        val streamKey = request.streamKey
        val startedAtNanos = System.nanoTime()
        fun elapsedMillis(): Long = (System.nanoTime() - startedAtNanos) / 1_000_000L

        val rejection = validate(request)
        if (rejection != null) {
            send(StreamEvent.Error(rejection))
            return@channelFlow
        }

        send(VideoProgress(streamKey, elapsedMillis(), null))
        val heartbeat = launch {
            while (isActive) {
                delay(progressIntervalMillis)
                send(VideoProgress(streamKey, elapsedMillis(), null))
            }
        }
        try {
            withContext(Dispatchers.IO) {
                runJob(request, startedAtNanos) { event -> send(event) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            send(StreamEvent.Error(failure.toGenerationError()))
        } finally {
            heartbeat.cancel()
        }
    }

    private suspend fun runJob(
        request: VideoGenerationRequest,
        startedAtNanos: Long,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        fun elapsedMillis(): Long = (System.nanoTime() - startedAtNanos) / 1_000_000L
        val vendor = VideoVendor.resolve(vendorFlavor, baseUrl, request.modelId)
        val headers = VideoWire.headers(vendor, apiKey)

        val submitUrl = VideoWire.submitUrl(vendor, baseUrl, request.modelId)
        val (body, contentType) = VideoWire.submitBody(
            vendor = vendor,
            modelId = request.modelId,
            prompt = request.prompt,
            seconds = request.seconds,
        )
        val submitResponse = try {
            transport.post(submitUrl, body, contentType, headers, callTimeoutMillis, providerId = providerName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emit(StreamEvent.Error(failure.toGenerationError()))
            return
        }
        if (!submitResponse.isSuccessful) {
            emit(StreamEvent.Error(submitResponse.toApiError(submitUrl)))
            return
        }
        val handle = VideoWire.readJobHandle(vendor, baseUrl, submitResponse.body)
        if (handle == null) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = null,
                        type = "video_submit_unrecognised",
                        message = "$providerName accepted the video request but returned no job id: " +
                            submitResponse.body.take(300),
                    ),
                ),
            )
            return
        }
        DebugLog.d(
            "AgoraVideo",
            "[$providerName] video job submitted vendor=$vendor id=${handle.jobId}",
        )

        val state = pollUntilSettled(handle, request.streamKey) { elapsed, status ->
            emit(VideoProgress(request.streamKey, elapsed, status))
        }
        // 决定 Q: running out of the local ceiling is not a failure. The job id is still valid and
        // the vendor is still rendering, so the card keeps the job instead of telling the user
        // their money is gone (which is what invites a resubmit that bills them twice).
        val unsettled = state as? VideoJobState.Unsettled
        if (unsettled != null) {
            emit(
                VideoJobUnsettled(
                    streamKey = request.streamKey,
                    jobId = handle.jobId,
                    vendor = handle.vendor.name,
                    pollUrl = handle.pollUrl,
                    modelId = request.modelId,
                    elapsedMs = elapsedMillis(),
                    status = unsettled.status,
                ),
            )
            return
        }
        val succeeded = state as? VideoJobState.Succeeded
        if (succeeded == null) {
            emit(StreamEvent.Error(state.toError(handle)))
            return
        }

        val downloadUrl = succeeded.downloadUrl
            ?: if (vendor == VideoVendor.OPENAI) {
                // OpenAI serves the finished bytes from its own content endpoint.
                "${baseUrl.trimEnd('/')}/videos/${handle.jobId}/content"
            } else {
                null
            }
        if (downloadUrl.isNullOrBlank()) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = null,
                        type = "video_output_missing",
                        message = "$providerName reported the video job as finished but returned no " +
                            "download location (job ${handle.jobId}).",
                    ),
                ),
            )
            return
        }

        val bytes = try {
            transport.getBytes(
                url = downloadUrl,
                headers = VideoWire.downloadHeaders(vendor, apiKey),
                callTimeoutMillis = downloadTimeoutMillis,
                readTimeoutMillis = downloadTimeoutMillis,
                providerId = providerName,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emit(StreamEvent.Error(failure.toGenerationError()))
            return
        }
        if (bytes == null || bytes.isEmpty()) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = null,
                        type = "video_download_failed",
                        message = "The finished video could not be downloaded from $downloadUrl",
                    ),
                ),
            )
            return
        }

        val persisted = try {
            store.persist(bytes, request.owner, GeneratedVideoStore.DEFAULT_MIME_TYPE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            emit(
                StreamEvent.Error(
                    GenerationError.Api(
                        code = null,
                        type = "video_persist_failed",
                        message = "The video could not be stored: ${failure.message}",
                    ),
                ),
            )
            return
        }
        emit(
            VideoGenerated(
                streamKey = request.streamKey,
                path = persisted.path,
                mimeType = persisted.mimeType,
                sizeBytes = persisted.sizeBytes,
                sha256 = persisted.sha256,
                durationSeconds = succeeded.durationSeconds,
                index = 0,
            ),
        )
    }

    /**
     * Polls until the job is settled or the ceiling is reached.
     *
     * The ceiling no longer fails closed (决定 Q): a long clip legitimately outlasts any window a
     * phone can hold open, so an exhausted ceiling returns [VideoJobState.Unsettled] and the job id
     * travels out with it. Only a vendor-reported error is a failure.
     */
    private suspend fun pollUntilSettled(
        handle: VideoJobHandle,
        streamKey: String,
        onTick: suspend (elapsedMs: Long, status: String?) -> Unit,
    ): VideoJobState {
        val startedAt = System.currentTimeMillis()
        var lastStatus: String? = null
        while (currentCoroutineContext().isActive) {
            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed >= jobCeilingMillis) {
                return VideoJobState.Unsettled(lastStatus)
            }
            val response = try {
                transport.get(
                          handle.pollUrl,
                          VideoWire.headers(handle.vendor, apiKey),
                          callTimeoutMillis,
                          providerId = providerName,
                      )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                return VideoJobState.Failed("Polling the video job failed: ${failure.message}")
            }
            if (!response.isSuccessful) {
                return VideoJobState.Failed(response.toApiError(handle.pollUrl).message)
            }
            val rawState = VideoWire.readState(handle.vendor, response.body)
            // A vendor that reports the job as failed may still report what it billed for it.
            val state = if (rawState is VideoJobState.Failed) {
                val usage = usageSuffix(response.body)
                if (usage != null) {
                    VideoJobState.Failed("${rawState.message}\nusage: $usage")
                } else {
                    rawState
                }
            } else {
                rawState
            }
            lastStatus = when (state) {
                is VideoJobState.Running -> state.status
                is VideoJobState.Pending -> lastStatus
                else -> lastStatus
            }
            when (state) {
                is VideoJobState.Pending, is VideoJobState.Running -> {
                    onTick(elapsed, lastStatus)
                    delay(pollIntervalMillis)
                }

                else -> return state
            }
        }
        throw CancellationException("Video job cancelled")
    }

    private fun validate(request: VideoGenerationRequest): GenerationError? = when {
        request.prompt.isBlank() ->
            GenerationError.Configuration("A video prompt is required.")
        // 决定 R + 决定 Y: no local opinion about clip length at all. Not a whitelist, and not a
        // range either — the input is integer-shaped in the UI, and whatever the user typed reaches
        // the vendor, whose own 4xx is the answer they read. A local refusal can only ever be wrong
        // (vendors change which lengths they accept), and a refusal that stops the request also
        // stops the user from finding out what the endpoint actually wants.
        apiKey.isBlank() ->
            GenerationError.Configuration("No API key is configured for $providerName.")
        baseUrl.isBlank() ->
            GenerationError.Configuration("No base URL is configured for $providerName.")
        else -> null
    }

    /**
     * The vendor's own error, plus the URL that produced it, plus its `usage` block when the failure
     * carries one — a failed video job may still be billed, and the user is the one who has to argue
     * with the console (决定 G: 错误透出 `usage`).
     */
    private fun HttpClient.TextResponse.toApiError(url: String): GenerationError.Api {
        val base = providerHttpError(code, body)
        val usage = usageSuffix(body)
        return base.copy(message = buildString {
            append(base.message)
            append(" (POST $url)")
            if (usage != null) append("\nusage: $usage")
        })
    }

    private fun usageSuffix(body: String): String? {
        if (body.isBlank()) return null
        val root = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.parseToJsonElement(body)
        }.getOrNull() as? kotlinx.serialization.json.JsonObject ?: return null
        val usage = root["usage"] ?: (root["error"] as? kotlinx.serialization.json.JsonObject)?.get("usage")
        return usage?.toString()?.takeIf { it != "null" }
    }

    private fun VideoJobState?.toError(handle: VideoJobHandle): GenerationError = when (this) {
        is VideoJobState.Failed -> GenerationError.Api(
            code = null,
            type = "video_job_failed",
            message = message,
        )

        // An unsettled job is handled above and never reaches here; kept so the expression stays
        // total without an `else` that would swallow a future state.
        is VideoJobState.Unsettled -> GenerationError.Api(
            code = null,
            type = "video_job_unsettled",
            message = "The video job ${handle.jobId} is still rendering at the vendor.",
        )

        else -> GenerationError.Api(
            code = null,
            type = "video_job_unsettled",
            message = "The video job ${handle.jobId} ended without a result.",
        )
    }

    private fun Throwable.toGenerationError(): GenerationError = when (this) {
        is java.net.SocketTimeoutException -> GenerationError.Timeout
        is java.net.UnknownHostException -> GenerationError.Network(0, "Unknown host")
        is java.net.ConnectException ->
            GenerationError.Network(0, localizedMessage ?: "Connection refused")
        else -> GenerationError.Unknown(this)
    }

    companion object {
        /**
         * 决定 R: quick-pick lengths for UI chips only. Nothing validates against this set any
         * more — the vendor is the authority on what it accepts.
         */
        val SUGGESTED_SECONDS = listOf(4, 6, 8, 12)
        const val DEFAULT_SECONDS = 8

        /** 决定 R + 决定 Y: no local bound is enforced any more; kept as the UI's suggested range. */
        const val MIN_SECONDS = 1
        const val MAX_SECONDS = 60

        /** 决定 G + Q: 15 s between polls, 30 minutes before the local pass gives up waiting. */
        const val DEFAULT_POLL_INTERVAL_MILLIS: Long = 15_000L
        const val DEFAULT_JOB_CEILING_MILLIS: Long = 30 * 60_000L

        const val DEFAULT_CALL_TIMEOUT_MILLIS: Long = 120_000L
        const val DEFAULT_DOWNLOAD_TIMEOUT_MILLIS: Long = 300_000L
        const val DEFAULT_PROGRESS_INTERVAL_MILLIS: Long = 5_000L
    }
}
