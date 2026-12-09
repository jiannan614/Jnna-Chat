package uk.jnna.chat.api.video

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.data.VendorFlavor

/**
 * The three video dialects this batch ships (design decision: one async job model, three wire shapes).
 *
 * Every vendor is submit → poll → download, but nothing else is shared: the submit path, the body
 * (JSON vs multipart), the job id field, the status vocabulary and the place the finished bytes live
 * all differ. The differences are collected here as data so the client stays one loop, and so a
 * field rename is a one-line change in a unit-tested table instead of a hunt through the client.
 *
 * Snapshot source: the batch document §3 生视频行 (2026-12-09). The response parsing is deliberately
 * tolerant — several fields are read from more than one documented alias — because the exact shape
 * has not been verified against a live key (see §7 真机核实).
 */
enum class VideoVendor {
    /** `POST {base}/videos` (multipart) → `GET {base}/videos/{id}` → `GET {base}/videos/{id}/content`. */
    OPENAI,

    /** `POST {base}/videos/generations` → `GET {base}/videos/{id}` → the URL in the finished job. */
    XAI,

    /** `POST {base}/v1beta/models/{model}:predictLongRunning` → `GET {base}/v1beta/{operation}` → URI. */
    GOOGLE;

    companion object {
        /**
         * Which dialect a request speaks.
         *
         * There is no Google vendor flavour in this app (the Gemini preset is a protocol, not a
         * flavour), so the Veo family is recognised by its host and by the model id — the two things
         * a Veo request cannot hide. Everything unrecognised keeps the OpenAI shape.
         */
        fun resolve(flavor: VendorFlavor, baseUrl: String?, modelId: String): VideoVendor {
            if (flavor == VendorFlavor.XAI) return XAI
            val host = baseUrl?.lowercase().orEmpty()
            val bareModel = modelId.substringAfterLast(':').lowercase()
            if (host.contains("googleapis.com") || bareModel.startsWith("veo")) return GOOGLE
            if (host.contains("api.x.ai")) return XAI
            return OPENAI
        }
    }
}

/** One submitted job, as far as the wire is concerned. */
data class VideoJobHandle(
    val vendor: VideoVendor,
    val jobId: String,
    /** Absolute poll URL. Resolved here so a vendor that returns a full operation name needs no
     *  second opinion about the path. */
    val pollUrl: String,
)

/** What one poll response says. */
sealed class VideoJobState {
    data object Pending : VideoJobState()
    data class Running(val status: String?) : VideoJobState()
    data class Succeeded(
        val downloadUrl: String?,
        val durationSeconds: Double?,
    ) : VideoJobState()

    data class Failed(val message: String) : VideoJobState()

    /**
     * The local poll ceiling ran out while the vendor was still working (design decision).
     *
     * Not a failure and not an error: the job id stays valid, the vendor keeps rendering, and the
     * card keeps the job so a later pass can check on it once. Only a vendor-reported failure is
     * [Failed].
     */
    data class Unsettled(val status: String?) : VideoJobState()
}

object VideoWire {

    private val json = Json { ignoreUnknownKeys = true }

    /** Auth headers for a vendor. Google never takes a Bearer token. */
    fun headers(vendor: VideoVendor, apiKey: String): Map<String, String> = when (vendor) {
        VideoVendor.GOOGLE -> mapOf("x-goog-api-key" to apiKey, "Content-Type" to "application/json")
        else -> mapOf(
            "Authorization" to "Bearer $apiKey",
            "Content-Type" to if (vendor == VideoVendor.OPENAI) {
                "multipart/form-data; boundary=$MULTIPART_BOUNDARY"
            } else {
                "application/json"
            },
        )
    }

    /** Headers for downloading the finished bytes; some vendors sign the URL, others need the key. */
    fun downloadHeaders(vendor: VideoVendor, apiKey: String): Map<String, String> = when (vendor) {
        VideoVendor.GOOGLE -> mapOf("x-goog-api-key" to apiKey)
        else -> mapOf("Authorization" to "Bearer $apiKey")
    }

    fun submitUrl(vendor: VideoVendor, baseUrl: String, modelId: String): String {
        val base = baseUrl.trimEnd('/')
        return when (vendor) {
            VideoVendor.OPENAI -> "$base/videos"
            VideoVendor.XAI -> "$base/videos/generations"
            VideoVendor.GOOGLE -> "$base/v1beta/models/$modelId:predictLongRunning"
        }
    }

    /**
     * Request body plus its content type.
     *
     * OpenAI's submit is `multipart/form-data` (documented); the other two are JSON. A JSON body sent
     * to OpenAI's video endpoint is rejected, so the shape is not negotiable per call site.
     */
    fun submitBody(
        vendor: VideoVendor,
        modelId: String,
        prompt: String,
        seconds: Int,
    ): Pair<String, String> = when (vendor) {
        VideoVendor.OPENAI -> multipartBody(modelId, prompt, seconds) to
            "multipart/form-data; boundary=$MULTIPART_BOUNDARY"

        VideoVendor.XAI -> buildJsonObject {
            put("model", modelId)
            put("prompt", prompt)
            put("duration", seconds)
        }.toString() to "application/json"

        VideoVendor.GOOGLE -> buildJsonObject {
            put(
                "instances",
                buildJsonArray { add(buildJsonObject { put("prompt", prompt) }) },
            )
            put(
                "parameters",
                buildJsonObject {
                    put("durationSeconds", seconds)
                    put("aspectRatio", "16:9")
                },
            )
        }.toString() to "application/json"
    }

    /** Reads the job identity out of a submit response. */
    fun readJobHandle(
        vendor: VideoVendor,
        baseUrl: String,
        responseBody: String,
    ): VideoJobHandle? {
        val root = parse(responseBody) ?: return null
        val jobId = when (vendor) {
            VideoVendor.OPENAI -> root.string("id")
            VideoVendor.XAI -> root.string("request_id") ?: root.string("id")
            VideoVendor.GOOGLE -> root.string("name") ?: (root["operation"] as? JsonObject)?.string("name")
        }?.takeIf { it.isNotBlank() } ?: return null
        val base = baseUrl.trimEnd('/')
        val pollUrl = when (vendor) {
            VideoVendor.OPENAI, VideoVendor.XAI -> "$base/videos/$jobId"
            VideoVendor.GOOGLE -> "$base/v1beta/${jobId.trimStart('/')}"
        }
        return VideoJobHandle(vendor = vendor, jobId = jobId, pollUrl = pollUrl)
    }

    /** Projects one poll response onto [VideoJobState]. */
    fun readState(vendor: VideoVendor, responseBody: String): VideoJobState {
        val root = parse(responseBody) ?: return VideoJobState.Pending
        val error = (root["error"] as? JsonObject) ?: (root["response"] as? JsonObject)
            ?.let { (it["error"] as? JsonObject) }
        if (error != null) {
            return VideoJobState.Failed(error.string("message") ?: error.toString())
        }
        val status = root.string("status") ?: root.string("state")
        val done = (root["done"] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) == true
        val normalized = status?.lowercase()

        if (normalized in FAILED_STATUSES) {
            return VideoJobState.Failed(
                root.string("failure_reason")
                    ?: root.string("error_message")
                    ?: "The video job failed (status=$status).",
            )
        }
        val finished = done || normalized in SUCCESS_STATUSES
        if (!finished) {
            return if (normalized in PENDING_STATUSES || normalized == null) {
                VideoJobState.Pending
            } else {
                VideoJobState.Running(status)
            }
        }
        return VideoJobState.Succeeded(
            downloadUrl = readDownloadUrl(vendor, root),
            durationSeconds = root.double("duration") ?: root.double("durationSeconds")
                ?: (root["video"] as? JsonObject)?.double("duration"),
        )
    }

    /**
     * Where the finished bytes live.
     *
     * OpenAI exposes a content endpoint derived from the job id, which the client builds from the
     * handle; every other vendor returns a URL somewhere in the finished job, under a different key
     * per family, so all documented aliases are tried in order.
     */
    private fun readDownloadUrl(vendor: VideoVendor, root: JsonObject): String? = when (vendor) {
        VideoVendor.OPENAI -> root.string("url") ?: root.string("download_url")
        VideoVendor.XAI -> (root["video"] as? JsonObject)?.string("url")
            ?: root.string("url")
            ?: root.string("video_url")
        VideoVendor.GOOGLE -> googleVideoUri(root)
    }

    private fun googleVideoUri(root: JsonObject): String? {
        val response = root["response"] as? JsonObject
        val containers = listOfNotNull(
            response?.get("generateVideoResponse") as? JsonObject,
            response,
            root,
        )
        containers.forEach { container ->
            listOf("generatedSamples", "generatedVideos", "videos").forEach { key ->
                val first = (container[key] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@forEach
                val video = first["video"] as? JsonObject ?: first
                (video.string("uri") ?: video.string("url"))?.let { return it }
            }
        }
        return null
    }

    private fun multipartBody(modelId: String, prompt: String, seconds: Int): String = buildString {
        append("--$MULTIPART_BOUNDARY\r\n")
        append("Content-Disposition: form-data; name=\"model\"\r\n\r\n")
        append(modelId).append("\r\n")
        append("--$MULTIPART_BOUNDARY\r\n")
        append("Content-Disposition: form-data; name=\"prompt\"\r\n\r\n")
        append(prompt).append("\r\n")
        append("--$MULTIPART_BOUNDARY\r\n")
        append("Content-Disposition: form-data; name=\"seconds\"\r\n\r\n")
        append(seconds).append("\r\n")
        append("--$MULTIPART_BOUNDARY--\r\n")
    }

    private fun parse(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    const val MULTIPART_BOUNDARY = "jnna-video-boundary"

    private val PENDING_STATUSES = setOf("queued", "pending", "submitted", "processing", "starting")
    private val SUCCESS_STATUSES = setOf("completed", "succeeded", "success", "done", "finished")
    private val FAILED_STATUSES = setOf("failed", "error", "cancelled", "canceled", "rejected", "expired")

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.takeIf(String::isNotBlank)

    private fun JsonObject.double(name: String): Double? =
        (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toDoubleOrNull()
}
