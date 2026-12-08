package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v46 → v47: the drawer gains an 归档 section, so a conversation needs to remember that it was
 * put there.
 *
 * Additive only: `isArchived` defaults to 0, so every existing conversation stays in the main
 * list exactly where it was, and archiving never rewrites a row's content or its `lastUpdated`.
 */
val MIGRATION_46_47 = object : Migration(46, 47) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isArchived` INTEGER NOT NULL DEFAULT 0")
    }
}
