package uk.jnna.chat.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import java.util.UUID

@Serializable
data class ToolCallData(
    val toolName: String,
    val arguments: String,
    val result: String,
    val signature: String? = null,
    val toolCallId: String? = null,
    val resultImages: List<ToolImageAttachment> = emptyList(),
    /** Stable provider-supplied title. Internal protocol names remain in [toolName]. */
    val displayName: String? = null,
    /** Human-readable result content kept separate from the protocol-facing [result]. */
    val resultText: String? = null,
    /** Provider-declared structured result JSON, never inferred from arbitrary text. */
    val structuredResult: String? = null,
    /** Raw provider protocol items needed to reconstruct a stateless tool continuation. */
    val responseOutputItems: List<JsonObject> = emptyList(),
    /** Provider identity that owns [responseOutputItems]; foreign transports must ignore them. */
    val responseOutputItemProvider: String? = null,
    /** Transcription description of a tool-result image; travels with the result row. */
    val transcription: String? = null,
)

@Serializable
data class ToolImageAttachment(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
    val width: Int? = null,
    val height: Int? = null,
    val sha256: String,
)

/**
 * Private-file metadata for a generated video. No width/height: the app never decodes a video to
 * measure it, and a wrong dimension on a card is worse than none.
 */
@Serializable
data class ToolVideoAttachment(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val durationSeconds: Double? = null,
)

/** Disposable image presentation; an absent attachment is pending unless the read failed. */
@Immutable
data class MarkdownImage(
    val attachment: ToolImageAttachment? = null,
    val failed: Boolean = false,
)

@Immutable
data class StreamingTextDelta(
    val sequence: Long,
    val codePointCount: Int,
)

@Serializable
data class MessageSegment(
    val type: String, // "answer", "thought", "tool", "citation", "transcription", or terminal "error"
    val content: String = "",
    val toolName: String? = null,
    val toolArgs: String? = null,
    val toolResult: String? = null,
    val toolCallId: String? = null,
    val signature: String? = null,
    /**
     * Provider that issued [signature]. Signatures are opaque provider protocol state and must
     * never be replayed to a different wire protocol. This lives in the existing JSON segment
     * payload, so old rows remain readable without a Room schema migration.
     */
    val signatureProvider: String? = null,
    val durationMs: Long? = null,
    /** Durable UI lifecycle for tool segments. Null keeps old rows backward-compatible. */
    val toolState: String? = null,
    /** Bounded, display-only live output. The final model-facing result remains [toolResult]. */
    val toolProgress: String? = null,
    /** Resolved execution target for tool UI. Kept separate from lifecycle and output text. */
    val toolTarget: String? = null,
    /** Stable provider-supplied title. Internal protocol names remain in [toolName]. */
    val toolDisplayName: String? = null,
    /** Human-readable result content kept separate from the protocol-facing [toolResult]. */
    val toolResultText: String? = null,
    /** Provider-declared structured result JSON, never inferred from arbitrary text. */
    val toolStructuredResult: String? = null,
    /** Private-file metadata for image content returned by a tool. */
    val toolImages: List<ToolImageAttachment> = emptyList(),
    /** Private-file metadata for a generated video; empty for every non-video segment. */
    val toolVideos: List<ToolVideoAttachment> = emptyList(),
    /** Opaque revision for a demand-loaded preview; never persisted or sent to a Provider. */
    @Transient
    val toolImageRequestKey: String? = null,
    /**
     * Transcription description of a tool-result image (view_image). Persisted WITH the result
     * row so the API projection can inject it into the model context — the round-boundary path
     * rebuild does not include the model message, so a segment living there is unreachable.
     * Displayed only in the Image Transcription thinking block, never in the tool card.
     */
    val toolTranscription: String? = null,
    /** Raw provider protocol items needed to reconstruct a stateless tool continuation. */
    val responseOutputItems: List<JsonObject> = emptyList(),
    /** Provider identity that owns [responseOutputItems]; foreign transports must ignore them. */
    val responseOutputItemProvider: String? = null,
    /** Stable semantic cause for terminal error segments. Null keeps old rows backward-compatible. */
    val errorCode: String? = null,
    /** In-memory Provider delta boundaries for the active answer; never persisted to Room JSON. */
    @Transient
    val streamingTextDeltas: List<StreamingTextDelta> = emptyList(),
)

object ToolExecutionStates {
    const val CALLING = "calling"
    const val RUNNING = "running"
    const val SUCCEEDED = "succeeded"
    const val EMPTY = "empty"
    const val FAILED = "failed"
    const val STOPPED = "stopped"
    const val BACKGROUND_RUNNING = "background_running"

    val TERMINAL = setOf(SUCCEEDED, EMPTY, FAILED, STOPPED, BACKGROUND_RUNNING)
}

/**
 * Segment type strings. The wire form is the raw string, so adding one never needs a Room
 * migration; this object exists only so a type shared by the pipeline, the patch path and the UI
 * cannot drift apart as three literals.
 */
object MessageSegmentTypes {
    const val ANSWER = "answer"
    const val THOUGHT = "thought"
    const val TOOL = "tool"
    const val CITATION = "citation"
    const val TRANSCRIPTION = "transcription"
    const val ERROR = "error"

    /**
     * One model-returned image, or the live placeholder of a job that has not produced one yet.
     * Bytes live in app-private files; [MessageSegment.toolImages] carries their metadata and
     * [MessageSegment.toolCallId] carries the job identity used for idempotent late patches.
     */
    const val GENERATED_IMAGE = "image"

    /**
     * One model-returned video, or the live placeholder of a job that has not produced one yet.
     * Same contract as [GENERATED_IMAGE]: bytes live in app-private files, [MessageSegment.toolVideos]
     * carries the metadata and [MessageSegment.toolCallId] the job identity.
     */
    const val GENERATED_VIDEO = "video"
}

object ThinkingSegmentDisplayModes {
    const val CARD = "card"
    const val BOTTOM_SHEET = "bottom_sheet"
    const val DEFAULT = CARD

    fun normalize(value: String?): String = when (value) {
        BOTTOM_SHEET -> BOTTOM_SHEET
        else -> CARD
    }

    fun isAvailableFor(toolCallDisplayMode: String?): Boolean =
        ToolCallDisplayModes.normalize(toolCallDisplayMode) != ToolCallDisplayModes.TIMELINE

    fun effectiveMode(
        thinkingSegmentDisplayMode: String?,
        toolCallDisplayMode: String?,
    ): String = if (isAvailableFor(toolCallDisplayMode)) {
        normalize(thinkingSegmentDisplayMode)
    } else {
        CARD
    }

    fun allowsAutoExpand(
        thinkingSegmentDisplayMode: String?,
        toolCallDisplayMode: String?,
    ): Boolean =
        ToolCallDisplayModes.normalize(toolCallDisplayMode) ==
            ToolCallDisplayModes.GROUPED_TIMELINE &&
            normalize(thinkingSegmentDisplayMode) == CARD
}

object ToolCallDisplayModes {
    const val TIMELINE = "timeline"
    const val GROUPED_TIMELINE = "grouped_timeline"
    const val COMPACT = "compact"
    const val DEFAULT = GROUPED_TIMELINE

    fun normalize(value: String?): String = when (value) {
        COMPACT -> COMPACT
        GROUPED_TIMELINE -> GROUPED_TIMELINE
        TIMELINE -> TIMELINE
        else -> DEFAULT
    }
}

enum class Participant {
    USER, MODEL, ERROR
}

enum class MessageStatus {
    TRANSCRIBING, SENDING, THINKING, TOOL_CALLING, SUCCESS, STOPPED, ERROR
}

@Immutable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val parentId: String? = null,
    val text: String,
    val images: List<String> = emptyList(),
    val thoughts: String? = null,
    val thoughtTitle: String? = null,
    val tokenCount: Int = 0,
    val tokenUsage: TokenUsage? = null,
    val status: MessageStatus = MessageStatus.SUCCESS, // Default to SUCCESS for old messages
    val participant: Participant,
    val timestamp: Long = System.currentTimeMillis(),
    val thoughtTimeMs: Long? = null,
    val modelName: String? = null,
    val toolCall: ToolCallData? = null,
    val segments: List<MessageSegment>? = null,
    val attachmentMeta: AttachmentMeta? = null,
    val retryText: String? = null,
    val runId: String? = null,
    val runSequence: Long? = null,
    val consumedAtPass: Int? = null,
    /** Set only on automatic user input (Task, Loop, non-blocking ask_user answers). */
    val source: MessageSource? = null,
    /** Optional in-memory page boundary; older pages cannot reparent a rendered list item. */
    val displayPageId: String? = null,
    /** Authenticated private files for inline Markdown images; never part of native history. */
    val markdownImages: Map<String, MarkdownImage> = emptyMap(),
    /** Disposable off-main Markdown preparation; never persisted in Room or native history. */
    val preparedMarkdown: Map<String, com.mikepenz.markdown.model.State.Success> = emptyMap(),
    val preparedMarkdownBytes: Long = 0,
    /** Group-member display name for the message header (§11); null for 1:1 chats. */
    val senderName: String? = null,
    /** Custom member avatar; null renders name + message only, never a generated colour block. */
    val senderAvatar: String? = null,

)

@Immutable
data class ChatConversation(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val systemPromptId: String? = null,
    val modelId: String? = null,
    /** Set when this conversation is a task execution; drives the "from task" banner. */
    val taskId: String? = null,
    val origin: String = "user",
    val graduated: Boolean = false,
    val hasUnreadGeneration: Boolean = false,
    val isPinned: Boolean = false,
    /** §15: lives in the drawer's 归档 section instead of the main list. */
    val isArchived: Boolean = false,
    val selectedBranchesJson: String? = null,
    /** Wall-clock of the last write, used to bucket conversations by recency in the drawer. */
    val lastUpdated: Long = 0L,
)

fun ChatMessage.isContextCompact(): Boolean =
    id.startsWith(uk.jnna.chat.util.Constants.COMPACT_MSG_PREFIX)

fun ChatMessage.isSuccessfulContextCompact(): Boolean =
    isContextCompact() && status == MessageStatus.SUCCESS

@Immutable
data class StableMessageList(val list: List<ChatMessage> = emptyList())

@Immutable
data class StableModelAliases(
    val map: Map<String, String> = emptyMap(),
    val providerNames: Map<String, Boolean> = emptyMap(),
)
