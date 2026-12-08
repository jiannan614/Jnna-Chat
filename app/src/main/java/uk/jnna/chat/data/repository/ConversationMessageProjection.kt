package uk.jnna.chat.data.repository

import uk.jnna.chat.data.local.ChatEntity
import uk.jnna.chat.data.local.MessageStreamCheckpoint
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.ChatConversation
import uk.jnna.chat.model.MessagePersistenceGuard
import uk.jnna.chat.model.MessageSegment

internal fun ChatEntity.toConversation() = ChatConversation(
    id = id, title = title, systemPromptId = systemPromptId, modelId = modelId,
    taskId = taskId, origin = origin, graduated = graduated,
    hasUnreadGeneration = hasUnreadGeneration,
    isPinned = isPinned,
    isArchived = isArchived,
    selectedBranchesJson = selectedBranchesJson,
    lastUpdated = lastUpdated,
)

internal fun ChatMessage.toStreamCheckpoint(): MessageStreamCheckpoint {
    val persistedSegments = segments?.takeIf { it.isNotEmpty() } ?: toolCall?.let {
        listOf(
            MessageSegment(
                type = "tool",
                toolName = it.toolName,
                toolArgs = it.arguments,
                toolResult = it.result,
                signature = it.signature,
                toolCallId = it.toolCallId,
                responseOutputItems = it.responseOutputItems,
                responseOutputItemProvider = it.responseOutputItemProvider,
            )
        )
    }
    return MessageStreamCheckpoint(
        id = id,
        text = MessagePersistenceGuard.clipText(text),
        images = images,
        thoughts = thoughts?.let(MessagePersistenceGuard::clipText),
        thoughtTitle = thoughtTitle,
        tokenCount = tokenCount,
        inputTokenCount = tokenUsage?.inputTokenCount,
        cachedInputTokenCount = tokenUsage?.cachedInputTokenCount,
        cacheWriteInputTokenCount = tokenUsage?.cacheWriteInputTokenCount,
        uncachedInputTokenCount = tokenUsage?.uncachedInputTokenCount,
        outputTokenCount = tokenUsage?.outputTokenCount,
        reasoningTokenCount = tokenUsage?.reasoningTokenCount,
        generationDurationMs = tokenUsage?.generationDurationMs,
        firstTokenLatencyMs = tokenUsage?.firstTokenLatencyMs,
        status = status,
        thoughtTimeMs = thoughtTimeMs,
        toolCallJson = MessagePersistenceGuard.encodeSegmentsBounded(persistedSegments),
    )
}
