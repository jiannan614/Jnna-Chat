package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the group-chat tables and the five message fields the group flow needs
 * (`development/待落地-群聊式多智能体记忆与上下文方案.md` §6.1–§6.3).
 *
 * Additive only: two new tables, one index each, and five nullable columns on `messages`. Every new
 * column is nullable or has no default requirement, so v40 history keeps decoding and no row is
 * rewritten. `groups.id` deliberately points at `conversations.id` — a group *is* a conversation
 * (§4), which is what lets the memory table keep using `scope = conversation:<id>` unchanged.
 */
val MIGRATION_40_41 = object : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `groups` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `listenMode` TEXT NOT NULL DEFAULT 'all',
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`id`) REFERENCES `conversations`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `group_members` (
                `id` TEXT NOT NULL,
                `groupId` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `rolePrompt` TEXT NOT NULL DEFAULT '',
                `userPrompt` TEXT NOT NULL DEFAULT '',
                `model` TEXT NOT NULL,
                `temperature` REAL NOT NULL,
                `maxOutput` INTEGER NOT NULL,
                `thinkingLevel` TEXT NOT NULL,
                `webSearch` INTEGER NOT NULL DEFAULT 0,
                `avatarUri` TEXT,
                `roleLabel` TEXT NOT NULL DEFAULT '',
                `color` INTEGER NOT NULL,
                `triggers` TEXT NOT NULL DEFAULT '',
                PRIMARY KEY(`id`),
                FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_group_members_groupId` " +
                "ON `group_members` (`groupId`)",
        )
        // §6.3: sender identity for the message header, plus the tag/summary/watermark slots the
        // tag engine (§7) and the compression guards (§8) fill in later packages.
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `senderName` TEXT")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `senderAvatar` TEXT")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `tags` TEXT")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `summary` TEXT")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `watermark` INTEGER")
    }
}
