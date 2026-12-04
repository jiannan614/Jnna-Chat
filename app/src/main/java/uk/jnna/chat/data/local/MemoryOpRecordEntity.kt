package uk.jnna.chat.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One line of the "what this reply remembered" card, written in the same transaction as the memory
 * write it describes.
 *
 * This is an audit trail, not a second source of truth: the live row in `memories` (and its
 * `enabled` flag) still decides whether a fact is injected. The record only remembers *what
 * happened in this turn* — the text as it was saved, updated, or deleted — so the card can render it
 * after a restart without re-parsing the `<memory_ops>` protocol block (there is exactly one parser,
 * `MemoryMarkup`, and messages are stored already stripped).
 *
 * [messageId] ties a record to the assistant reply that produced it, which is also why the table has
 * its own index: the card query is always "records of this one message".
 */
@Entity(
    tableName = "memory_op_records",
    indices = [
        Index(value = ["messageId"]),
        // Conversation deletion cascades by id, and `scope` is a string rather than a foreign key.
        Index(value = ["conversationId"]),
    ],
)
data class MemoryOpRecordEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val conversationId: String,
    /** [OP_SAVE] / [OP_UPDATE] / [OP_DELETE] / [OP_SET]; refused operations produce no record. */
    val op: String,
    /** Row id in `memories`, or the profile key for [OP_SET]; delete/disable target it. */
    val rowId: String,
    val content: String,
    val createdAt: Long,
    /** Which layer this write landed in: conversation / profile / global_event. */
    val layer: String = LAYER_CONVERSATION,
) {
    companion object {
        const val OP_SAVE = "save"
        const val OP_UPDATE = "update"
        const val OP_DELETE = "delete"
        const val OP_SET = "set"

        const val LAYER_CONVERSATION = "conversation"
        const val LAYER_PROFILE = "profile"
        const val LAYER_GLOBAL_EVENT = "global_event"

        /**
         * Stored verbatim when a deleted row's content could not be read back. Deliberately not a
         * localized resource: a record is durable data written once, and the alternative — storing
         * an empty string — would render an empty line.
         */
        const val CONTENT_UNAVAILABLE = "（原内容不可用）"
    }
}

/**
 * A record joined with the current state of its memory row.
 *
 * [enabled] is false when the row was disabled from the card, hard-deleted from the settings page,
 * or is simply gone (a `delete` record). The card renders that as grey text with a strike-through,
 * which is also the honest answer: that fact is no longer injected into the next request.
 */
data class MemoryOpRecordView(
    val id: String,
    val messageId: String,
    val conversationId: String,
    val op: String,
    val rowId: String,
    val content: String,
    val createdAt: Long,
    val enabled: Boolean,
    val layer: String = MemoryOpRecordEntity.LAYER_CONVERSATION,
)
