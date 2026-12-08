package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Group overhaul §2.2 / §2.4 / §10.1: five additive columns across two tables.
 *
 * `group_members.sortOrder` / `group_members.imageGeneration` and
 * `groups.avatarUri` / `groups.imageGenModel` / `groups.maxImagesPerTurn`.
 *
 * Additive only, no row is rewritten: `sortOrder` defaults to 0 and the queries order by
 * `sortOrder ASC, rowid ASC`, so an existing group keeps the exact order it had before the step
 * (§10.2 — `rowid` is monotonic and never reused, which makes "all zero" equivalent to today's
 * `ORDER BY rowid`). `imageGeneration` defaults to off: drawing costs the owner's key, so no member
 * gains the ability by upgrading.
 */
val MIGRATION_45_46 = object : Migration(45, 46) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `group_members` ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `group_members` ADD COLUMN `imageGeneration` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `groups` ADD COLUMN `avatarUri` TEXT")
        db.execSQL("ALTER TABLE `groups` ADD COLUMN `imageGenModel` TEXT")
        db.execSQL("ALTER TABLE `groups` ADD COLUMN `maxImagesPerTurn` INTEGER NOT NULL DEFAULT 1")
    }
}
