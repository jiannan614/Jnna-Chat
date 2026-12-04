package uk.jnna.chat.viewmodel

import java.util.UUID
import uk.jnna.chat.api.MemoryOp
import uk.jnna.chat.data.local.MemoryDao
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileDao
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys

/** What one terminal step managed to do; diagnostics only, never surfaced as an error. */
internal data class MemoryOpResult(
    val scope: String,
    val saved: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
    /** Profile fields upserted this reply. */
    val set: Int = 0,
    /** Refused: unknown ref, cross-conversation id, blank content, closed switch, or the cap. */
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
    val total: Int get() = saved + updated + deleted + set
}

/**
 * Executes the memory operations a model wrote in its reply.
 *
 * Three invariants, in order of importance:
 *  1. **Never fail the message.** Every operation is individually guarded; one bad row cannot turn
 *     a successful reply into an ERROR, and this class never rethrows.
 *  2. **Never leave the resolved scope.** Every write is scoped: `save` lands in the current
 *     conversation or the global bucket, and `update`/`delete` carry `AND scope = ?` in SQL with the
 *     scope taken from the frozen ref maps — never from anything the model wrote.
 *  3. **Bounded.** Ten operations per reply, 500 characters per memory, 200 per profile field; the
 *     excess is recorded as missed rather than truncated silently.
 *
 * Global writes (profile `set` and `save scope=user`) additionally require the explicit
 * "allow global writes" switch; with it off they are refused as missed, never silently persisted.
 *
 * Each successful operation also writes one [MemoryOpRecordEntity] so the reply can show what it
 * did. The record travels in the same Room transaction as the write (see the `*WithRecord` DAO
 * methods) — a memory that changed without its record, or a record with no memory, would make the
 * card lie about what is actually remembered.
 */
internal class MemoryEffectRunner(
    private val dao: MemoryDao,
    private val profileDao: UserProfileDao? = null,
    private val globalWriteEnabled: () -> Boolean = { false },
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
        /** `[gN]` → global event row id, frozen with the request that produced this reply. */
        gRefToRowId: Map<Int, String> = emptyMap(),
    ): MemoryOpResult {
        val scope = MemoryScope.of(conversationId)
        if (ops.isEmpty()) {
            return MemoryOpResult(scope = scope, dropped = droppedByParser)
        }
        var saved = 0
        var updated = 0
        var deleted = 0
        var set = 0
        var dropped = droppedByParser
        val records = mutableListOf<MemoryOpRecordEntity>()
        // Everything past the per-reply cap is refused up front; the rest are counted as missed.
        var missed = (ops.size - MemoryPromptSection.MAX_OPS_PER_REPLY).coerceAtLeast(0)
        for (op in ops.take(MemoryPromptSection.MAX_OPS_PER_REPLY)) {
            try {
                when (op) {
                    is MemoryOp.Set -> {
                        val key = op.key.trim().lowercase()
                        val content = op.content.trim().take(MemoryPromptSection.MAX_PROFILE_CHARS)
                        val daoOrNull = profileDao
                        when {
                            // A key outside the closed whitelist is malformed, not merely refused.
                            !UserProfileKeys.isWhitelisted(key) -> dropped++
                            !globalWriteEnabled() || daoOrNull == null || content.isEmpty() -> missed++
                            else -> {
                                val timestamp = now()
                                val record = record(
                                    messageId = messageId,
                                    conversationId = conversationId,
                                    op = MemoryOpRecordEntity.OP_SET,
                                    rowId = key,
                                    content = content,
                                    createdAt = timestamp,
                                    layer = MemoryOpRecordEntity.LAYER_PROFILE,
                                )
                                dao.setProfileWithRecord(
                                    profileDao = daoOrNull,
                                    row = UserProfileEntity(
                                        key = key,
                                        content = content,
                                        updatedAt = timestamp,
                                    ),
                                    record = record,
                                )
                                records += record
                                set++
                            }
                        }
                    }

                    is MemoryOp.Save -> {
                        val content = op.content.trim().take(MemoryPromptSection.MAX_CONTENT_CHARS)
                        if (content.isEmpty() || (op.global && !globalWriteEnabled())) {
                            missed++
                        } else {
                            val timestamp = now()
                            val rowId = newId()
                            val targetScope = if (op.global) MemoryScope.USER else scope
                            val layer = if (op.global) {
                                MemoryOpRecordEntity.LAYER_GLOBAL_EVENT
                            } else {
                                MemoryOpRecordEntity.LAYER_CONVERSATION
                            }
                            val record = record(
                                messageId = messageId,
                                conversationId = conversationId,
                                op = MemoryOpRecordEntity.OP_SAVE,
                                rowId = rowId,
                                content = content,
                                createdAt = timestamp,
                                layer = layer,
                            )
                            dao.saveWithRecord(
                                row = MemoryEntity(
                                    id = rowId,
                                    scope = targetScope,
                                    content = content,
                                    source = source?.takeIf { it.isNotBlank() }
                                        ?: MemoryEntity.SOURCE_MODEL,
                                    createdAt = timestamp,
                                    updatedAt = timestamp,
                                    kind = normalizeKind(op.kind, global = op.global),
                                ),
                                record = record,
                            )
                            records += record
                            saved++
                        }
                    }

                    is MemoryOp.Update -> {
                        val target = resolveRef(op.ref, scope, refToRowId, gRefToRowId)
                        val content = op.content.trim().take(MemoryPromptSection.MAX_CONTENT_CHARS)
                        if (target == null || content.isEmpty()) {
                            missed++
                        } else {
                            val timestamp = now()
                            val record = record(
                                messageId = messageId,
                                conversationId = conversationId,
                                op = MemoryOpRecordEntity.OP_UPDATE,
                                rowId = target.rowId,
                                content = content,
                                createdAt = timestamp,
                                layer = target.layer,
                            )
                            val changed = dao.updateWithRecord(
                                id = target.rowId,
                                scope = target.scope,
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
                    }

                    is MemoryOp.Delete -> {
                        val target = resolveRef(op.ref, scope, refToRowId, gRefToRowId)
                        // The stored record carries the text the transaction read back before the
                        // delete; the only place that can still see it is inside the transaction.
                        val stored = target?.let {
                            dao.deleteWithRecord(
                                id = it.rowId,
                                scope = it.scope,
                                record = record(
                                    messageId = messageId,
                                    conversationId = conversationId,
                                    op = MemoryOpRecordEntity.OP_DELETE,
                                    rowId = it.rowId,
                                    content = MemoryOpRecordEntity.CONTENT_UNAVAILABLE,
                                    createdAt = now(),
                                    layer = it.layer,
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
            set = set,
            missed = missed,
            dropped = dropped,
            records = records,
        )
    }

    /** Which frozen map a ref resolves against decides the scope — the model never names it. */
    private fun resolveRef(
        ref: String,
        conversationScope: String,
        refToRowId: Map<Int, String>,
        gRefToRowId: Map<Int, String>,
    ): RefTarget? {
        val normalized = ref.trim().lowercase()
        return if (normalized.startsWith("g")) {
            val number = normalized.drop(1).toIntOrNull() ?: return null
            gRefToRowId[number]?.let {
                RefTarget(it, MemoryScope.USER, MemoryOpRecordEntity.LAYER_GLOBAL_EVENT)
            }
        } else {
            val number = normalized.toIntOrNull() ?: return null
            refToRowId[number]?.let {
                RefTarget(it, conversationScope, MemoryOpRecordEntity.LAYER_CONVERSATION)
            }
        }
    }

    private data class RefTarget(val rowId: String, val scope: String, val layer: String)

    /** Unknown kinds fall back leniently: global events default to `event`, conversation to `fact`. */
    private fun normalizeKind(kind: String?, global: Boolean): String = when (kind) {
        MemoryEntity.KIND_EVENT, MemoryEntity.KIND_FACT, MemoryEntity.KIND_PREFERENCE,
        MemoryEntity.KIND_PROJECT, MemoryEntity.KIND_CORRECTION,
        -> kind
        else -> if (global) MemoryEntity.KIND_EVENT else MemoryEntity.KIND_FACT
    }

    private fun record(
        messageId: String,
        conversationId: String,
        op: String,
        rowId: String,
        content: String,
        createdAt: Long,
        layer: String,
    ) = MemoryOpRecordEntity(
        id = newRecordId(),
        messageId = messageId,
        conversationId = conversationId,
        op = op,
        rowId = rowId,
        content = content,
        createdAt = createdAt,
        layer = layer,
    )
}