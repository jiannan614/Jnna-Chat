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
    indices = [Index(value = ["scope", "enabled", "createdAt"])],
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
    /**
     * Global-layer classification (`event` / `fact` / `preference` / `project` / `correction`).
     * Only meaningful for [MemoryScope.USER] rows; conversation rows keep the default.
     */
    val kind: String = KIND_FACT,
    /** Global events with `pinned = true` survive the injection cap; conversation rows ignore it. */
    val pinned: Boolean = false,
    /** Reserved for future statistics; no retrieval logic reads it (full injection by design). */
    val hitCount: Int = 0,
    /**
     * User-facing label for the memory-content page; never injected and never written by the
     * model protocol. Empty means "show the content's first line instead".
     */
    val title: String = "",
    /**
     * Append-import conflict link (数据控制): when an imported row carries an id that already
     * exists with *different* content, the importer keeps both — the existing row stays, and the
     * imported version lands as a new row whose [conflictOf] points at the original id. The read
     * path renders the pair as 版本1/版本2 and the protocol asks the user which one to keep.
     * Null for ordinary rows; an orphaned link (original deleted) renders as a normal row.
     */
    val conflictOf: String? = null,
) {
    companion object {
        const val SOURCE_MODEL = "model"
        const val SOURCE_MANUAL = "manual"

        const val KIND_EVENT = "event"
        const val KIND_FACT = "fact"
        const val KIND_PREFERENCE = "preference"
        const val KIND_PROJECT = "project"
        const val KIND_CORRECTION = "correction"
    }
}

/**
 * Scope shapes: one window one memory (phase one), plus the single global bucket (phase two).
 * The global scope is a fixed constant — single user, purely local, no uid needed.
 */
internal object MemoryScope {
    private const val PREFIX = "conversation:"

    /** The one global bucket: user profile events live here, shared across conversations. */
    const val USER = "user:local"

    fun of(conversationId: String): String = PREFIX + conversationId

    fun conversationIdOf(scope: String): String? =
        scope.removePrefix(PREFIX).takeIf { it != scope && it.isNotBlank() }

    fun isGlobal(scope: String): Boolean = scope == USER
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

    /** Memory-content page save: the user-edited name and text land in one write. */
    @Query(
        """
        UPDATE memories SET title = :title, content = :content, updatedAt = :updatedAt
        WHERE id = :id AND scope = :scope
        """,
    )
    suspend fun updateTitleAndContent(
        id: String,
        scope: String,
        title: String,
        content: String,
        updatedAt: Long,
    ): Int

    @Query("DELETE FROM memories WHERE id = :id AND scope = :scope")
    suspend fun delete(id: String, scope: String): Int

    /** Conversation deletion cascade; explicit because scope is a string, not a foreign key. */
    @Query("DELETE FROM memories WHERE scope = :scope")
    suspend fun deleteByScope(scope: String)

    @Query("DELETE FROM memories")
    suspend fun clearAll()

    /**
     * Conflict cleanup: drop every link touching [id] (its own marker and any version pointing at
     * it). Used by overwrite-import and manual resolution so a settled fact stops rendering as a
     * 版本1/版本2 pair.
     */
    @Query("UPDATE memories SET conflictOf = NULL WHERE id = :id OR conflictOf = :id")
    suspend fun clearConflictLinks(id: String): Int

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

    /** Append-import identity read: the whole row, so content equality decides skip vs conflict. */
    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun rowById(id: String): MemoryEntity?

    /**
     * The card's read: this message's records, each joined to the live row state.
     *
     * `COALESCE(m.enabled, 0)` is deliberate. A missing row means the fact is definitely no longer
     * injected — the user hard-deleted it in settings, or the record describes a `delete` — and the
     * card must show that, not a stale "remembered" line. Profile records join `user_profile`
     * instead: a cleared field is the profile equivalent of a deleted row.
     */
    @Query(
        """
        SELECT r.id AS id, r.messageId AS messageId, r.conversationId AS conversationId,
               r.op AS op, r.rowId AS rowId,
               r.content AS content, r.createdAt AS createdAt, r.layer AS layer,
               CASE WHEN r.layer = 'profile'
                    THEN (CASE WHEN p.key IS NOT NULL THEN 1 ELSE 0 END)
                    ELSE COALESCE(m.enabled, 0) END AS enabled
        FROM memory_op_records r
        LEFT JOIN memories m ON m.id = r.rowId AND r.layer != 'profile'
        LEFT JOIN user_profile p ON p.key = r.rowId AND r.layer = 'profile'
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
     * Profile upsert + record in one transaction.
     *
     * Lives on [MemoryDao] because it owns the audit table; [profileDao] must come from the same
     * database instance so both writes join this transaction. Same invariant as [saveWithRecord]:
     * the card must never claim a profile write that did not happen.
     */
    @Transaction
    suspend fun setProfileWithRecord(
        profileDao: UserProfileDao,
        row: UserProfileEntity,
        record: MemoryOpRecordEntity,
    ) {
        profileDao.upsert(row)
        insertRecord(record)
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
