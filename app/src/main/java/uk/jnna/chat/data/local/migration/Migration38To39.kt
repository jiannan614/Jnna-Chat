package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the per-conversation memory store.
 *
 * Create-only on purpose: v38 databases carry the user's whole chat history, and a destructive
 * shortcut here would be the one migration that loses data. `embeddings` is left exactly as it is
 * (its structure is declared but never read or written since the RAG removal).
 */
val MIGRATION_38_39 = object : Migration(38, 39) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `memories` (
                `id` TEXT NOT NULL,
                `scope` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL DEFAULT 1,
                `source` TEXT NOT NULL DEFAULT 'model',
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_memories_scope_enabled` ON `memories` (`scope`, `enabled`)",
        )
    }
}
