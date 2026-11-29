package uk.jnna.chat.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * P0 storage: the group row *is* the conversation row's identity (§4), and members hang off it.
 *
 * The identity choice is what lets the memory table keep working untouched: `scope =
 * conversation:<群 id>` needs no new column, and deleting the conversation must take the group and
 * its members with it rather than leaving orphans.
 */
@RunWith(RobolectricTestRunner::class)
class GroupDaoTest {
    private fun database(): ChatDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        ChatDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun member(
        id: String,
        groupId: String,
        name: String = id,
        triggers: List<String> = emptyList(),
    ) = GroupMemberEntity(
        id = id,
        groupId = groupId,
        name = name,
        rolePrompt = "你是 $name",
        userPrompt = "请以 $name 的身份回答",
        model = "qwen-plus",
        temperature = 0.7f,
        maxOutput = 2048,
        thinkingLevel = "medium",
        webSearch = true,
        avatarUri = null,
        roleLabel = "产品",
        color = 0xFF3366CC.toInt(),
        triggers = triggers,
    )

    @Test
    fun aGroupIsReadByItsConversationIdAndDefaultsToListeningToEveryone() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "产品群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "产品群", createdAt = 10L))

            val group = requireNotNull(dao.group("conv-1"))
            assertEquals("产品群", group.name)
            // D9: the group-level default is 全听.
            assertEquals(GroupEntity.LISTEN_ALL, group.listenMode)
            assertEquals(listOf("conv-1"), dao.observeGroupIds().first())
            assertNull(dao.group("no-such-conversation"))
        } finally {
            db.close()
        }
    }

    @Test
    fun membersRoundTripEveryFieldOfTheSpecification() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("m1", "conv-1", name = "张三", triggers = listOf("张三", "小张")))

            val stored = dao.members("conv-1").single()
            assertEquals("张三", stored.name)
            assertEquals("你是 张三", stored.rolePrompt)
            assertEquals("请以 张三 的身份回答", stored.userPrompt)
            assertEquals("qwen-plus", stored.model)
            assertEquals(0.7f, stored.temperature, 0.0001f)
            assertEquals(2048, stored.maxOutput)
            assertEquals("medium", stored.thinkingLevel)
            assertTrue(stored.webSearch)
            assertNull(stored.avatarUri)
            assertEquals("产品", stored.roleLabel)
            assertEquals(0xFF3366CC.toInt(), stored.color)
            assertEquals(listOf("张三", "小张"), stored.triggers)
        } finally {
            db.close()
        }
    }

    @Test
    fun aMemberEditReplacesTheSameRowInsteadOfAddingASecondOne() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("m1", "conv-1", name = "张三"))
            dao.upsertMember(member("m1", "conv-1", name = "张三丰"))

            assertEquals(listOf("张三丰"), dao.members("conv-1").map { it.name })
        } finally {
            db.close()
        }
    }

    @Test
    fun membersStayScopedToTheirOwnGroupAndDeleteIndividually() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群一"))
            db.chatDao().upsertConversation(ChatEntity(id = "conv-2", title = "群二"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群一", createdAt = 1L))
            dao.upsertGroup(GroupEntity(id = "conv-2", name = "群二", createdAt = 2L))
            dao.upsertMember(member("m1", "conv-1"))
            dao.upsertMember(member("m2", "conv-1"))
            dao.upsertMember(member("m3", "conv-2"))

            dao.deleteMember("m1", "conv-1")

            assertEquals(listOf("m2"), dao.members("conv-1").map { it.id })
            assertEquals(listOf("m3"), dao.members("conv-2").map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun deletingTheGroupTakesItsMembersWithIt() = runTest {
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("m1", "conv-1"))

            dao.deleteGroup("conv-1")

            assertNull(dao.group("conv-1"))
            assertTrue(dao.members("conv-1").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun deletingTheConversationRemovesTheGroupThroughTheCascade() = runTest {
        // The drawer lists conversations, so an orphaned group row would show a group icon on a
        // conversation that no longer exists.
        val db = database()
        try {
            db.chatDao().upsertConversation(ChatEntity(id = "conv-1", title = "群"))
            val dao = db.groupDao()
            dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
            dao.upsertMember(member("m1", "conv-1"))

            db.chatDao().deleteConversation("conv-1")

            assertNull(dao.group("conv-1"))
            assertTrue(dao.members("conv-1").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun persistedListenModeValuesNormaliseToTheDocumentedPair() {
        assertEquals("all", GroupEntity.normalizeListenMode(null))
        assertEquals("all", GroupEntity.normalizeListenMode(""))
        assertEquals("all", GroupEntity.normalizeListenMode("something-new"))
        assertEquals("program", GroupEntity.normalizeListenMode("program"))
        assertEquals("all", GroupEntity.normalizeListenMode("all"))
    }
}
