package uk.jnna.chat.ui.chat.message

import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes
import uk.jnna.chat.model.MessageStatus
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.ThinkingSegmentDisplayModes
import uk.jnna.chat.model.ToolCallDisplayModes

/**
 * Which parts an assistant message shows and in what arrangement.
 *
 * The single owner of these decisions for every surface: [AssistantMessageContent] draws it in
 * the app and the WebUI sync sends it to the browser. It holds no UI state; expansion, motion
 * and appearance keys stay with the Composables.
 */
internal data class AssistantContentPresentation(
    /** Citations and hidden tools removed, adjacent answer/thought text merged. */
    val mergedSegments: List<MessageSegment>,
    val generationActive: Boolean,
    val hasAnswerContent: Boolean,
    val errorContent: AssistantErrorContent?,
    /** [mergedSegments] plus a trailing answer when an image boundary would hide the text. */
    val orderedSegments: List<MessageSegment>,
    /** Info segments shown by the compact block and the detail sheet. */
    val detailSegments: List<MessageSegment>,
    /** True when [GeneratedImageCard] owns this message's images, so the legacy row stays hidden. */
    val hasGeneratedImageSegments: Boolean,
    val normalizedToolCallDisplayMode: String,
    val useThinkingSheet: Boolean,
    val groupAdjacentTimelineTools: Boolean,
    val groupOrderedInfoBlocks: Boolean,
    val useTimelineSegments: Boolean,
    val compactVisible: Boolean,
    /** The answer shown below the compact block, or null when there is none. */
    val answerBodyText: String?,
) {
    /** True when the terminal bar sits directly under an info card. */
    fun terminalImmediatelyFollowsCard(answerContent: String): Boolean =
        if (useTimelineSegments) {
            val lastVisibleTerminalPredecessor = mergedSegments.lastOrNull { segment ->
                segment.isVisibleAnswerSegment() || segment.isInfoSegment()
            }
            lastVisibleTerminalPredecessor?.isInfoSegment() == true
        } else {
            compactVisible && answerContent.isEmpty()
        }

    /** Inline terminal text for a message with no answer: the error, or [stoppedText]. */
    fun inlineTerminalText(
        message: ChatMessage,
        isStreaming: Boolean,
        stoppedText: String,
    ): String? = when {
        hasAnswerContent -> null
        errorContent != null -> errorContent.errorText
        !isStreaming && message.status == MessageStatus.STOPPED -> stoppedText
        else -> null
    }

    /** The error bar under an answer; without an answer the error is inline instead. */
    val showsErrorBar: Boolean get() = hasAnswerContent && errorContent != null

    fun showsStoppedBar(message: ChatMessage, isStreaming: Boolean): Boolean =
        hasAnswerContent && !isStreaming && message.status == MessageStatus.STOPPED
}

internal fun assistantContentPresentation(
    message: ChatMessage,
    isStreaming: Boolean,
    toolCallDisplayMode: String,
    thinkingSegmentDisplayMode: String,
    failedToGenerateText: String,
): AssistantContentPresentation {
    // Memory protocol blocks are stripped at the display boundary, covering both halves of the
    // answer: the flat text and every segment's content. The stored row keeps the raw text until
    // the terminal step, which is what lets that step extract the operations.
    val renderedText = uk.jnna.chat.api.MemoryMarkup.stripForDisplay(
        uk.jnna.chat.api.ImageMarkup.stripForDisplay(message.text),
    )
    val mergedSegments = mergeAdjacentSegments(
        message.segments.orEmpty().map { segment ->
            if (segment.content.contains(uk.jnna.chat.api.MemoryMarkup.OPEN)) {
                segment.copy(
                    content = uk.jnna.chat.api.MemoryMarkup.stripForDisplay(segment.content),
                )
            } else if (segment.content.contains(uk.jnna.chat.api.ImageMarkup.OPEN)) {
                segment.copy(
                    content = uk.jnna.chat.api.ImageMarkup.stripForDisplay(segment.content),
                )
            } else {
                segment
            }
        },
    )
    val generationActive = message.participant == Participant.MODEL &&
        (
            isStreaming ||
                message.status == MessageStatus.SENDING ||
                message.status == MessageStatus.THINKING ||
                message.status == MessageStatus.TOOL_CALLING ||
                message.status == MessageStatus.TRANSCRIBING
            )
    val hasAnswerContent =
        renderedText.isNotBlank() || mergedSegments.any { it.isVisibleAnswerSegment() }
    val isError = message.status == MessageStatus.ERROR || message.participant == Participant.ERROR
    val errorContent = assistantErrorContent(message, mergedSegments, failedToGenerateText)
    val hasImageGenerationBoundary = mergedSegments.any {
        it.isImageGenerationSegment() || it.isGeneratedImageSegment()
    }
    val orderedFallbackAnswerText =
        if (hasImageGenerationBoundary && mergedSegments.none { it.isVisibleAnswerSegment() }) {
            errorContent?.answerText ?: renderedText.takeIf { !isError }
        } else {
            null
        }
    val orderedSegments = orderedFallbackAnswerText
        ?.takeIf { it.isNotBlank() }
        ?.let { fallback -> mergedSegments + MessageSegment(type = "answer", content = fallback) }
        ?: mergedSegments
    val normalizedToolCallDisplayMode = ToolCallDisplayModes.normalize(toolCallDisplayMode)
    val useThinkingSheet = ThinkingSegmentDisplayModes.effectiveMode(
        thinkingSegmentDisplayMode,
        normalizedToolCallDisplayMode,
    ) == ThinkingSegmentDisplayModes.BOTTOM_SHEET
    val groupAdjacentTimelineTools =
        normalizedToolCallDisplayMode == ToolCallDisplayModes.GROUPED_TIMELINE
    val groupOrderedInfoBlocks = groupAdjacentTimelineTools ||
        (hasImageGenerationBoundary && normalizedToolCallDisplayMode != ToolCallDisplayModes.TIMELINE)
    val useTimelineSegments = hasImageGenerationBoundary ||
        (
            !useThinkingSheet &&
                normalizedToolCallDisplayMode != ToolCallDisplayModes.COMPACT &&
                (
                    mergedSegments.any { it.type == "answer" } ||
                        (groupAdjacentTimelineTools && mergedSegments.any { it.isInfoSegment() })
                    )
            )
    val detailSegments = mergedSegments.filter {
        it.type != "answer" && it.type != "error" && !it.isGeneratedImageSegment()
    }
    return AssistantContentPresentation(
        mergedSegments = mergedSegments,
        generationActive = generationActive,
        hasAnswerContent = hasAnswerContent,
        errorContent = errorContent,
        orderedSegments = orderedSegments,
        detailSegments = detailSegments,
        hasGeneratedImageSegments = mergedSegments.any { it.isGeneratedImageSegment() },
        normalizedToolCallDisplayMode = normalizedToolCallDisplayMode,
        useThinkingSheet = useThinkingSheet,
        groupAdjacentTimelineTools = groupAdjacentTimelineTools,
        groupOrderedInfoBlocks = groupOrderedInfoBlocks,
        useTimelineSegments = useTimelineSegments,
        compactVisible = !useTimelineSegments && detailSegments.isNotEmpty(),
        answerBodyText = errorContent?.answerText ?: renderedText.takeIf { !isError },
    )
}

/** One entry of the timeline arrangement, in display order. */
internal sealed interface TimelineBlock {
    /** A non-blank answer slice; [answerOffset] is its start in the whole answer text. */
    data class Answer(
        val index: Int,
        val segment: MessageSegment,
        val answerOffset: Int,
        val isStreaming: Boolean,
    ) : TimelineBlock

    /** Adjacent info segments drawn as one collapsible card. */
    data class InfoGroup(
        val startIndex: Int,
        val segments: List<MessageSegment>,
        val detailIndices: List<Int>,
        val endExclusive: Int,
        val useLiveStatus: Boolean,
        val isCurrentCard: Boolean,
        val autoExpansionActive: Boolean,
        val precededByAnswer: Boolean,
        /** A trailing image-generation segment whose thumbnail follows the card. */
        val imageBoundary: MessageSegment?,
        val imageDetailIndex: Int?,
    ) : TimelineBlock

    /** One info segment drawn as its own card (ungrouped timeline). */
    data class InfoCard(
        val index: Int,
        val segment: MessageSegment,
        val detailIndex: Int,
        val isStreamingContent: Boolean,
        val precededByAnswer: Boolean,
        val groupPosition: SegmentGroupPosition,
    ) : TimelineBlock

    /** One generated image (`type = "image"`), drawn by `GeneratedImageCard`. */
    data class GeneratedImage(
        val index: Int,
        val segment: MessageSegment,
        /** Position among the message's images, for the fullscreen viewer; -1 when none yet. */
        val imageIndex: Int,
    ) : TimelineBlock

    /** One generated video (`type = "video"`), drawn by `GeneratedVideoCard`. */
    data class GeneratedVideo(
        val index: Int,
        val segment: MessageSegment,
    ) : TimelineBlock
}

/** The timeline arrangement of [segments]; detail indices count info segments in order. */
internal fun timelineBlocks(
    segments: List<MessageSegment>,
    isStreaming: Boolean,
    groupAdjacentBlocks: Boolean,
): List<TimelineBlock> {
    val blocks = mutableListOf<TimelineBlock>()
    var detailIndex = 0
    var answerOffset = 0
    var imageIndex = 0
    var index = 0
    var previousVisibleWasAnswer = false
    val lastVisibleSegmentIndex = segments.indexOfLast { segment ->
        segment.isVisibleAnswerSegment() || segment.isInfoSegment()
    }
    while (index < segments.size) {
        val seg = segments[index]
        when (seg.type) {
            "answer" -> {
                if (seg.content.isNotBlank()) {
                    blocks += TimelineBlock.Answer(
                        index = index,
                        segment = seg,
                        answerOffset = answerOffset,
                        isStreaming = isStreaming && index == lastVisibleSegmentIndex,
                    )
                    previousVisibleWasAnswer = true
                }
                answerOffset += seg.content.length
                index++
            }
            MessageSegmentTypes.GENERATED_IMAGE -> {
                val hasImage = seg.toolImages.isNotEmpty()
                blocks += TimelineBlock.GeneratedImage(
                    index = index,
                    segment = seg,
                    imageIndex = if (hasImage) imageIndex else -1,
                )
                if (hasImage) imageIndex++
                previousVisibleWasAnswer = false
                index++
            }
            MessageSegmentTypes.GENERATED_VIDEO -> {
                blocks += TimelineBlock.GeneratedVideo(
                    index = index,
                    segment = seg,
                )
                previousVisibleWasAnswer = false
                index++
            }
            "thought", "tool", "transcription" -> {
                if (groupAdjacentBlocks) {
                    val blockSegments = mutableListOf<MessageSegment>()
                    val blockDetailIndices = mutableListOf<Int>()
                    val blockEnd = groupedInfoBlockEndExclusive(segments, index)
                    for (cursor in index until blockEnd) {
                        if (segments[cursor].isInfoSegment()) {
                            blockSegments += segments[cursor]
                            blockDetailIndices += detailIndex
                            detailIndex++
                        }
                    }
                    val imageBoundary =
                        blockSegments.lastOrNull()?.takeIf { it.isImageGenerationSegment() }
                    blocks += TimelineBlock.InfoGroup(
                        startIndex = index,
                        segments = blockSegments,
                        detailIndices = blockDetailIndices,
                        endExclusive = blockEnd,
                        useLiveStatus = isStreaming && blockEnd > lastVisibleSegmentIndex,
                        isCurrentCard = blockEnd > lastVisibleSegmentIndex,
                        autoExpansionActive = isStreaming && blockEnd == segments.size,
                        precededByAnswer = previousVisibleWasAnswer,
                        imageBoundary = imageBoundary,
                        imageDetailIndex = blockDetailIndices.lastOrNull().takeIf { imageBoundary != null },
                    )
                    previousVisibleWasAnswer = false
                    index = blockEnd
                } else {
                    blocks += TimelineBlock.InfoCard(
                        index = index,
                        segment = seg,
                        detailIndex = detailIndex,
                        isStreamingContent = isStreaming && index == lastVisibleSegmentIndex,
                        precededByAnswer = previousVisibleWasAnswer,
                        groupPosition = timelineSegmentGroupPosition(segments, index),
                    )
                    detailIndex++
                    previousVisibleWasAnswer = false
                    index++
                }
            }
            else -> index++
        }
    }
    return blocks
}
