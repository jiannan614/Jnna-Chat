package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the user-facing `title` label to memories for the unified memory-content page.
 *
 * Additive only: existing rows keep an empty title (the page falls back to the content's first
 * line), injection never reads the column, and no row is rewritten or destroyed.
 */
val MIGRATION_43_44 = object : Migration(43, 44) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `memories` ADD COLUMN `title` TEXT NOT NULL DEFAULT ''")
    }
}