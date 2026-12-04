package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Append-import conflict columns (数据控制 追加/覆盖).
 *
 * `memories.conflictOf` links an imported second version to the original row id;
 * `user_profile.altContent` / `altUpdatedAt` park a conflicting imported field value.
 *
 * Additive only: every existing row keeps NULL links, injection renders exactly as before,
 * and no row is rewritten or destroyed.
 */
val MIGRATION_44_45 = object : Migration(44, 45) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `memories` ADD COLUMN `conflictOf` TEXT")
        db.execSQL("ALTER TABLE `user_profile` ADD COLUMN `altContent` TEXT")
        db.execSQL("ALTER TABLE `user_profile` ADD COLUMN `altUpdatedAt` INTEGER")
    }
}