package uk.jnna.chat.viewmodel

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.MemoryOp
import uk.jnna.chat.data.local.MemoryDao
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryOpRecordView
import uk.jnna.chat.data.local.MemoryScope

/** In-memory stand-in for the Room DAO; the SQL-level isolation is covered by [MemoryDaoTest]. */
internal class FakeMemoryDao(
    private val failOnInsert: Boolean = false,
) : MemoryDao {
    val rows = mutableListOf<MemoryEntity>()
    val records = mutableListOf<MemoryOpRecordEntity>()

    override suspend fun allByScope(scope: String): List<MemoryEntity> =
        rows.filter { it.scope == scope }.sortedBy { it.createdAt }

    override suspend fun enabledByScope(scope: String): List<MemoryEntity> =
        rows.filter { it.scope == scope && it.enabled }.sortedBy { it.createdAt }

    override fun observeAll(): Flow<List<MemoryEntity>> = flowOf(rows.sortedByDescending { it.updatedAt })

    override suspend fun insert(row: MemoryEntity) {
        if (failOnInsert) error("disk full")
        // Room inserts with OnConflictStrategy.REPLACE; the fake must overwrite by id too.
        rows.removeAll { it.id == row.id }
        rows += row
    }

    override suspend fun updateContent(id: String, scope: String, content: String, updatedAt: Long): Int {
        val index = rows.indexOfFirst { it.id == id && it.scope == scope }
        if (index < 0) return 0
        rows[index] = rows[index].copy(content = content, updatedAt = updatedAt)
        return 1
    }

    override suspend fun updateTitleAndContent(
        id: String,
        scope: String,
        title: String,
        content: String,
        updatedAt: Long,
    ): Int {
        val index = rows.indexOfFirst { it.id == id && it.scope == scope }
        if (index < 0) return 0
        rows[index] = rows[index].copy(title = title, content = content, updatedAt = updatedAt)
        return 1
    }

    override suspend fun delete(id: String, scope: String): Int {
        val removed = rows.removeAll { it.id == id && it.scope == scope }
        return if (removed) 1 else 0
    }

    override suspend fun deleteByScope(scope: String) {
        rows.removeAll { it.scope == scope }
        val conversationId = MemoryScope.conversationIdOf(scope)
        records.removeAll { it.conversationId == conversationId }
    }

    override suspend fun clearAll() {
        rows.clear()
        records.clear()
    }

    override suspend fun allRows(): List<MemoryEntity> = rows.toList()

    override suspend fun countByScope(scope: String): Int =
        rows.count { it.scope == scope && it.enabled }

    override suspend fun insertRecord(record: MemoryOpRecordEntity) {
        records += record
    }

    override suspend fun contentById(id: String, scope: String): String? =
        rows.firstOrNull { it.id == id && it.scope == scope }?.content

    override suspend fun rowById(id: String): MemoryEntity? = rows.firstOrNull { it.id == id }

    override suspend fun clearConflictLinks(id: String): Int {
        var touched = 0
        rows.forEachIndexed { index, row ->
            if (row.id == id || row.conflictOf == id) {
                rows[index] = row.copy(conflictOf = null)
                touched++
            }
        }
        return touched
    }

    override fun observeRecordsByMessageId(messageId: String): Flow<List<MemoryOpRecordView>> =
        flowOf(recordsFor(messageId))

    override suspend fun recordsByMessageId(messageId: String): List<MemoryOpRecordEntity> =
        records.filter { it.messageId == messageId }.sortedBy { it.createdAt }

    override suspend fun deleteRecordsByConversation(conversationId: String) {
        records.removeAll { it.conversationId == conversationId }
    }

    override suspend fun deleteRecordsByMessageId(messageId: String) {
        records.removeAll { it.messageId == messageId }
    }

    override suspend fun setEnabled(id: String, scope: String, enabled: Boolean): Int {
        val index = rows.indexOfFirst { it.id == id && it.scope == scope }
        if (index < 0) return 0
        rows[index] = rows[index].copy(enabled = enabled)
        return 1
    }

    /** Mirrors the DAO query, including the "missing row means no longer remembered" rule. */
    fun recordsFor(messageId: String): List<MemoryOpRecordView> =
        records.filter { it.messageId == messageId }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { record ->
                val row = rows.firstOrNull { it.id == record.rowId }
                MemoryOpRecordView(
                    id = record.id,
                    messageId = record.messageId,
                    conversationId = record.conversationId,
                    op = record.op,
                    rowId = record.rowId,
                    content = record.content,
                    createdAt = record.createdAt,
                    enabled = row?.enabled == true,
                    layer = record.layer,
                )
            }
}

class MemoryEffectRunnerTest {
    private val scope = MemoryScope.of("conv-a")

    @Test
    fun `save update and delete land in the current conversation`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        dao.rows += MemoryEntity(
            id = "old", scope = scope, content = "旧事实", createdAt = 1, updatedAt = 1,
        )
        var clock = 100L
        val runner = MemoryEffectRunner(dao, now = { clock++ }, newId = { "new-1" })

        val refs = mapOf(1 to "old")
        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(
                MemoryOp.Save("新事实"),
                MemoryOp.Update(ref = "1", content = "更新后的事实"),
                MemoryOp.Delete(ref = "1"),
            ),
            refToRowId = refs,
        )

        assertEquals(1, result.saved)
        assertEquals(1, result.updated)
        assertEquals(1, result.deleted)
        assertEquals(0, result.missed)
        assertEquals(0, dao.rows.count { it.id == "old" })
        assertEquals("新事实", dao.rows.single().content)
        assertEquals(scope, dao.rows.single().scope)
        assertEquals("model", dao.rows.single().source)
    }

    @Test
    fun `an id from another conversation can never be touched`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        dao.rows += MemoryEntity(
            id = "foreign", scope = MemoryScope.of("conv-b"), content = "别人的记忆",
            createdAt = 1, updatedAt = 1,
        )
        val runner = MemoryEffectRunner(dao)

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(
                MemoryOp.Update(ref = "1", content = "改写"),
                MemoryOp.Delete(ref = "1"),
            ),
            refToRowId = mapOf(1 to "foreign"),
        )

        assertEquals(0, result.updated)
        assertEquals(0, result.deleted)
        assertEquals(2, result.missed)
        assertEquals("别人的记忆", dao.rows.single().content)
    }

    @Test
    fun `a reply is capped at ten operations and 500 characters each`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, now = { 1L }, newId = { "row-${dao.rows.size}" })
        val ops = (1..12).map { MemoryOp.Save("x".repeat(600)) }

        val result = runner.apply("conv-a", "reply-1", ops, emptyMap())

        assertEquals(10, result.saved)
        assertEquals(2, result.missed)
        assertEquals(10, dao.rows.size)
        assertTrue(dao.rows.all { it.content.length == 500 })
    }

    @Test
    fun `blank content and unknown refs are refused without failing the batch`() =
        kotlinx.coroutines.test.runTest {
            val dao = FakeMemoryDao()
            val runner = MemoryEffectRunner(dao, now = { 1L }, newId = { "row" })

            val result = runner.apply(
                conversationId = "conv-a",
                messageId = "reply-1",
                ops = listOf(MemoryOp.Save("   "), MemoryOp.Delete(ref = "9"), MemoryOp.Save("有效")),
                refToRowId = emptyMap(),
            )

            assertEquals(1, result.saved)
            assertEquals(2, result.missed)
        }

    @Test
    fun `a group member becomes the stored memory source`() = kotlinx.coroutines.test.runTest {
        // §4: the shared board records which role stored the fact.
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newId = { "row-1" }, newRecordId = { "op-1" })

        runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Save("群里的事实")),
            refToRowId = emptyMap(),
            source = "member-7",
        )

        assertEquals("member-7", dao.rows.single().source)
    }

    @Test
    fun `a one-to-one chat keeps the historical model source`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newId = { "row-1" }, newRecordId = { "op-1" })

        runner.apply("conv-a", "reply-1", listOf(MemoryOp.Save("单聊的事实")), emptyMap())

        assertEquals(MemoryEntity.SOURCE_MODEL, dao.rows.single().source)
    }

    @Test
    fun `a blank source falls back instead of writing an empty owner`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newId = { "row-1" }, newRecordId = { "op-1" })

        runner.apply("conv-a", "reply-1", listOf(MemoryOp.Save("事实")), emptyMap(), source = "  ")

        assertEquals(MemoryEntity.SOURCE_MODEL, dao.rows.single().source)
    }

    @Test
    fun `a storage failure is reported as missed and never thrown`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao(failOnInsert = true)
        val runner = MemoryEffectRunner(dao)

        val result = runner.apply("conv-a", "reply-1", listOf(MemoryOp.Save("会被吞掉")), emptyMap())

        assertEquals(0, result.saved)
        assertEquals(1, result.missed)
    }

    // ── Operation records: the in-message card's data source ──────────────────────────

    @Test
    fun `every successful operation writes one record tied to the reply`() =
        kotlinx.coroutines.test.runTest {
            val dao = FakeMemoryDao()
            dao.rows += MemoryEntity(
                id = "old", scope = scope, content = "旧事实", createdAt = 1, updatedAt = 1,
            )
            var recordSeq = 0
            val runner = MemoryEffectRunner(
                dao,
                now = { 100L },
                newId = { "row-${dao.rows.size + 1}" },
                newRecordId = { "op-${++recordSeq}" },
            )

            val result = runner.apply(
                conversationId = "conv-a",
                messageId = "reply-1",
                ops = listOf(
                    MemoryOp.Save("新事实"),
                    MemoryOp.Update(ref = "1", content = "更新后的事实"),
                    MemoryOp.Delete(ref = "1"),
                ),
                refToRowId = mapOf(1 to "old"),
            )

            assertEquals(3, result.records.size)
            val ops = result.records.map { it.op }
            assertEquals(
                listOf(
                    MemoryOpRecordEntity.OP_SAVE,
                    MemoryOpRecordEntity.OP_UPDATE,
                    MemoryOpRecordEntity.OP_DELETE,
                ),
                ops,
            )
            assertTrue(result.records.all { it.messageId == "reply-1" })
            assertTrue(result.records.all { it.conversationId == "conv-a" })
            assertEquals("新事实", result.records[0].content)
            assertEquals("更新后的事实", result.records[1].content)
            // The delete carries the text the transaction read back before removing the row.
            assertEquals("更新后的事实", result.records[2].content)
            assertEquals("old", result.records[2].rowId)
        }

    @Test
    fun `a delete that removes nothing writes no record`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newRecordId = { "op-delete" })

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Delete(ref = "1")),
            // The reference resolves to a row id this conversation does not own, so nothing is
            // deleted and no record is written: a refused operation must not claim success.
            refToRowId = mapOf(1 to "missing"),
        )

        assertEquals(0, result.deleted)
        assertEquals(1, result.missed)
        assertTrue(dao.records.isEmpty())
    }

    @Test
    fun `refused operations produce no records`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newRecordId = { "op-1" })

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Save("   "), MemoryOp.Update(ref = "9", content = "改写")),
            refToRowId = emptyMap(),
            droppedByParser = 2,
        )

        assertEquals(0, result.records.size)
        assertEquals(0, result.total)
        assertTrue(dao.records.isEmpty())
        assertEquals(2, result.dropped)
    }

    @Test
    fun `records stay attached to the reply that produced them`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        var index = 0
        val runner = MemoryEffectRunner(
            dao,
            newId = { "row-${++index}" },
            newRecordId = { "op-${++index}" },
        )

        runner.apply("conv-a", "reply-1", listOf(MemoryOp.Save("第一条")), emptyMap())
        runner.apply("conv-a", "reply-2", listOf(MemoryOp.Save("第二条")), emptyMap())

        assertEquals(listOf("第一条"), dao.recordsFor("reply-1").map { it.content })
        assertEquals(listOf("第二条"), dao.recordsFor("reply-2").map { it.content })
        // Both rows are still live, so both cards render them as remembered.
        assertTrue(dao.recordsFor("reply-1").single().enabled)
    }

    @Test
    fun `disabling a memory keeps the row but stops its injection`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(dao, newId = { "row-1" }, newRecordId = { "op-1" })
        runner.apply("conv-a", "reply-1", listOf(MemoryOp.Save("要被放弃的事实")), emptyMap())

        assertEquals(1, dao.setEnabled("row-1", scope, enabled = false))

        // The row survives for the card's strike-through, but the injection query no longer sees it.
        assertEquals(1, dao.rows.size)
        assertTrue(dao.enabledByScope(scope).isEmpty())
        assertFalse(dao.recordsFor("reply-1").single().enabled)
    }

    @Test
    fun `deleting a conversation clears its records and leaves other conversations alone`() =
        kotlinx.coroutines.test.runTest {
            val dao = FakeMemoryDao()
            var index = 0
            val runner = MemoryEffectRunner(
                dao,
                newId = { "row-${++index}" },
                newRecordId = { "op-${++index}" },
            )
            runner.apply("conv-a", "reply-a", listOf(MemoryOp.Save("A 的事实")), emptyMap())
            runner.apply("conv-b", "reply-b", listOf(MemoryOp.Save("B 的事实")), emptyMap())

            dao.deleteRecordsByConversation("conv-a")

            assertTrue(dao.records.none { it.conversationId == "conv-a" })
            assertEquals(1, dao.records.count { it.conversationId == "conv-b" })
        }

    // ── Global layer: profile set, global saves, g-refs, and the write switch ─────────

    @Test
    fun `global writes are refused as missed while the switch is off`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val profile = FakeUserProfileDao()
        val runner = MemoryEffectRunner(dao, profileDao = profile, globalWriteEnabled = { false })

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(
                MemoryOp.Set("identity", "后端工程师"),
                MemoryOp.Save("2026-12 决定改用 Vue", global = true, kind = "event"),
                MemoryOp.Save("对话层不受影响"),
            ),
            refToRowId = emptyMap(),
        )

        assertEquals(1, result.saved)
        assertEquals(0, result.set)
        assertEquals(2, result.missed)
        assertTrue(profile.rows.isEmpty())
        assertTrue(dao.rows.none { MemoryScope.isGlobal(it.scope) })
    }

    @Test
    fun `set upserts a whitelisted profile field and records the profile layer`() =
        kotlinx.coroutines.test.runTest {
            val dao = FakeMemoryDao()
            val profile = FakeUserProfileDao()
            val runner = MemoryEffectRunner(
                dao,
                profileDao = profile,
                globalWriteEnabled = { true },
                newRecordId = { "op-1" },
            )

            val result = runner.apply(
                conversationId = "conv-a",
                messageId = "reply-1",
                ops = listOf(MemoryOp.Set("tech_stack", "Python, Kotlin, Vue")),
                refToRowId = emptyMap(),
            )

            assertEquals(1, result.set)
            assertEquals("Python, Kotlin, Vue", profile.rows.single().content)
            val record = result.records.single()
            assertEquals(MemoryOpRecordEntity.OP_SET, record.op)
            assertEquals(MemoryOpRecordEntity.LAYER_PROFILE, record.layer)
            assertEquals("tech_stack", record.rowId)
        }

    @Test
    fun `a key outside the whitelist is dropped, not refused`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val profile = FakeUserProfileDao()
        val runner = MemoryEffectRunner(dao, profileDao = profile, globalWriteEnabled = { true })

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Set("favorite_color", "蓝色")),
            refToRowId = emptyMap(),
        )

        assertEquals(0, result.set)
        assertEquals(1, result.dropped)
        assertTrue(profile.rows.isEmpty())
    }

    @Test
    fun `a global save lands in the shared bucket with its kind`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        val runner = MemoryEffectRunner(
            dao,
            globalWriteEnabled = { true },
            newId = { "g-row" },
            newRecordId = { "op-1" },
        )

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Save("2026-12 决定改用 Vue", global = true, kind = "event")),
            refToRowId = emptyMap(),
        )

        assertEquals(1, result.saved)
        val row = dao.rows.single()
        assertEquals(MemoryScope.USER, row.scope)
        assertEquals(MemoryEntity.KIND_EVENT, row.kind)
        assertEquals(MemoryOpRecordEntity.LAYER_GLOBAL_EVENT, result.records.single().layer)
    }

    @Test
    fun `a g-ref resolves against the global map and never the conversation scope`() =
        kotlinx.coroutines.test.runTest {
            val dao = FakeMemoryDao()
            dao.rows += MemoryEntity(
                id = "event-1", scope = MemoryScope.USER, content = "旧事件",
                createdAt = 1, updatedAt = 1, kind = MemoryEntity.KIND_EVENT,
            )
            dao.rows += MemoryEntity(
                id = "conv-1", scope = scope, content = "对话事实", createdAt = 1, updatedAt = 1,
            )
            val runner = MemoryEffectRunner(dao, globalWriteEnabled = { true })

            val result = runner.apply(
                conversationId = "conv-a",
                messageId = "reply-1",
                ops = listOf(
                    MemoryOp.Update(ref = "g1", content = "新事件"),
                    MemoryOp.Delete(ref = "1"),
                ),
                refToRowId = mapOf(1 to "conv-1"),
                gRefToRowId = mapOf(1 to "event-1"),
            )

            assertEquals(1, result.updated)
            assertEquals(1, result.deleted)
            assertEquals("新事件", dao.rows.first { it.id == "event-1" }.content)
            assertTrue(dao.rows.none { it.id == "conv-1" })
        }

    @Test
    fun `an unknown g-ref is refused without touching anything`() = kotlinx.coroutines.test.runTest {
        val dao = FakeMemoryDao()
        dao.rows += MemoryEntity(
            id = "event-1", scope = MemoryScope.USER, content = "事件", createdAt = 1, updatedAt = 1,
        )
        val runner = MemoryEffectRunner(dao, globalWriteEnabled = { true })

        val result = runner.apply(
            conversationId = "conv-a",
            messageId = "reply-1",
            ops = listOf(MemoryOp.Delete(ref = "g9")),
            refToRowId = emptyMap(),
            gRefToRowId = mapOf(1 to "event-1"),
        )

        assertEquals(0, result.deleted)
        assertEquals(1, result.missed)
        assertEquals(1, dao.rows.size)
    }
}

/** In-memory stand-in for the profile DAO, matching the Room upsert/clear semantics. */
internal class FakeUserProfileDao : uk.jnna.chat.data.local.UserProfileDao {
    val rows = mutableListOf<uk.jnna.chat.data.local.UserProfileEntity>()

    override suspend fun allRows(): List<uk.jnna.chat.data.local.UserProfileEntity> = rows.toList()

    override fun observeAll(): Flow<List<uk.jnna.chat.data.local.UserProfileEntity>> = flowOf(rows.toList())

    override suspend fun upsert(row: uk.jnna.chat.data.local.UserProfileEntity) {
        rows.removeAll { it.key == row.key }
        rows += row
    }

    override suspend fun clear(key: String): Int {
        val removed = rows.removeAll { it.key == key }
        return if (removed) 1 else 0
    }

    override suspend fun contentByKey(key: String): String? =
        rows.firstOrNull { it.key == key }?.content

    override suspend fun setAlt(key: String, alt: String, at: Long): Int {
        val index = rows.indexOfFirst { it.key == key }
        if (index < 0) return 0
        rows[index] = rows[index].copy(altContent = alt, altUpdatedAt = at)
        return 1
    }

    override suspend fun clearAlt(key: String): Int {
        val index = rows.indexOfFirst { it.key == key }
        if (index < 0) return 0
        rows[index] = rows[index].copy(altContent = null, altUpdatedAt = null)
        return 1
    }
}
