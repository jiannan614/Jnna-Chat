package uk.jnna.chat.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archive side of memory: it has to be written with conversations, read back only for
 * conversations that exist, and never break the older `.agora` files users already have.
 */
class MemoryBackupContractTest {
    private val format = source("data/NativeBackupFormat.kt")
    private val exporter = source("data/DataExporter.kt")
    private val reader = source("data/ConversationExportSnapshotReader.kt")
    private val importer = source("data/DataImporter.kt")
    private val autoBackup = source("data/AutoBackupManager.kt")
    private val dataControl = source("ui/settings/datacontrol/SettingsDataControlPage.kt")

    @Test
    fun `archive version eight owns the full memory layer`() {
        assertTrue(format.contains("const val CURRENT_VERSION = 8"))
        assertTrue(format.contains("const val MEMORIES_ENTRY = \"memories.json\""))
        assertTrue(format.contains("internal data class NativeMemoryEntry("))
        // The scope is stored as a conversation id, never as the runtime "conversation:" string.
        assertTrue(format.contains("val conversationId: String"))
        // v8: global events, the profile and the conflict link ride the same entry.
        assertTrue(format.contains("val global: Boolean = false"))
        assertTrue(format.contains("val conflictOf: String? = null"))
        assertTrue(format.contains("internal data class NativeUserProfileEntry("))
        assertTrue(format.contains("val profile: List<NativeUserProfileEntry> = emptyList()"))
    }

    @Test
    fun `memories come from the snapshot connection, not the live database`() {
        // The export boundary is "no process database": the reader opens its own connection and
        // emits memory rows as spool records, the writer only sees the spool.
        assertTrue(reader.contains("memoryDao.allByScope("))
        assertTrue(reader.contains("SnapshotRecord.Memory("))
        assertTrue(exporter.contains("is SnapshotRecord.Memory -> writer.writeMemory("))
        assertTrue(exporter.contains("conversationIdOf(record.entity.scope)"))
        assertFalse(exporter.contains("private val memoryDao"))
        assertFalse(exporter.contains("MemoryDao"))
        // v8: the global bucket and the profile complete the exported layer.
        assertTrue(reader.contains("SnapshotRecord.GlobalMemory("))
        assertTrue(reader.contains("SnapshotRecord.Profile("))
        assertTrue(exporter.contains("is SnapshotRecord.GlobalMemory -> writer.writeGlobalMemory("))
        assertTrue(exporter.contains("is SnapshotRecord.Profile -> writer.writeProfile("))
    }

    @Test
    fun `the memories entry is written after the conversation archive`() {
        val archiveAt = exporter.indexOf("writeConversationArchive(")
        val memoriesAt = exporter.indexOf("writeMemoriesEntry(zip, conversationSpool)")
        assertTrue(archiveAt >= 0 && memoriesAt > archiveAt)
        assertTrue(exporter.contains("recordIterator(conversation.slice, SNAPSHOT_MEMORY)"))
        assertTrue(exporter.contains("NativeBackupFormat.MEMORIES_ENTRY"))
    }

    @Test
    fun `import only restores conversation memories whose conversation exists`() {
        val step = importer.substringAfter("private suspend fun importMemories(")
            .substringBefore("private fun NativeMemoryEntry.toMemoryEntity(")
        assertTrue(step.contains("chatDao.getConversation(entry.conversationId) == null"))
        assertTrue(step.contains("MemoryScope.of(entry.conversationId)"))
        // Dangling rows are skipped per entry, not fail the import.
        assertTrue(step.contains("return@forEach"))
        // Global rows bypass the conversation check; the profile always applies.
        assertTrue(step.contains("MemoryScope.USER"))
        assertTrue(step.contains("profileDao.contentByKey(field.key)"))
    }

    @Test
    fun `append keeps both versions and overwrite replaces by identity without wiping`() {
        val step = importer.substringAfter("private suspend fun importMemories(")
            .substringBefore("private fun NativeMemoryEntry.toMemoryEntity(")
        // Append: identical content is idempotent, different content becomes a linked second version.
        assertTrue(step.contains("dao.rowById(entry.id)"))
        assertTrue(step.contains("conflictOf = existing.id"))
        assertTrue(step.contains("profileDao.setAlt(field.key, field.content, now)"))
        // Overwrite: identity upsert + conflict cleanup; the pre-v8 global-wiping clearAll is gone.
        assertTrue(step.contains("dao.clearConflictLinks(entry.id)"))
        assertFalse(step.contains("dao.clearAll()"))
    }

    @Test
    fun `imports run after the conversation graph commits`() {
        val graphCommit = importer.indexOf("graphCommitted = true")
        val memoryStep = importer.indexOf("memoriesImported = importMemories(")
        assertTrue(graphCommit in 0 until memoryStep)
    }

    @Test
    fun `new backups use the jnna suffix and older archives stay readable`() {
        assertTrue(autoBackup.contains(".jnna"))
        assertTrue(autoBackup.contains("name.endsWith(\".agora\")"))
        assertTrue(dataControl.contains(".jnna"))
        assertFalse(dataControl.contains(".agora"))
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
