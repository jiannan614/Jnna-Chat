package uk.jnna.chat.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MemoryDaoTest {
    private fun database(): ChatDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        ChatDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun row(
        id: String,
        conversationId: String,
        content: String = id,
        createdAt: Long = 1L,
        enabled: Boolean = true,
    ) = MemoryEntity(
        id = id,
        scope = MemoryScope.of(conversationId),
        content = content,
        enabled = enabled,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    @Test
    fun enabledReadIsScopedAndOrderedByCreation() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.insert(row("b", "c1", createdAt = 20))
            dao.insert(row("a", "c1", createdAt = 10))
            dao.insert(row("off", "c1", createdAt = 15, enabled = false))
            dao.insert(row("other", "c2", createdAt = 30))

            assertEquals(listOf("a", "b"), dao.enabledByScope(MemoryScope.of("c1")).map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun updateAndDeleteRequireTheOwningScope() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.insert(row("a", "c1", content = "原文"))

            assertEquals(0, dao.updateContent("a", MemoryScope.of("c2"), "改写", 5L))
            assertEquals(0, dao.delete("a", MemoryScope.of("c2")))
            assertEquals("原文", dao.enabledByScope(MemoryScope.of("c1")).single().content)

            assertEquals(1, dao.updateContent("a", MemoryScope.of("c1"), "改写", 5L))
            assertEquals("改写", dao.enabledByScope(MemoryScope.of("c1")).single().content)
            assertEquals(1, dao.delete("a", MemoryScope.of("c1")))
            assertTrue(dao.enabledByScope(MemoryScope.of("c1")).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun deleteByScopeRemovesOnlyThatConversation() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.insert(row("a", "c1"))
            dao.insert(row("b", "c2"))

            dao.deleteByScope(MemoryScope.of("c1"))

            assertTrue(dao.enabledByScope(MemoryScope.of("c1")).isEmpty())
            assertEquals(listOf("b"), dao.enabledByScope(MemoryScope.of("c2")).map { it.id })
            assertEquals(1, dao.observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun clearAllEmptiesEveryConversation() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.insert(row("a", "c1"))
            dao.insert(row("b", "c2"))

            dao.clearAll()

            assertTrue(dao.observeAll().first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun scopeRoundTripsThroughItsConversationId() {
        val scope = MemoryScope.of("conv-42")
        assertEquals("conversation:conv-42", scope)
        assertEquals("conv-42", MemoryScope.conversationIdOf(scope))
        assertEquals(null, MemoryScope.conversationIdOf("global"))
    }

    // ── Operation records (the in-message card) ──────────────────────────────────────────

    private fun record(
        id: String,
        messageId: String = "reply-1",
        conversationId: String = "c1",
        op: String = MemoryOpRecordEntity.OP_SAVE,
        rowId: String,
        content: String = "x",
        createdAt: Long = 1L,
    ) = MemoryOpRecordEntity(
        id = id,
        messageId = messageId,
        conversationId = conversationId,
        op = op,
        rowId = rowId,
        content = content,
        createdAt = createdAt,
    )

    @Test
    fun saveWritesTheRowAndItsRecordTogether() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.saveWithRecord(row("a", "c1", content = "事实"), record("op-1", rowId = "a", content = "事实"))

            assertEquals(listOf("事实"), dao.enabledByScope(MemoryScope.of("c1")).map { it.content })
            val view = dao.observeRecordsByMessageId("reply-1").first().single()
            assertEquals("事实", view.content)
            assertEquals("a", view.rowId)
            assertTrue(view.enabled)
            assertEquals("c1", view.conversationId)
        } finally {
            db.close()
        }
    }

    @Test
    fun updateWritesARecordOnlyWhenTheRowChanged() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.saveWithRecord(row("a", "c1", content = "旧"), record("op-0", rowId = "a", content = "旧"))

            val changed = dao.updateWithRecord(
                id = "a",
                scope = MemoryScope.of("c1"),
                content = "新",
                updatedAt = 2L,
                record = record("op-1", op = MemoryOpRecordEntity.OP_UPDATE, rowId = "a", content = "新"),
            )
            // A borrowed id from another conversation must not produce a record either.
            val missed = dao.updateWithRecord(
                id = "a",
                scope = MemoryScope.of("c2"),
                content = "越权",
                updatedAt = 3L,
                record = record("op-2", op = MemoryOpRecordEntity.OP_UPDATE, rowId = "a", content = "越权"),
            )

            assertTrue(changed)
            assertFalse(missed)
            assertEquals(
                listOf(MemoryOpRecordEntity.OP_SAVE, MemoryOpRecordEntity.OP_UPDATE),
                dao.recordsByMessageId("reply-1").map { it.op },
            )
            assertEquals(listOf("op-0", "op-1"), dao.recordsByMessageId("reply-1").map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun deleteCapturesTheRemovedTextInsideTheTransaction() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.saveWithRecord(row("a", "c1", content = "要被删掉的事实"), record("op-0", rowId = "a"))

            val stored = dao.deleteWithRecord(
                id = "a",
                scope = MemoryScope.of("c1"),
                record = record(
                    "op-1",
                    op = MemoryOpRecordEntity.OP_DELETE,
                    rowId = "a",
                    content = MemoryOpRecordEntity.CONTENT_UNAVAILABLE,
                ),
            )

            assertEquals("要被删掉的事实", stored?.content)
            assertTrue(dao.observeAll().first().isEmpty())
            // The card still shows the deleted line, now as "no longer remembered".
            val view = dao.observeRecordsByMessageId("reply-1").first()
                .single { it.op == MemoryOpRecordEntity.OP_DELETE }
            assertEquals("要被删掉的事实", view.content)
            assertFalse(view.enabled)
            // Nothing to delete → no record.
            assertNull(
                dao.deleteWithRecord(
                    id = "a",
                    scope = MemoryScope.of("c1"),
                    record = record("op-2", op = MemoryOpRecordEntity.OP_DELETE, rowId = "a"),
                ),
            )
            assertEquals(2, dao.recordsByMessageId("reply-1").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun aDisabledOrMissingRowRendsItsRecordAsNotEnabled() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.saveWithRecord(row("a", "c1"), record("op-1", rowId = "a"))
            dao.saveWithRecord(row("b", "c1"), record("op-2", rowId = "b"))

            assertEquals(1, dao.setEnabled("a", MemoryScope.of("c1"), enabled = false))
            // `b` is hard-deleted the way the settings page's delete does it.
            dao.delete("b", MemoryScope.of("c1"))

            val views = dao.observeRecordsByMessageId("reply-1").first().associateBy { it.rowId }
            assertFalse(views.getValue("a").enabled)
            assertFalse(views.getValue("b").enabled)
            assertTrue(dao.enabledByScope(MemoryScope.of("c1")).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun recordsAreScopedToTheirMessageAndClearedWithTheirConversation() = runTest {
        val db = database()
        try {
            val dao = db.memoryDao()
            dao.saveWithRecord(row("a", "c1"), record("op-1", messageId = "reply-1", rowId = "a"))
            dao.saveWithRecord(row("b", "c1"), record("op-2", messageId = "reply-2", rowId = "b"))
            dao.saveWithRecord(row("c", "c2"), record("op-3", messageId = "reply-3", conversationId = "c2", rowId = "c"))

            assertEquals(listOf("op-1"), dao.observeRecordsByMessageId("reply-1").first().map { it.id })

            dao.deleteRecordsByConversation("c1")

            assertTrue(dao.observeRecordsByMessageId("reply-1").first().isEmpty())
            assertTrue(dao.observeRecordsByMessageId("reply-2").first().isEmpty())
            assertEquals(listOf("op-3"), dao.observeRecordsByMessageId("reply-3").first().map { it.id })
        } finally {
            db.close()
        }
    }
}
