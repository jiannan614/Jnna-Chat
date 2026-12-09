package uk.jnna.chat.viewmodel

import uk.jnna.chat.model.CitationPolicy
import uk.jnna.chat.model.CitationRecord
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.model.ToolImageAttachment
import uk.jnna.chat.model.ToolVideoAttachment
import uk.jnna.chat.model.toCitationRecord
import uk.jnna.chat.model.toMessageSegment

/**
 * One generation's ordered segment buffer.
 *
 * Segments are the durable streaming format: an answer run, collapsible thinking, provider
 * citations, and image transcriptions are appended in emission order. The overlay owns only that
 * ordering plus live edits; it never executes work or decides a Run transition.
 */
internal class GenerationToolOverlay(
    private val providerName: String,
) {
    private val segments = mutableListOf(MessageSegment(type = "answer"))
    private val citations = mutableListOf<CitationRecord>()

    val size: Int
        get() = segments.size

    fun snapshot(): List<MessageSegment> =
        segments.toList() + citations.map { it.toMessageSegment() }

    fun contentSnapshot(): List<MessageSegment> = segments.toList()

    fun replaceAll(replacement: List<MessageSegment>) {
        segments.clear()
        citations.clear()
        replacement.forEach { segment ->
            if (segment.type == "citation") {
                segment.toCitationRecord()?.let(::upsertCitation)
            } else {
                segments += segment
            }
        }
    }

    fun prependAll(prefix: List<MessageSegment>) {
        if (prefix.isEmpty()) return
        val contentPrefix = prefix.filter { it.type != "citation" }
        prefix.mapNotNull { it.toCitationRecord() }.forEach(::upsertCitation)
        if (contentPrefix.isEmpty()) return
        segments.addAll(0, contentPrefix)
    }

    fun append(segment: MessageSegment) {
        if (segment.type == "citation") {
            segment.toCitationRecord()?.let(::upsertCitation)
        } else {
            appendMergedSegment(segments, segment)
        }
    }

    /**
     * Appends a thinking-style transcription segment (the same type the main transcription
     * stage streams) and returns its index for live updates. Consecutive calls produce
     * consecutive segments, matching the main flow's ordinal labeling.
     */
    fun appendTranscriptionSegment(content: String): Int {
        val index = segments.size
        segments += MessageSegment(type = "transcription", content = content)
        return index
    }

    fun updateTranscriptionSegment(index: Int, content: String) {
        if (index !in segments.indices) return
        segments[index] = segments[index].copy(content = content)
    }

    fun updateLastThoughtMetadata(
        signature: String?,
        signatureProvider: String?,
    ): Boolean {
        val index = segments.indexOfLast { segment -> segment.type == "thought" }
        if (index < 0) return false
        if (signature != null) {
            segments[index] = segments[index].copy(
                signature = signature,
                signatureProvider = signatureProvider,
            )
        }
        return true
    }

    fun upsertCitation(raw: CitationRecord): Boolean {
        val citation = CitationPolicy.normalize(raw) ?: return false
        val index = citations.indexOfFirst { it.sourceId == citation.sourceId }
        if (index < 0) {
            if (citations.size >= CitationPolicy.MAX_SOURCES) return false
            citations += citation
            return true
        }
        val merged = CitationPolicy.merge(citations[index], citation)
        val changed = merged != citations[index]
        citations[index] = merged
        return changed
    }

    /**
     * Live placeholder for one in-flight image job, keyed by the event's stable [streamKey] so a
     * heartbeat updates the same card instead of stacking a new one per tick. [elapsedMs] is the
     * provider's real elapsed time; the UI formats it, never a synthetic percentage.
     */
    fun upsertImageProgress(streamKey: String, elapsedMs: Long) {
        val index = segments.indexOfLast { segment -> segment.isRunningImageJob(streamKey) }
        if (index >= 0) {
            segments[index] = segments[index].copy(toolProgress = elapsedMs.toString())
        } else {
            segments += MessageSegment(
                type = MessageSegmentTypes.GENERATED_IMAGE,
                toolCallId = streamKey,
                toolState = ToolExecutionStates.RUNNING,
                toolProgress = elapsedMs.toString(),
            )
        }
    }

    /**
     * Appends one durable image. The job's placeholder is dropped as soon as its first image
     * lands, so a multi-image job leaves exactly its images behind in arrival order.
     */
    fun appendGeneratedImage(
        streamKey: String,
        attachment: ToolImageAttachment,
        revisedPrompt: String?,
    ) {
        segments.removeAll { segment -> segment.isRunningImageJob(streamKey) }
        segments += MessageSegment(
            type = MessageSegmentTypes.GENERATED_IMAGE,
            toolCallId = streamKey,
            toolState = ToolExecutionStates.SUCCEEDED,
            toolImages = listOf(attachment),
            toolResultText = revisedPrompt?.takeIf(String::isNotBlank),
        )
    }

    /**
     * Settles placeholders for jobs that never produced an image (cancelled or failed pass), so a
     * persisted row can never claim a card is still running.
     */
    fun settleImagePlaceholders(settledState: String) {
        for (index in segments.indices) {
            val segment = segments[index]
            if (segment.type == MessageSegmentTypes.GENERATED_IMAGE &&
                segment.toolState == ToolExecutionStates.RUNNING
            ) {
                segments[index] = segment.copy(toolState = settledState)
            }
        }
    }

    /** Live placeholder for one in-flight video job, keyed by the same stable [streamKey] rule. */
    fun upsertVideoProgress(streamKey: String, elapsedMs: Long, status: String?) {
        val index = segments.indexOfLast { segment -> segment.isRunningVideoJob(streamKey) }
        if (index >= 0) {
            segments[index] = segments[index].copy(
                toolProgress = elapsedMs.toString(),
                toolResultText = status?.takeIf(String::isNotBlank),
            )
        } else {
            segments += MessageSegment(
                type = MessageSegmentTypes.GENERATED_VIDEO,
                toolCallId = streamKey,
                toolState = ToolExecutionStates.RUNNING,
                toolProgress = elapsedMs.toString(),
                toolResultText = status?.takeIf(String::isNotBlank),
            )
        }
    }

    /** Appends one durable video and drops its placeholder, exactly like the image path. */
    fun appendGeneratedVideo(streamKey: String, attachment: ToolVideoAttachment) {
        segments.removeAll { segment -> segment.isRunningVideoJob(streamKey) }
        segments += MessageSegment(
            type = MessageSegmentTypes.GENERATED_VIDEO,
            toolCallId = streamKey,
            toolState = ToolExecutionStates.SUCCEEDED,
            toolVideos = listOf(attachment),
        )
    }

    /**
     * Design decision: the local pass ran out of time while the vendor is still rendering.
     *
     * The running placeholder is replaced by a card that owns the **vendor job id** — not the local
     * stream key — so the row can be found again after a restart, and [resumeArgs] carries what a
     * later pass needs to poll that job once without ever submitting a second one. The state is
     * [ToolExecutionStates.BACKGROUND_RUNNING], which is terminal for the pass: nothing downstream
     * may turn it into a failure.
     */
    fun upsertUnsettledVideoJob(
        streamKey: String,
        jobId: String,
        resumeArgs: String,
        elapsedMs: Long,
        status: String?,
    ) {
        segments.removeAll { segment -> segment.isRunningVideoJob(streamKey) }
        segments.removeAll { segment ->
            segment.type == MessageSegmentTypes.GENERATED_VIDEO && segment.toolCallId == jobId
        }
        segments += MessageSegment(
            type = MessageSegmentTypes.GENERATED_VIDEO,
            toolCallId = jobId,
            toolState = ToolExecutionStates.BACKGROUND_RUNNING,
            toolArgs = resumeArgs,
            toolProgress = elapsedMs.toString(),
            toolResultText = status?.takeIf(String::isNotBlank),
        )
    }

    /** Settles video placeholders for jobs that never produced a clip. */
    fun settleVideoPlaceholders(settledState: String) {
        for (index in segments.indices) {
            val segment = segments[index]
            if (segment.type == MessageSegmentTypes.GENERATED_VIDEO &&
                segment.toolState == ToolExecutionStates.RUNNING
            ) {
                segments[index] = segment.copy(toolState = settledState)
            }
        }
    }

    private fun MessageSegment.isRunningImageJob(streamKey: String): Boolean =
        type == MessageSegmentTypes.GENERATED_IMAGE &&
            toolCallId == streamKey &&
            toolState == ToolExecutionStates.RUNNING

    private fun MessageSegment.isRunningVideoJob(streamKey: String): Boolean =
        type == MessageSegmentTypes.GENERATED_VIDEO &&
            toolCallId == streamKey &&
            toolState == ToolExecutionStates.RUNNING
}
