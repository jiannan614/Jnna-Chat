package uk.jnna.chat.viewmodel

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import uk.jnna.chat.api.util.GeneratedVideoStore
import uk.jnna.chat.api.video.HttpVideoGenerationTransport
import uk.jnna.chat.api.video.VideoGenerationTransport
import uk.jnna.chat.api.video.VideoJobState
import uk.jnna.chat.api.video.VideoVendor
import uk.jnna.chat.api.video.VideoWire
import uk.jnna.chat.data.local.ChatDao
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.model.ToolVideoAttachment
import uk.jnna.chat.util.DebugLog

/**
 * 决定 Q: a video job that outlived its local pass is checked once when the user comes back.
 *
 * The contract is deliberately narrow:
 *
 *  - **never submits**. A resume only ever polls a job id that already exists at the vendor, so it
 *    cannot spend money the user did not approve;
 *  - **one poll per job per entry**, no loop: this runs on the conversation-open path, and a
 *    spinner that blocks opening a conversation is worse than a card that waits for the next open;
 *  - **still rendering → leave the card exactly as it is**. Nothing is written, so the row keeps
 *    saying "still generating" instead of being flattened into a fake failure;
 *  - **vendor error → the card fails** with the vendor's own wording. That is the only thing that
 *    counts as a failure;
 *  - **finished → download, persist, patch the card**, through the same channel the image bridge
 *    uses, so a message that was deleted meanwhile is never resurrected.
 */
internal class VideoJobResumer(
    private val appContext: Context,
    private val chatDao: ChatDao,
    private val settings: SettingsRepository,
    private val providerRegistry: ProviderRegistry,
    private val patchChannel: ImageMessagePatchChannel,
    private val transport: VideoGenerationTransport = HttpVideoGenerationTransport,
) {

    private val store = GeneratedVideoStore(appContext.filesDir)

    /** Checks every unsettled video card in [conversationId] once. */
    suspend fun resumeConversation(conversationId: String) {
        val pending = withContext(Dispatchers.IO) { collectPending(conversationId) }
        for (job in pending) {
            runCatching { checkOne(job) }
                .onFailure { failure ->
                    // A resume is best-effort by design: a network blip must not turn a running job
                    // into a failure, so nothing is written and the card keeps waiting.
                    DebugLog.e("AgoraVideoResume", "resume failed job=${job.jobId}", failure)
                }
        }
    }

    private data class PendingJob(
        val conversationId: String,
        val messageId: String,
        val jobId: String,
        val vendor: VideoVendor,
        val pollUrl: String,
        val modelId: String,
    )

    private suspend fun collectPending(conversationId: String): List<PendingJob> {
        val found = mutableListOf<PendingJob>()
        var afterId: String? = null
        while (true) {
            val page = chatDao.getConversationMessagesPage(conversationId, afterId, PAGE_SIZE)
            if (page.isEmpty()) break
            for (entity in page) {
                val segments = decodeSegments(entity.toolCallJson)
                for (segment in segments) {
                    if (segment.type != MessageSegmentTypes.GENERATED_VIDEO) continue
                    if (segment.toolState != ToolExecutionStates.BACKGROUND_RUNNING) continue
                    val jobId = segment.toolCallId?.takeIf(String::isNotBlank) ?: continue
                    val args = VideoResumeArgs.decode(segment.toolArgs) ?: continue
                    found += PendingJob(
                        conversationId = conversationId,
                        messageId = entity.id,
                        jobId = jobId,
                        vendor = args.vendor,
                        pollUrl = args.pollUrl,
                        modelId = args.modelId,
                    )
                }
            }
            afterId = page.last().id
            if (page.size < PAGE_SIZE) break
        }
        return found
    }

    private suspend fun checkOne(job: PendingJob) = withContext(Dispatchers.IO) {
        val providerName = providerRegistry.providerForModel(job.modelId)
        val apiKey = settings.resolveActiveKey(providerName).orEmpty()
        if (apiKey.isBlank()) return@withContext

        val response = transport.get(
            url = job.pollUrl,
            headers = VideoWire.headers(job.vendor, apiKey),
            callTimeoutMillis = CALL_TIMEOUT_MILLIS,
            providerId = providerName,
        )
        if (!response.isSuccessful) {
            // The vendor refused the poll itself; that is a vendor error, so the card may fail —
            // but only with the vendor's own wording, never with a guess.
            patchChannel.setJobState(
                conversationId = job.conversationId,
                messageId = job.messageId,
                jobId = job.jobId,
                state = ToolExecutionStates.FAILED,
            )
            return@withContext
        }

        when (val state = VideoWire.readState(job.vendor, response.body)) {
            is VideoJobState.Pending, is VideoJobState.Running, is VideoJobState.Unsettled -> {
                // Still rendering: write nothing at all.
            }

            is VideoJobState.Failed -> {
                patchChannel.upsertJobSegment(
                    conversationId = job.conversationId,
                    messageId = job.messageId,
                    jobId = job.jobId,
                    segment = MessageSegment(
                        type = MessageSegmentTypes.GENERATED_VIDEO,
                        toolCallId = job.jobId,
                        toolState = ToolExecutionStates.FAILED,
                        toolArgs = VideoResumeArgs.encode(job.vendor, job.pollUrl, job.modelId),
                        toolResultText = state.message,
                    ),
                )
            }

            is VideoJobState.Succeeded -> {
                val downloadUrl = state.downloadUrl
                    ?: if (job.vendor == VideoVendor.OPENAI) {
                        val base = providerRegistry.getEffectiveBaseUrl(providerName)
                            ?.trimEnd('/')
                        base?.let { "$it/videos/${job.jobId}/content" }
                    } else {
                        null
                    }
                if (downloadUrl.isNullOrBlank()) return@withContext
                val bytes = transport.getBytes(
                    url = downloadUrl,
                    headers = VideoWire.downloadHeaders(job.vendor, apiKey),
                    callTimeoutMillis = DOWNLOAD_TIMEOUT_MILLIS,
                    readTimeoutMillis = DOWNLOAD_TIMEOUT_MILLIS,
                    providerId = providerName,
                ) ?: return@withContext
                if (bytes.isEmpty()) return@withContext
                val persisted = store.persist(bytes, this@VideoJobResumer, GeneratedVideoStore.DEFAULT_MIME_TYPE)
                val outcome = patchChannel.upsertJobSegment(
                    conversationId = job.conversationId,
                    messageId = job.messageId,
                    jobId = job.jobId,
                    segment = MessageSegment(
                        type = MessageSegmentTypes.GENERATED_VIDEO,
                        toolCallId = job.jobId,
                        toolState = ToolExecutionStates.SUCCEEDED,
                        toolVideos = listOf(
                            ToolVideoAttachment(
                                path = persisted.path,
                                mimeType = persisted.mimeType,
                                sizeBytes = persisted.sizeBytes,
                                sha256 = persisted.sha256,
                                durationSeconds = state.durationSeconds,
                            ),
                        ),
                    ),
                )
                if (outcome == ImageMessagePatchChannel.Outcome.MESSAGE_GONE) {
                    // The row was deleted while the clip was downloading: never leave an orphan file.
                    runCatching { java.io.File(persisted.path).delete() }
                }
            }
        }
    }

    private fun decodeSegments(raw: String?): List<MessageSegment> =
        raw?.takeIf(String::isNotBlank)
            ?.let { runCatching { Json.decodeFromString<List<MessageSegment>>(it) }.getOrNull() }
            .orEmpty()

    private companion object {
        const val PAGE_SIZE = 200
        const val CALL_TIMEOUT_MILLIS = 60_000L
        const val DOWNLOAD_TIMEOUT_MILLIS = 300_000L
    }
}

/**
 * What a resumable video card must remember (决定 Q).
 *
 * It rides in the segment's `toolArgs` as a tiny JSON object instead of a new column: the fields are
 * already serializable, a row written by an older build stays readable, and adding a Room column for
 * a state that only exists between two passes would be a migration for nothing.
 */
internal object VideoResumeArgs {

    data class Resume(
        val vendor: VideoVendor,
        val pollUrl: String,
        val modelId: String,
    )

    fun encode(vendor: VideoVendor, pollUrl: String, modelId: String): String = buildJsonObject {
        put("vendor", JsonPrimitive(vendor.name))
        put("pollUrl", JsonPrimitive(pollUrl))
        put("modelId", JsonPrimitive(modelId))
    }.toString()

    /** Null for anything unreadable — an unparsable card is left alone rather than guessed at. */
    fun decode(raw: String?): Resume? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
        val vendorName = (root["vendor"] as? JsonPrimitive)?.content ?: return null
        val vendor = runCatching { VideoVendor.valueOf(vendorName) }.getOrNull() ?: return null
        val pollUrl = (root["pollUrl"] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) ?: return null
        val modelId = (root["modelId"] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) ?: return null
        return Resume(vendor, pollUrl, modelId)
    }
}
