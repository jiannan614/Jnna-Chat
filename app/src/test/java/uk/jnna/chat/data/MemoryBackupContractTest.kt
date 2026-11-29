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
    fun `archive version seven owns the memories entry`() {
        assertTrue(format.contains("const val CURRENT_VERSION = 7"))
        assertTrue(format.contains("const val MEMORIES_ENTRY = \"memories.json\""))
        assertTrue(format.contains("internal data class NativeMemoryEntry("))
        // The scope is stored as a conversation id, never as the runtime "conversation:" string.
        assertTrue(format.contains("val conversationId: String"))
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
    fun `import only restores memories whose conversation exists`() {
        val step = importer.substringAfter("private suspend fun importMemories(")
            .substringBefore("private suspend fun stageConversationGraph(")
        assertTrue(step.contains("chatDao.getConversation(entry.conversationId) == null"))
        assertTrue(step.contains("ImportStrategy.REPLACE"))
        assertTrue(step.contains("MemoryScope.of(entry.conversationId)"))
        // Dangling rows are skipped per entry, not fail the import.
        assertTrue(step.contains("return@forEach"))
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
