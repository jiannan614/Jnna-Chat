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
    fun `database is on version 47 with all memory tables registered`() {
        // Group overhaul Step 1 bumped 45 → 46 (five additive group columns); §15 bumped 46 → 47 for
        // `conversations.isArchived`. The memory tables and their migrations are untouched by
        // either step, so only the version pin moves with them.
        assertTrue(database.contains("const val CURRENT_VERSION = 47"))
        assertTrue(database.contains("MemoryEntity::class"))
        assertTrue(database.contains("MemoryOpRecordEntity::class"))
        assertTrue(database.contains("UserProfileEntity::class"))
        assertTrue(database.contains("abstract fun memoryDao(): MemoryDao"))
        assertTrue(database.contains("abstract fun userProfileDao(): UserProfileDao"))
        assertTrue(database.contains("MIGRATION_38_39,"))
        assertTrue(database.contains("MIGRATION_39_40,"))
        assertTrue(database.contains("MIGRATION_42_43,"))
        assertTrue(database.contains("MIGRATION_43_44,"))
        assertTrue(database.contains("MIGRATION_44_45,"))
    }

    @Test
    fun `the conflict migration only adds nullable link columns`() {
        val conflictMigration = source("data/local/migration/Migration44To45.kt")
        assertTrue(conflictMigration.contains("Migration(44, 45)"))
        assertTrue(conflictMigration.contains("ADD COLUMN `conflictOf` TEXT"))
        assertTrue(conflictMigration.contains("ADD COLUMN `altContent` TEXT"))
        assertTrue(conflictMigration.contains("ADD COLUMN `altUpdatedAt` INTEGER"))
        // Additive only: every existing row keeps NULL links and survives untouched.
        assertFalse(conflictMigration.contains("DROP TABLE"))
        assertFalse(conflictMigration.contains("DELETE FROM"))
        assertFalse(conflictMigration.contains("UPDATE "))
    }

    @Test
    fun `the title migration only adds the label column`() {
        val titleMigration = source("data/local/migration/Migration43To44.kt")
        assertTrue(titleMigration.contains("Migration(43, 44)"))
        assertTrue(titleMigration.contains("ADD COLUMN `title` TEXT NOT NULL DEFAULT ''"))
        // Additive only: existing rows keep an empty title and survive untouched.
        assertFalse(titleMigration.contains("DROP TABLE"))
        assertFalse(titleMigration.contains("DELETE FROM"))
        assertFalse(titleMigration.contains("UPDATE "))
    }

    @Test
    fun `the global-layer migration is additive and never destroys rows`() {
        val globalMigration = source("data/local/migration/Migration42To43.kt")
        assertTrue(globalMigration.contains("Migration(42, 43)"))
        assertTrue(globalMigration.contains("ADD COLUMN `kind`"))
        assertTrue(globalMigration.contains("ADD COLUMN `pinned`"))
        assertTrue(globalMigration.contains("ADD COLUMN `hitCount`"))
        assertTrue(globalMigration.contains("ADD COLUMN `layer`"))
        assertTrue(globalMigration.contains("CREATE TABLE IF NOT EXISTS `user_profile`"))
        assertTrue(globalMigration.contains("index_memories_scope_enabled_createdAt"))
        // Additive only: existing conversation memories survive the upgrade untouched.
        assertFalse(globalMigration.contains("DROP TABLE"))
        assertFalse(globalMigration.contains("DELETE FROM"))
        assertFalse(globalMigration.contains("UPDATE "))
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
