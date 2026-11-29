package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the group fact-card store (`development/待落地-群聊式多智能体记忆与上下文方案.md` §6.4).
 *
 * Create-only: one table and one index. The owner decided on 2026-11-28 that fact cards get their
 * own table rather than being folded into `memories`, because the memory board answers "which role
 * stored what" while a fact card is a conclusion distilled from the thread.
 */
val MIGRATION_41_42 = object : Migration(41, 42) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `group_fact_cards` (
                `id` TEXT NOT NULL,
                `groupId` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `conclusion` TEXT NOT NULL,
                `entitiesJson` TEXT NOT NULL DEFAULT '[]',
                `sourceMsgIdsJson` TEXT NOT NULL DEFAULT '[]',
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_group_fact_cards_groupId` " +
                "ON `group_fact_cards` (`groupId`)",
        )
    }
}
