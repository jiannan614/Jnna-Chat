package uk.jnna.chat.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * One long-term fact the model decided to remember about the user.
 *
 * Scope is the conversation, never the profile: the owner chose "严格一个窗口一份记忆", so a new
 * chat starts blank and no fact leaks between windows. [id] is a local UUID and has nothing to do
 * with the `[1] [2]` numbers the model sees — those are regenerated from [createdAt] order on every
 * request and never stored (see `MemoryPromptSection`).
 *
 * [createdAt] is the only ordering input (append-only): a new row goes to the end of the injected
 * list, so a write only invalidates the prompt-cache suffix instead of reshuffling the whole block.
 */
@Entity(
    tableName = "memories",
    indices = [Index(value = ["scope", "enabled"])],
)
data class MemoryEntity(
    @PrimaryKey val id: String,
    val scope: String,
    val content: String,
    val enabled: Boolean = true,
    /** `model` for protocol writes; kept open so a later phase can add manual rows. */
    val source: String = SOURCE_MODEL,
    val createdAt: Long,
    val updatedAt: Long,
) {
    companion object {
        const val SOURCE_MODEL = "model"
        const val SOURCE_MANUAL = "manual"
    }
}

/** The only scope shape in phase one: one window, one memory. */
internal object MemoryScope {
    private const val PREFIX = "conversation:"

    fun of(conversationId: String): String = PREFIX + conversationId

    fun conversationIdOf(scope: String): String? =
        scope.removePrefix(PREFIX).takeIf { it != scope && it.isNotBlank() }
}

@Dao
interface MemoryDao {
    /** Export read, one conversation at a time. */
    @Query("SELECT * FROM memories WHERE scope = :scope ORDER BY createdAt ASC")
    suspend fun allByScope(scope: String): List<MemoryEntity>

    /** Injection read: the newest rows are only reached after the oldest, which keeps `[n]` stable. */
    @Query("SELECT * FROM memories WHERE scope = :scope AND enabled = 1 ORDER BY createdAt ASC")
    suspend fun enabledByScope(scope: String): List<MemoryEntity>

    /** Management read: newest activity first, so the settings page shows fresh groups on top. */
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(row: MemoryEntity)

    /** `AND scope` is the isolation guarantee: an id from another conversation can never match. */
    @Query(
        """
        UPDATE memories SET content = :content, updatedAt = :updatedAt
        WHERE id = :id AND scope = :scope
        """,
    )
    suspend fun updateContent(id: String, scope: String, content: String, updatedAt: Long): Int

    @Query("DELETE FROM memories WHERE id = :id AND scope = :scope")
    suspend fun delete(id: String, scope: String): Int

    /** Conversation deletion cascade; explicit because scope is a string, not a foreign key. */
    @Query("DELETE FROM memories WHERE scope = :scope")
    suspend fun deleteByScope(scope: String)

    @Query("DELETE FROM memories")
    suspend fun clearAll()

    /** Export read: every row, scoped by conversation id on the way into the archive. */
    @Query("SELECT * FROM memories")
    suspend fun allRows(): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM memories WHERE scope = :scope AND enabled = 1")
    suspend fun countByScope(scope: String): Int

    // ── Operation records: the in-message "what this reply remembered" card ──────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecord(record: MemoryOpRecordEntity)

    @Query("SELECT content FROM memories WHERE id = :id AND scope = :scope")
    suspend fun contentById(id: String, scope: String): String?

    /**
     * The card's read: this message's records, each joined to the live row state.
     *
     * `COALESCE(m.enabled, 0)` is deliberate. A missing row means the fact is definitely no longer
     * injected — the user hard-deleted it in settings, or the record describes a `delete` — and the
     * card must show that, not a stale "remembered" line.
     */
    @Query(
        """
        SELECT r.id AS id, r.messageId AS messageId, r.conversationId AS conversationId,
               r.op AS op, r.rowId AS rowId,
               r.content AS content, r.createdAt AS createdAt,
               COALESCE(m.enabled, 0) AS enabled
        FROM memory_op_records r
        LEFT JOIN memories m ON m.id = r.rowId
        WHERE r.messageId = :messageId
        ORDER BY r.createdAt ASC, r.id ASC
        """,
    )
    fun observeRecordsByMessageId(messageId: String): Flow<List<MemoryOpRecordView>>

    /** `id` breaks timestamp ties so the card's row order is stable within one millisecond. */
    @Query(
        "SELECT * FROM memory_op_records WHERE messageId = :messageId " +
            "ORDER BY createdAt ASC, id ASC",
    )
    suspend fun recordsByMessageId(messageId: String): List<MemoryOpRecordEntity>

    /** Conversation cascade; `conversationId` is a string column, not a foreign key. */
    @Query("DELETE FROM memory_op_records WHERE conversationId = :conversationId")
    suspend fun deleteRecordsByConversation(conversationId: String)

    @Query("DELETE FROM memory_op_records WHERE messageId = :messageId")
    suspend fun deleteRecordsByMessageId(messageId: String)

    /** Soft delete used by the card: the row stays, stops being injected, and keeps its history. */
    @Query("UPDATE memories SET enabled = :enabled WHERE id = :id AND scope = :scope")
    suspend fun setEnabled(id: String, scope: String, enabled: Boolean): Int

    /**
     * Save + record in one transaction.
     *
     * The audit record and the row it describes must never be able to disagree: a committed memory
     * with no record hides the operation from the card, and a record with no memory claims
     * something that cannot be injected.
     */
    @Transaction
    suspend fun saveWithRecord(row: MemoryEntity, record: MemoryOpRecordEntity) {
        insert(row)
        insertRecord(record)
    }

    /** Update + record; the record is written only when the row actually changed. */
    @Transaction
    suspend fun updateWithRecord(
        id: String,
        scope: String,
        content: String,
        updatedAt: Long,
        record: MemoryOpRecordEntity,
    ): Boolean {
        val changed = updateContent(id, scope, content, updatedAt) > 0
        if (changed) insertRecord(record)
        return changed
    }

    /**
     * Delete + record, reading the deleted text inside the same transaction.
     *
     * The card has to show *what* was deleted, and the model's `delete` op carries only a reference
     * number. Reading outside this transaction could see a row the delete then misses (or the
     * reverse); reading inside it cannot. Returns the record actually stored, or null when nothing
     * matched (a borrowed id from another conversation, or a stale reference).
     */
    @Transaction
    suspend fun deleteWithRecord(
        id: String,
        scope: String,
        record: MemoryOpRecordEntity,
    ): MemoryOpRecordEntity? {
        val original = contentById(id, scope)
        if (delete(id, scope) <= 0) return null
        val stored = record.copy(content = original ?: MemoryOpRecordEntity.CONTENT_UNAVAILABLE)
        insertRecord(stored)
        return stored
    }
}
