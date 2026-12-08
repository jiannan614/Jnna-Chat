package uk.jnna.chat.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Group overhaul §2.2 / §10.1 / §10.2: `sortOrder` orders members, `rowid` breaks ties.
 *
 * The tie-break is what makes the migration safe without a backfill: SQLite's `rowid` is monotonic
 * and never reused, so a group whose rows all carry the default 0 reads in exactly the order it read
 * before the step. The three queries must agree — a mismatch between the UI order and the speaking
 * order only shows up after several turns and is very hard to trace back.
 */
@RunWith(RobolectricTestRunner::class)
class GroupMemberSortOrderTest {
    private fun database(): ChatDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        ChatDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun member(id: String, sortOrder: Int = 0) = GroupMemberEntity(
        id = id,
        groupId = "conv-1",
        name = id,
        model = "qwen-plus",
        temperature = 0.7f,
        maxOutput = 1024,
        thinkingLevel = "medium",
        color = 0,
        sortOrder = sortOrder,
    )

    @Test
    fun unbackfilledGroupsKeepInsertionOrder() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("first"))
            dao.upsertMember(member("second"))
            dao.upsertMember(member("third"))

            assertEquals(listOf("first", "second", "third"), dao.members("conv-1").map { it.id })
            assertEquals(
                listOf("first", "second", "third"),
                dao.observeMembers("conv-1").first().map { it.id },
            )
            assertEquals(
                listOf("first", "second", "third"),
                dao.observeAllMembers().first().map { it.id },
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun sortOrderWinsAndRowidBreaksTiesInEveryQuery() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("inserted-first", sortOrder = 5))
            dao.upsertMember(member("inserted-second", sortOrder = 1))
            dao.upsertMember(member("inserted-third", sortOrder = 1))

            val expected = listOf("inserted-second", "inserted-third", "inserted-first")
            assertEquals(expected, dao.members("conv-1").map { it.id })
            assertEquals(expected, dao.observeMembers("conv-1").first().map { it.id })
            assertEquals(expected, dao.observeAllMembers().first().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun aMemberNeverGainsImageGenerationByDefault() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("m1"))

            val group = requireNotNull(dao.group("conv-1"))
            assertEquals(1, group.maxImagesPerTurn)
            assertEquals(null, group.imageGenModel)
            assertEquals(false, dao.members("conv-1").single().imageGeneration)
        } finally {
            db.close()
        }
    }
}
