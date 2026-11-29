package uk.jnna.chat.data.local

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of the memory upgrades that a unit test can actually see: the version, the
 * registration, and the shape of the SQL. A real migration run needs an older database file, which
 * the instrumented suite owns; this guards the two ways the step usually goes wrong — forgetting to
 * register it, and quietly touching an existing table.
 */
class MemoryMigrationContractTest {
    private val database = source("data/local/ChatDatabase.kt")
    private val memoryMigration = source("data/local/migration/Migration38To39.kt")
    private val recordsMigration = source("data/local/migration/Migration39To40.kt")

    @Test
    fun `database is on version 41 with both memory tables registered`() {
        assertTrue(database.contains("const val CURRENT_VERSION = 42"))
        assertTrue(database.contains("MemoryEntity::class"))
        assertTrue(database.contains("MemoryOpRecordEntity::class"))
        assertTrue(database.contains("abstract fun memoryDao(): MemoryDao"))
        assertTrue(database.contains("MIGRATION_38_39,"))
        assertTrue(database.contains("MIGRATION_39_40,"))
    }

    @Test
    fun `migration creates the table and index and touches nothing else`() {
        assertTrue(memoryMigration.contains("Migration(38, 39)"))
        assertTrue(memoryMigration.contains("CREATE TABLE IF NOT EXISTS `memories`"))
        assertTrue(memoryMigration.contains("index_memories_scope_enabled"))
        assertFalse(memoryMigration.contains("DROP TABLE"))
        assertFalse(memoryMigration.contains("ALTER TABLE"))
        // Create-only: no row destruction either (the legacy embeddings table keeps its contents).
        assertFalse(memoryMigration.contains("DELETE FROM"))
    }

    @Test
    fun `the records migration only creates its own table and indices`() {
        assertTrue(recordsMigration.contains("Migration(39, 40)"))
        assertTrue(recordsMigration.contains("CREATE TABLE IF NOT EXISTS `memory_op_records`"))
        // The card queries by message; the conversation cascade deletes by conversation id.
        assertTrue(recordsMigration.contains("index_memory_op_records_messageId"))
        assertTrue(recordsMigration.contains("index_memory_op_records_conversationId"))
        // Nothing existing may be rewritten: v39 carries the whole history and the memories.
        assertFalse(recordsMigration.contains("DROP TABLE"))
        assertFalse(recordsMigration.contains("ALTER TABLE"))
        assertFalse(recordsMigration.contains("DELETE FROM"))
        assertFalse(recordsMigration.contains("UPDATE "))
    }

    @Test
    fun `messages still gain no memory columns`() {
        // development/memory.md §5: the card reads its own table, so the message row stays unchanged
        // in both upgrade steps. A new `memory_ops` column here would be the contract breaking.
        assertFalse(memoryMigration.contains("messages"))
        assertFalse(recordsMigration.contains("ALTER TABLE `messages`"))
        assertFalse(database.contains("memoryOpRecords TEXT"))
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
