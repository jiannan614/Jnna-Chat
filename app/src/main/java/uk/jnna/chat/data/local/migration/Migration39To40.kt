package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the per-reply memory operation records the in-message card renders.
 *
 * Create-only on purpose, for the same reason as [MIGRATION_38_39]: a v39 database holds the user's
 * whole history plus their memories, and nothing about this feature justifies rewriting an existing
 * table. Messages stay exactly as they are — the card reads its own table, not a new message column
 * (the contract: the card owns its own table and the message row stays unchanged).
 *
 * Old replies simply have no records, so they show no card. That is the correct answer, not a gap:
 * the operations of those turns were applied before records existed and cannot be reconstructed.
 */
val MIGRATION_39_40 = object : Migration(39, 40) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `memory_op_records` (
                `id` TEXT NOT NULL,
                `messageId` TEXT NOT NULL,
                `conversationId` TEXT NOT NULL,
                `op` TEXT NOT NULL,
                `rowId` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_memory_op_records_messageId` " +
                "ON `memory_op_records` (`messageId`)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_memory_op_records_conversationId` " +
                "ON `memory_op_records` (`conversationId`)",
        )
    }
}
