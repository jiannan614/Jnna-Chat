package uk.jnna.chat.viewmodel

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import uk.jnna.chat.api.ImageMarkup
import uk.jnna.chat.api.ImageOp
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.api.openai.OpenAiImagesClient
import uk.jnna.chat.api.openai.OpenAiImagesRequest
import uk.jnna.chat.api.util.GeneratedImageStore
import uk.jnna.chat.data.ImageGenerationSettings
import uk.jnna.chat.data.ImageGenerationUsage
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.model.ToolImageAttachment
import uk.jnna.chat.model.apiModelName
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.util.AttachmentFiles
import uk.jnna.chat.util.DebugLog
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The §10 bridge: runs the image requests a model asked for in its reply text.
 *
 * Two phases on purpose, because the two halves of the feature have opposite risk profiles:
 *
 * 1. **Settle** — when the assistant row is persisted, the markup is stripped and one card per
 *    request is written through [ImageMessagePatchChannel]. With "ask" on (the default) the card
 *    waits; nothing has been spent yet.
 * 2. **Run** — only after the user confirms (or immediately when "allow" is set) does a job call
 *    the images endpoint. It never touches the Run, the mailbox or the conversation reducer: the
 *    text already settled, and an image arriving late must not reopen a finished generation.
 *
 * Every job is registered in [ImageJobRegistry] before its request goes out, so the card's
 * [取消], a deleted message, a deleted conversation and a conversation switch all cancel it, and
 * a cancelled job deletes the file it may already have written.
 */
internal class ImageBridgeDispatcher(
    private val appContext: Context,
    private val settings: SettingsRepository,
    private val providerRegistry: ProviderRegistry,
    private val patchChannel: ImageMessagePatchChannel,
    private val scope: CoroutineScope,
) {

    /** Jobs waiting for the user's decision; empty when the switch is "allow". */
    private val pending = ConcurrentHashMap<String, PendingJob>()

    /** Arrival order for the dialog queue; a ConcurrentHashMap has none of its own. */
    private val pendingSequence = java.util.concurrent.atomic.AtomicLong(0L)

    val registry = ImageJobRegistry()

    /**
     * §19: the permission ask is a **dialog**, published from memory, never a card in the row.
     *
     * A card lives in the message's columns, and the UI reads those through a topology projection
     * that only selects structural columns — so a card written after the Run settled stayed
     * invisible until the next send rebuilt the list. The ask must be the one thing that never
     * depends on that path: it is a process-wide [StateFlow] the host collects directly.
     */
    private fun refreshRequests() {
        ImageBridgeHolder.setPendingRequests(
            pending.values
                .sortedBy { it.sequence }
                .map { job ->
                    ImageGenerationRequest(
                        jobId = job.jobId,
                        conversationId = job.conversationId,
                        prompt = job.op.prompt,
                        size = job.op.size,
                        modelName = ModelId.parse(job.modelId).apiModelName,
                    )
                },
        )
    }

    /**
     * §16: conversations with an image request **in flight**.
     *
     * A bridged job outlives its Run, so the composer must not send the next message while one is
     * still out: the reply would race the picture and the model would answer as if it never drew.
     * A card still waiting for the user's decision is deliberately **not** counted — nothing has
     * been spent, and locking the composer behind an unanswered prompt reads as a frozen app.
     */
    private val _busyConversations = MutableStateFlow<Set<String>>(emptySet())
    val busyConversations: StateFlow<Set<String>> = _busyConversations.asStateFlow()

    private fun refreshBusy() {
        val busy = registry.liveConversationIds()
        _busyConversations.value = busy
        ImageBridgeHolder.setBusyConversations(busy)
    }

    /** True while [jobId] is waiting for a decision or still running. */
    fun isJobLive(jobId: String): Boolean = pending.containsKey(jobId) || registry.isActive(jobId)

    private val imageSettings = ImageGenerationSettings(appContext)
    private val usage = ImageGenerationUsage(appContext)
    private val store = GeneratedImageStore(appContext.filesDir)

    private data class PendingJob(
        val conversationId: String,
        val messageId: String,
        val jobId: String,
        val op: ImageOp,
        val modelId: String,
        val sequence: Long = 0L,
    )

    /**
     * Phase 1. Call once the assistant row is durably settled, with the **raw** reply text.
     *
     * A no-op in three cases, all of which must stay silent: no markup, no configured image model
     * (§10.5 — the protocol was never injected, so markup can only be a model hallucinating), or
     * the message is already gone.
     *
     * [groupQuota] is non-null for every group member reply, including a group with no image model:
     * that is what keeps a group turn from silently spending the 1:1 default (§10.5).
     */
    suspend fun onMessageSettled(
        conversationId: String,
        messageId: String,
        rawText: String,
        groupQuota: GroupTurnImageQuota? = null,
    ) {
        val ops = ImageMarkup.extractAndStrip(rawText).ops
        if (ops.isEmpty()) return
        val modelId = if (groupQuota != null) {
            if (!groupQuota.enabled) return
            groupQuota.modelId
        } else {
            imageSettings.defaultModelNow() ?: return
        }
        val askFirst = imageSettings.askBeforeGeneratingNow()
        val limit = groupQuota?.maxPerMember ?: MAX_OPS_PER_MESSAGE
        ops.take(limit).forEach { op ->
            // §10.4 后置闸门: the turn's budget is spent here, before any card exists, so a member
            // that lost the race is skipped silently — no card, no prompt, no error.
            if (groupQuota != null && !groupQuota.tryTake()) return
            val jobId = "imgjob_${UUID.randomUUID()}"
            val job = PendingJob(
                conversationId = conversationId,
                messageId = messageId,
                jobId = jobId,
                op = op,
                modelId = modelId,
                sequence = pendingSequence.incrementAndGet(),
            )
            if (askFirst) {
                // §19: no card, no patch — the dialog is published from memory. The row is still
                // checked, so a request whose message was deleted meanwhile never reaches the user.
                if (!patchChannel.messageExists(conversationId, messageId)) return
                pending[jobId] = job
                refreshRequests()
                return@forEach
            }
            val outcome = patchChannel.upsertJobSegment(
                conversationId = conversationId,
                messageId = messageId,
                jobId = jobId,
                segment = segmentFor(job, ToolExecutionStates.RUNNING, null),
            )
            if (outcome == ImageMessagePatchChannel.Outcome.MESSAGE_GONE) return
            start(job)
            refreshBusy()
        }
    }

    /** The user pressed [生成] in the dialog. */
    fun confirm(jobId: String) {
        val job = pending.remove(jobId) ?: return
        refreshRequests()
        start(job)
        refreshBusy()
    }

    /** The user pressed [忽略]: nothing is ever spent and no row is touched (§10.7). */
    fun ignore(jobId: String) {
        val job = pending.remove(jobId) ?: return
        refreshRequests()
        // Old rows may still carry a card from before §19; clearing it is a no-op otherwise.
        scope.launch {
            patchChannel.removeJobSegment(job.conversationId, job.messageId, job.jobId)
        }
    }

    /** The user pressed [取消] on a running card. */
    fun cancel(jobId: String) {
        pending.remove(jobId)
        refreshRequests()
        val target = registry.cancel(jobId) ?: return
        // A fresh coroutine, because the cancelled one can no longer suspend to write anything.
        scope.launch {
            patchChannel.setJobState(
                conversationId = target.conversationId,
                messageId = target.messageId,
                jobId = jobId,
                state = ToolExecutionStates.STOPPED,
            )
        }
        refreshBusy()
    }

    /** Message deleted, conversation deleted, or the user switched conversation. */
    fun cancelConversation(conversationId: String) {
        pending.entries.removeIf { it.value.conversationId == conversationId }
        registry.cancelConversation(conversationId)
        refreshRequests()
        refreshBusy()
    }

    private fun start(job: PendingJob) {
        val startedAt = System.currentTimeMillis()
        val coroutineJob = scope.launch {
            try {
                runJob(job, startedAt)
            } catch (cancelled: CancellationException) {
                // The card is settled by [cancel] from its own coroutine: this one cannot suspend.
                throw cancelled
            } catch (failure: Exception) {
                DebugLog.e("AgoraImageBridge", "image job failed id=${job.jobId}", failure)
                settle(
                    job, ToolExecutionStates.FAILED, null, failure.message,
                    elapsedMs = System.currentTimeMillis() - startedAt,
                )
            } finally {
                registry.complete(job.jobId)
                refreshBusy()
            }
        }
        registry.register(job.conversationId, job.messageId, job.jobId, coroutineJob)
        refreshBusy()
    }

    private suspend fun runJob(job: PendingJob, startedAt: Long) {
        val providerName = providerRegistry.providerForModel(job.modelId)
        val apiKey = settings.resolveActiveKey(providerName).orEmpty()
        val provider = providerRegistry.getInstanceOrNull(providerName)
        val baseUrl = providerRegistry.getEffectiveBaseUrl(providerName)
            ?: provider?.defaultBaseUrl
        if (provider == null || baseUrl.isNullOrBlank() || apiKey.isBlank()) {
            settle(job, ToolExecutionStates.FAILED, null, "Image provider is not configured")
            return
        }
        // A chat-integrated image model has no `images/generations` endpoint at all, so the bridge
        // could only ever answer with a 404. Refuse before the cap is charged: the user is told to
        // select the model directly instead, and nothing is spent on a request that cannot succeed.
        if (ModelImageCapabilityResolver.isChatInlineImageModel(job.modelId)) {
            settle(
                job,
                ToolExecutionStates.FAILED,
                null,
                "This model draws inside the chat reply and cannot be used for a bridged request. " +
                    "Select it as the conversation model and ask there.",
            )
            return
        }
        // The daily cap is charged here, immediately before the request: a job the user cancels
        // later still spent the call, and two confirmations can never both take the last slot.
        val verdict = usage.tryConsume()
        if (verdict is ImageGenerationQuota.Verdict.Rejected) {
            settle(job, ToolExecutionStates.FAILED, null, imageQuotaMessage(appContext, verdict))
            return
        }
        settle(job, ToolExecutionStates.RUNNING, null, null)

        val owner = Any()
        val client = OpenAiImagesClient(
            providerName = providerName,
            baseUrl = baseUrl,
            apiKey = apiKey,
            store = store,
            vendorFlavor = VendorFlavor.AUTO,
        )
        val request = OpenAiImagesRequest(
            modelId = ModelId.parse(job.modelId).apiModelName,
            prompt = job.op.prompt,
            count = 1,
            size = job.op.size,
            owner = owner,
            streamKey = "bridge_${job.jobId}",
        )
        var settled = false
        try {
            client.generate(request).collect { event ->
                when (event) {
                    // The row is already settled, so the heartbeat has nowhere cheap to go; the
                    // card shows the state, not a synthetic percentage.
                    is StreamEvent.ImageProgress -> Unit
                    is StreamEvent.ImageGenerated -> {
                        settled = true
                        settle(
                            job, ToolExecutionStates.SUCCEEDED, event, null, owner,
                            elapsedMs = System.currentTimeMillis() - startedAt,
                        )
                    }
                    is StreamEvent.Error -> {
                        settled = true
                        settle(
                            job, ToolExecutionStates.FAILED, null, event.message, owner,
                            elapsedMs = System.currentTimeMillis() - startedAt,
                        )
                    }
                    else -> Unit
                }
            }
        } finally {
            // Ownership is per job: after the patch (or the failure) nothing may keep the file
            // undeletable, or a deleted message would leak it forever.
            AttachmentFiles.releaseLivePaths(owner)
        }
        if (!settled) {
            settle(
                job, ToolExecutionStates.FAILED, null, "Image request produced no result", owner,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
        }
    }

    private suspend fun settle(
        job: PendingJob,
        state: String,
        event: StreamEvent.ImageGenerated?,
        errorText: String?,
        owner: Any? = null,
        elapsedMs: Long? = null,
    ) {
        val imagePath = event?.path
        val outcome = patchChannel.upsertJobSegment(
            conversationId = job.conversationId,
            messageId = job.messageId,
            jobId = job.jobId,
            segment = segmentFor(job, state, event, errorText, elapsedMs),
            imagePath = imagePath,
        )
        if (outcome == ImageMessagePatchChannel.Outcome.MESSAGE_GONE && imagePath != null) {
            // Invariant 8: the row is gone, so the file has no owner and must not stay on disk.
            if (owner != null) {
                runCatching { store.discard(imagePath, owner) }
            } else {
                runCatching { java.io.File(imagePath.removePrefix("file://")).delete() }
            }
        }
    }

    private fun segmentFor(
        job: PendingJob,
        state: String,
        event: StreamEvent.ImageGenerated?,
        errorText: String? = null,
        elapsedMs: Long? = null,
    ): MessageSegment = MessageSegment(
        type = MessageSegmentTypes.GENERATED_IMAGE,
        content = job.op.prompt,
        toolCallId = job.jobId,
        toolState = state,
        toolArgs = job.op.size,
        // §16: the card keeps its success line after the picture, so the model and the real
        // duration ride on the segment instead of being lost with the in-memory job.
        toolDisplayName = ModelId.parse(job.modelId).apiModelName,
        toolProgress = elapsedMs?.toString(),
        toolImages = event?.let {
            listOf(
                ToolImageAttachment(
                    path = it.path,
                    mimeType = it.mimeType,
                    sizeBytes = it.sizeBytes,
                    width = it.width,
                    height = it.height,
                    sha256 = it.sha256,
                ),
            )
        } ?: emptyList(),
        toolResultText = event?.revisedPrompt ?: errorText,
    )

    private companion object {
        /** One reply may carry several ops; the daily and per-Run caps still apply on top. */
        const val MAX_OPS_PER_MESSAGE = 4
    }
}

/**
 * One image request waiting for the user's decision (§19).
 *
 * Deliberately a plain value with no Room identity: the dialog is rendered from this, so it can
 * never be hidden behind a stale topology projection the way the old card was.
 */
internal data class ImageGenerationRequest(
    val jobId: String,
    val conversationId: String,
    val prompt: String,
    val size: String?,
    val modelName: String,
)

/**
 * Process-wide handle to the dispatcher.
 *
 * UI callbacks (the card's [生成] / [忽略] / [取消]) and deletion paths reach it without threading a
 * new dependency through hosts that are already at the source-size cap. Null means the bridge is
 * not installed, and the card must then show no job buttons at all — a direct image-model Run has
 * its own Stop button.
 */
internal object ImageBridgeHolder {
    @Volatile
    var dispatcher: ImageBridgeDispatcher? = null

    /**
     * §16: conversations with an image request waiting or in flight, mirrored process-wide.
     *
     * The composer has to know this even on the very first composition, before the lazily created
     * dispatcher exists, so the set lives here rather than only on the dispatcher instance.
     */
    private val _busyConversations = MutableStateFlow<Set<String>>(emptySet())
    val busyConversations: StateFlow<Set<String>> = _busyConversations.asStateFlow()

    fun setBusyConversations(value: Set<String>) {
        _busyConversations.value = value
    }

    /**
     * §19: the permission asks, in arrival order. The host shows the first one as a dialog.
     *
     * Published from memory on purpose — see [ImageBridgeDispatcher]: a card written into the row
     * after the Run settled could stay invisible until the next send rebuilt the list.
     */
    private val _pendingRequests = MutableStateFlow<List<ImageGenerationRequest>>(emptyList())
    val pendingRequests: StateFlow<List<ImageGenerationRequest>> = _pendingRequests.asStateFlow()

    fun setPendingRequests(value: List<ImageGenerationRequest>) {
        _pendingRequests.value = value
    }
}
