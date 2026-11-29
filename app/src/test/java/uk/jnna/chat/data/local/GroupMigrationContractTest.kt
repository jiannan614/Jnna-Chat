package uk.jnna.chat.data.local

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 of the group-chat specification: v40 → v41 must add the group tables and the five message
 * slots without rewriting anything that already exists.
 *
 * A real migration run needs a v40 file (the instrumented suite owns that); this pins the two ways
 * the step usually breaks — forgetting to register it, and quietly destroying data.
 */
class GroupMigrationContractTest {
    private val database = source("data/local/ChatDatabase.kt")
    private val migration = source("data/local/migration/Migration40To41.kt")

    @Test
    fun `database is on the current version with the group tables registered`() {
        assertTrue(database.contains("const val CURRENT_VERSION = 42"))
        assertTrue(database.contains("MIGRATION_41_42,"))
        assertTrue(database.contains("GroupEntity::class"))
        assertTrue(database.contains("GroupMemberEntity::class"))
        assertTrue(database.contains("abstract fun groupDao(): GroupDao"))
        assertTrue(database.contains("MIGRATION_40_41,"))
    }

    @Test
    fun `the migration only creates and adds, never destroys`() {
        assertTrue(migration.contains("Migration(40, 41)"))
        assertTrue(migration.contains("CREATE TABLE IF NOT EXISTS `groups`"))
        assertTrue(migration.contains("CREATE TABLE IF NOT EXISTS `group_members`"))
        assertTrue(migration.contains("index_group_members_groupId"))
        assertFalse(migration.contains("DROP TABLE"))
        assertFalse(migration.contains("DELETE FROM"))
        // The only rewrites allowed are additive nullable columns on `messages`.
        val alters = Regex("ALTER TABLE").findAll(migration).count()
        val messageAlters = Regex("ALTER TABLE `messages` ADD COLUMN").findAll(migration).count()
        assertTrue("only additive message columns may be altered", alters == messageAlters)
        listOf("senderName", "senderAvatar", "tags", "summary", "watermark").forEach { column ->
            assertTrue(column, migration.contains("ADD COLUMN `$column`"))
        }
    }

    @Test
    fun `a group id is the conversation id so memory scope needs no new column`() {
        // §4: 群聊本身就是一个 conversationId — the foreign key is what enforces that identity.
        assertTrue(migration.contains("FOREIGN KEY(`id`) REFERENCES `conversations`(`id`)"))
        assertTrue(migration.contains("FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`)"))
    }

    private fun source(relative: String): String {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, "app/src/main/java/uk/jnna/chat/$relative")
            if (candidate.isFile) return candidate.readText()
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relative")
    }
}
