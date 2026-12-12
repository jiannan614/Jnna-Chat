package uk.jnna.chat.viewmodel

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.VideoGenerated
import uk.jnna.chat.api.VideoJobUnsettled
import uk.jnna.chat.api.VideoProgress
import uk.jnna.chat.api.video.VideoVendor
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageStatus
import uk.jnna.chat.model.RequestTokenUsageAccumulator
import uk.jnna.chat.model.StreamingTextDelta
import uk.jnna.chat.model.TokenUsage
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.model.ToolImageAttachment
import uk.jnna.chat.model.ToolVideoAttachment

/** One generation's output buffers and event transitions; execution and persistence stay outside. */
internal class GenerationOutputAccumulator(
    private val providerName: String,
) {
    val totalText = StringBuilder()
    var totalThoughts = ""
    var thinkingPlaceholder = ""
    var totalThoughtTitle: String? = null
    var totalTokenCount = 0
    var totalTokenUsage: TokenUsage? = null
    val tokenUsageAccumulator = RequestTokenUsageAccumulator()
    val thoughtTiming = GenerationThoughtTiming()
    var currentStatus = MessageStatus.SENDING
    var generationErrorMessage: String? = null
    var generationErrorCode: String? = null
    var retryText: String? = null
    val toolOverlay = GenerationToolOverlay(providerName)
    /**
     * How many distinct sources this generation reported. Hosted search can be accepted by the
     * endpoint and still return none; the terminal diagnostic reads this to notice that case.
     */
    var citationCount = 0
        private set
    val generatedImages = mutableListOf<String>()
    val generatedVideos = mutableListOf<String>()
    var currentAnswerBuf = StringBuilder()
    var currentAnswerDeltas = mutableListOf<StreamingTextDelta>()
    var nextAnswerDeltaSequence = 0L
    var currentThoughtBuf = StringBuilder()
    var currentThoughtSignature: String? = null
    var currentThoughtSignatureProvider: String? = null

    fun flushAnswerSegment() {
        if (currentAnswerBuf.isNotEmpty()) {
            toolOverlay.append(
                MessageSegment(
                    type = "answer",
                    content = currentAnswerBuf.toString(),
                    streamingTextDeltas = currentAnswerDeltas.toList(),
                ),
            )
            currentAnswerBuf = StringBuilder()
            currentAnswerDeltas = mutableListOf()
        }
    }

    fun flushThoughtSegment() {
        thoughtTiming.finishCurrent()
        if (currentThoughtBuf.isNotEmpty()) {
            toolOverlay.append(
                MessageSegment(
                    type = "thought",
                    content = currentThoughtBuf.toString(),
                    signature = currentThoughtSignature,
                    signatureProvider = currentThoughtSignatureProvider,
                    durationMs = thoughtTiming.currentDurationMs.takeIf { it > 0L },
                ),
            )
            currentThoughtBuf = StringBuilder()
            currentThoughtSignature = null
            currentThoughtSignatureProvider = null
        }
        thoughtTiming.resetCurrentDuration()
    }

    suspend fun handleStreamEvent(
        event: StreamEvent,
        providerAnswerStart: Int,
        provider: LlmProvider,
        context: Context,
        uiUpdateGate: StreamingUiUpdateGate,
        publishStreamUpdate: suspend (Boolean) -> Unit,
        publishRetrySnapshot: () -> Unit,
    ) {
        when (event) {
            is StreamEvent.TextChunk -> if (event.text.isNotEmpty()) tokenUsageAccumulator.observeGenerationContent()
            is StreamEvent.ThoughtChunk -> if (event.thought.isNotEmpty()) tokenUsageAccumulator.observeGenerationContent()
            is StreamEvent.ToolCallUpdate -> if (event.arguments.isNotEmpty()) tokenUsageAccumulator.observeGenerationContent()
            is StreamEvent.HostedToolCallUpdate -> tokenUsageAccumulator.pauseGeneration()
            is StreamEvent.Retrying -> tokenUsageAccumulator.resetGenerationTiming()
            else -> Unit
        }
        when (event) {
            is StreamEvent.TextChunk -> {
                val answerText = if (currentStatus == MessageStatus.THINKING) event.text.trimStart() else event.text
                if (currentStatus == MessageStatus.THINKING && answerText.isBlank()) {
                    retryText = null
                    return
                }
                if (currentStatus == MessageStatus.THINKING) {
                    flushThoughtSegment()
                }
                totalText.append(answerText)
                currentAnswerBuf.append(answerText)
                val deltaCodePointCount =
                    answerText.codePointCount(0, answerText.length)
                if (deltaCodePointCount > 0) {
                    currentAnswerDeltas += StreamingTextDelta(
                        sequence = nextAnswerDeltaSequence++,
                        codePointCount = deltaCodePointCount,
                    )
                }
                if (answerText.isNotBlank()) {
                    currentStatus = MessageStatus.SENDING
                }
                retryText = null
            }
            is StreamEvent.CitationUpdate -> {
                citationCount++
                toolOverlay.upsertCitation(
                    rebaseCitationForFinalAnswer(
                        citation = event.citation,
                        providerAnswerStart = providerAnswerStart,
                        finalAnswer = totalText.toString(),
                    ),
                )
            }
            is StreamEvent.ThoughtChunk -> {
                val updatedCompletedThought = event.thought.isEmpty() &&
                    currentStatus != MessageStatus.THINKING &&
                    (event.title != null || event.signature != null) &&
                    toolOverlay.updateLastThoughtMetadata(
                        signature = event.signature,
                        signatureProvider = provider.name.takeIf {
                            event.signature != null
                        },
                    )
                if (updatedCompletedThought) {
                    if (event.title != null) totalThoughtTitle = event.title
                    return
                }
                flushAnswerSegment()
                currentStatus = MessageStatus.THINKING
                retryText = null
                thoughtTiming.ensureStarted()
                if (totalThoughts.isEmpty()) totalThoughts = thinkingPlaceholder
                if (event.thought.isNotEmpty()) {
                    currentThoughtBuf.append(event.thought)
                    if (totalThoughts == thinkingPlaceholder) totalThoughts = event.thought
                    else totalThoughts += event.thought
                }
                if (event.title != null) totalThoughtTitle = event.title
                if (event.signature != null) {
                    currentThoughtSignature = event.signature
                    currentThoughtSignatureProvider = provider.name
                }
            }
            is StreamEvent.UsageUpdate -> {
                tokenUsageAccumulator.observeRequestSnapshot(event.usage)
                totalTokenUsage = tokenUsageAccumulator.snapshot()
                totalTokenCount = totalTokenUsage?.totalTokenCount ?: 0
                if (totalText.isEmpty() && event.thoughtsTokenCount > 0) {
                    currentStatus = MessageStatus.THINKING
                    thoughtTiming.ensureStarted()
                    if (totalThoughts.isEmpty()) totalThoughts = thinkingPlaceholder
                }
            }
            is StreamEvent.Retrying -> {
                retryText = context.getString(R.string.generation_retry_attempt, event.attempt, event.maxAttempts)
                publishRetrySnapshot()
            }
            is StreamEvent.Error -> {
                flushThoughtSegment()
                flushAnswerSegment()
                toolOverlay.settleImagePlaceholders(ToolExecutionStates.FAILED)
                toolOverlay.settleVideoPlaceholders(ToolExecutionStates.FAILED)
                retryText = null
                currentStatus = MessageStatus.ERROR
                generationErrorMessage = localizedGenerationError(
                    context,
                    event.error,
                    // 49: the exit this provider's last request used, so a timeout can say whether it
                    // was the tunnel or the direct connection that did not answer.
                    uk.jnna.chat.api.ProviderEgressLog.lastRouteFor(providerName),
                )
            }
            // Image events are this client's own output channel, not a tool the model asked for:
            // the bytes are already durable when the event arrives, so the accumulator only
            // records the path and the segment that lets the picture show up mid-stream.
            is StreamEvent.ImageProgress -> {
                flushThoughtSegment()
                flushAnswerSegment()
                toolOverlay.upsertImageProgress(event.streamKey, event.elapsedMs)
                if (currentStatus != MessageStatus.ERROR) currentStatus = MessageStatus.SENDING
            }
            is StreamEvent.ImageGenerated -> {
                flushThoughtSegment()
                flushAnswerSegment()
                generatedImages += event.path
                toolOverlay.appendGeneratedImage(
                    streamKey = event.streamKey,
                    attachment = ToolImageAttachment(
                        path = event.path,
                        mimeType = event.mimeType,
                        sizeBytes = event.sizeBytes,
                        width = event.width,
                        height = event.height,
                        sha256 = event.sha256,
                    ),
                    revisedPrompt = event.revisedPrompt,
                )
                if (currentStatus != MessageStatus.ERROR) currentStatus = MessageStatus.SENDING
            }
            // Video events follow the image rule: the bytes are already durable when the event
            // arrives, so the accumulator only records the path and the segment that lets the clip
            // show up mid-stream.
            is VideoProgress -> {
                flushThoughtSegment()
                flushAnswerSegment()
                toolOverlay.upsertVideoProgress(event.streamKey, event.elapsedMs, event.status)
                if (currentStatus != MessageStatus.ERROR) currentStatus = MessageStatus.SENDING
            }
            // 决定 Q: the pass ran out of time, the vendor has not. The card keeps the vendor job id
            // and what a later pass needs to poll it once — no second submission, no fake failure.
            is VideoJobUnsettled -> {
                flushThoughtSegment()
                flushAnswerSegment()
                toolOverlay.upsertUnsettledVideoJob(
                    streamKey = event.streamKey,
                    jobId = event.jobId,
                    resumeArgs = VideoResumeArgs.encode(
                        vendor = VideoVendor.valueOf(event.vendor),
                        pollUrl = event.pollUrl,
                        modelId = event.modelId,
                    ),
                    elapsedMs = event.elapsedMs,
                    status = event.status,
                )
                if (currentStatus != MessageStatus.ERROR) currentStatus = MessageStatus.SENDING
            }
            is VideoGenerated -> {
                flushThoughtSegment()
                flushAnswerSegment()
                generatedVideos += event.path
                toolOverlay.appendGeneratedVideo(
                    streamKey = event.streamKey,
                    attachment = ToolVideoAttachment(
                        path = event.path,
                        mimeType = event.mimeType,
                        sizeBytes = event.sizeBytes,
                        sha256 = event.sha256,
                        durationSeconds = event.durationSeconds,
                    ),
                )
                if (currentStatus != MessageStatus.ERROR) currentStatus = MessageStatus.SENDING
            }
            // A chat-only client never advertises tools, so a tool event is not something this
            // client can execute. It is dropped rather than rendered as a tool block; the
            // Provider pass is still accepted and any text it produced is kept.
            else -> Unit
        }

        val now = System.currentTimeMillis()
        val isSignificant =
            event is StreamEvent.Error || event is StreamEvent.CitationUpdate
        if (uiUpdateGate.isDue(now) || isSignificant) {
            publishStreamUpdate(isSignificant)
            uiUpdateGate.recordPublished(now)
        }
    }
}
