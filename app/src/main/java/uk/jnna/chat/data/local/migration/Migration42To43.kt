package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the global memory layer on top of the per-conversation store.
 *
 * Additive only: `memories` gains `kind` / `pinned` / `hitCount` (existing rows keep working as
 * conversation memories via the defaults), the audit table gains `layer`, and the fixed-key
 * `user_profile` table is created. The memories index is widened to cover the createdAt ordering
 * both layers read with; no row is rewritten or destroyed.
 */
val MIGRATION_42_43 = object : Migration(42, 43) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `memories` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'fact'")
        db.execSQL("ALTER TABLE `memories` ADD COLUMN `pinned` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `memories` ADD COLUMN `hitCount` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("DROP INDEX IF EXISTS `index_memories_scope_enabled`")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_memories_scope_enabled_createdAt` " +
                "ON `memories` (`scope`, `enabled`, `createdAt`)",
        )
        db.execSQL(
            "ALTER TABLE `memory_op_records` ADD COLUMN `layer` TEXT NOT NULL DEFAULT 'conversation'",
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `user_profile` (
                `key` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`key`)
            )
            """.trimIndent(),
        )
    }
}