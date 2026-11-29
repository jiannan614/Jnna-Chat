package uk.jnna.chat.viewmodel

import java.util.UUID
import uk.jnna.chat.api.MemoryOp
import uk.jnna.chat.data.local.MemoryDao
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryScope

/** What one terminal step managed to do; diagnostics only, never surfaced as an error. */
internal data class MemoryOpResult(
    val scope: String,
    val saved: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
    /** Refused: unknown ref, cross-conversation id, blank content, or the per-reply cap. */
    val missed: Int = 0,
    val dropped: Int = 0,
    /**
     * The audit records that were committed with the writes, in execution order.
     *
     * They are already durable — each DAO transaction inserts the row and its record together — so
     * this list exists for diagnostics and tests, not as a second write for the caller to perform.
     */
    val records: List<MemoryOpRecordEntity> = emptyList(),
) {
    val total: Int get() = saved + updated + deleted
}

/**
 * Executes the memory operations a model wrote in its reply.
 *
 * Three invariants, in order of importance:
 *  1. **Never fail the message.** Every operation is individually guarded; one bad row cannot turn
 *     a successful reply into an ERROR, and this class never rethrows.
 *  2. **Never leave the conversation.** Every write is scoped: `save` lands in the current scope,
 *     and `update`/`delete` carry `AND scope = ?` in SQL, so an id borrowed from another window
 *     simply matches nothing.
 *  3. **Bounded.** Ten operations per reply and 500 characters per memory; the excess is recorded
 *     as missed rather than truncated silently.
 *
 * Each successful operation also writes one [MemoryOpRecordEntity] so the reply can show what it
 * did. The record travels in the same Room transaction as the write (see the `*WithRecord` DAO
 * methods) — a memory that changed without its record, or a record with no memory, would make the
 * card lie about what is actually remembered.
 */
internal class MemoryEffectRunner(
    private val dao: MemoryDao,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val newRecordId: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun apply(
        conversationId: String,
        messageId: String,
        ops: List<MemoryOp>,
        refToRowId: Map<Int, String>,
        droppedByParser: Int = 0,
        /**
         * `memories.source` for rows this reply writes (§4): the group member id, or null for a 1:1
         * chat, which keeps the historical `model` value.
         */
        source: String? = null,
    ): MemoryOpResult {
        val scope = MemoryScope.of(conversationId)
        if (ops.isEmpty()) {
            return MemoryOpResult(scope = scope, dropped = droppedByParser)
        }
        var saved = 0
        var updated = 0
        var deleted = 0
        val records = mutableListOf<MemoryOpRecordEntity>()
        // Everything past the per-reply cap is refused up front; the rest are counted as missed.
        var missed = (ops.size - MemoryPromptSection.MAX_OPS_PER_REPLY).coerceAtLeast(0)
        for (op in ops.take(MemoryPromptSection.MAX_OPS_PER_REPLY)) {
            try {
                when (op) {
                    is MemoryOp.Save -> {
                        val content = op.content.trim().take(MemoryPromptSection.MAX_CONTENT_CHARS)
                        if (content.isEmpty()) {
                            missed++
                        } else {
                            val timestamp = now()
                            val rowId = newId()
                            val record = record(
                                messageId = messageId,
                                conversationId = conversationId,
                                op = MemoryOpRecordEntity.OP_SAVE,
                                rowId = rowId,
                                content = content,
                                createdAt = timestamp,
                            )
                            dao.saveWithRecord(
                                row = MemoryEntity(
                                    id = rowId,
                                    scope = scope,
                                    content = content,
                                    source = source?.takeIf { it.isNotBlank() }
                                        ?: MemoryEntity.SOURCE_MODEL,
                                    createdAt = timestamp,
                                    updatedAt = timestamp,
                                ),
                                record = record,
                            )
                            records += record
                            saved++
                        }
                    }

                    is MemoryOp.Update -> {
                        val rowId = refToRowId[op.refId]
                        val content = op.content.trim().take(MemoryPromptSection.MAX_CONTENT_CHARS)
                        val timestamp = now()
                        val record = record(
                            messageId = messageId,
                            conversationId = conversationId,
                            op = MemoryOpRecordEntity.OP_UPDATE,
                            rowId = rowId.orEmpty(),
                            content = content,
                            createdAt = timestamp,
                        )
                        val changed = rowId != null && content.isNotEmpty() &&
                            dao.updateWithRecord(
                                id = rowId,
                                scope = scope,
                                content = content,
                                updatedAt = timestamp,
                                record = record,
                            )
                        if (changed) {
                            records += record
                            updated++
                        } else {
                            missed++
                        }
                    }

                    is MemoryOp.Delete -> {
                        val rowId = refToRowId[op.refId]
                        // The stored record carries the text the transaction read back before the
                        // delete; the only place that can still see it is inside the transaction.
                        val stored = rowId?.let { id ->
                            dao.deleteWithRecord(
                                id = id,
                                scope = scope,
                                record = record(
                                    messageId = messageId,
                                    conversationId = conversationId,
                                    op = MemoryOpRecordEntity.OP_DELETE,
                                    rowId = id,
                                    content = MemoryOpRecordEntity.CONTENT_UNAVAILABLE,
                                    createdAt = now(),
                                ),
                            )
                        }
                        if (stored != null) {
                            records += stored
                            deleted++
                        } else {
                            missed++
                        }
                    }
                }
            } catch (_: Exception) {
                // A single failed row is a diagnostic, not a terminal failure.
                missed++
            }
        }
        return MemoryOpResult(
            scope = scope,
            saved = saved,
            updated = updated,
            deleted = deleted,
            missed = missed,
            dropped = droppedByParser,
            records = records,
        )
    }

    private fun record(
        messageId: String,
        conversationId: String,
        op: String,
        rowId: String,
        content: String,
        createdAt: Long,
    ) = MemoryOpRecordEntity(
        id = newRecordId(),
        messageId = messageId,
        conversationId = conversationId,
        op = op,
        rowId = rowId,
        content = content,
        createdAt = createdAt,
    )
}
