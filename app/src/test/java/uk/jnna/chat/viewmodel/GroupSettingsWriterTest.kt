package uk.jnna.chat.viewmodel

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.GroupDao
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity

/**
 * Group overhaul §2.2 / §2.4 / §6.1: the group writes, including the one rule that is easy to get wrong.
 *
 * A new member must land at the **end** of the list. Existing rows keep `sortOrder = 0` and fall
 * back to `rowid`, so writing 0 for a new member would sort it *before* every old member — the list
 * would silently reorder itself the moment somebody added a persona.
 */
class GroupSettingsWriterTest {

    private class FakeGroupDao : GroupDao {
        val groups = mutableMapOf<String, GroupEntity>()
        val members = mutableMapOf<String, GroupMemberEntity>()

        override suspend fun upsertGroup(group: GroupEntity) { groups[group.id] = group }
        override suspend fun upsertMember(member: GroupMemberEntity) { members[member.id] = member }
        override suspend fun group(conversationId: String): GroupEntity? = groups[conversationId]
        override fun observeGroup(conversationId: String): Flow<GroupEntity?> =
            flowOf(groups[conversationId])

        override fun observeGroupIds(): Flow<List<String>> = flowOf(groups.keys.toList())

        override suspend fun members(groupId: String): List<GroupMemberEntity> =
            members.values.filter { it.groupId == groupId }

        override fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>> =
            flowOf(members.values.filter { it.groupId == groupId })

        override fun observeAllMembers(): Flow<List<GroupMemberEntity>> = flowOf(members.values.toList())

        override suspend fun deleteMember(memberId: String, groupId: String) { members.remove(memberId) }
        override suspend fun deleteGroup(conversationId: String) { groups.remove(conversationId) }
    }

    private fun member(id: String, sortOrder: Int = 0) = GroupMemberEntity(
        id = id,
        groupId = "conv-1",
        name = id,
        model = "DeepSeek:deepseek-v4-flash",
        temperature = 0.7f,
        maxOutput = 2_048,
        thinkingLevel = "medium",
        color = 1,
        sortOrder = sortOrder,
    )

    private fun writer(dao: GroupDao, renamed: MutableList<Pair<String, String>> = mutableListOf()) =
        GroupSettingsWriter(
            groupDao = { dao },
            renameConversation = { id, name -> renamed += id to name },
        )

    @Test
    fun `a new member is appended after every existing one`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertMember(member("a"))
        dao.upsertMember(member("b"))
        val writer = writer(dao)

        writer.saveMember(member("c"))

        assertEquals(1, dao.members["c"]!!.sortOrder)
    }

    @Test
    fun `an edit keeps the member where it is`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertMember(member("a", sortOrder = 3))
        val writer = writer(dao)

        writer.saveMember(member("a", sortOrder = 3).copy(name = "改名"))

        assertEquals(3, dao.members["a"]!!.sortOrder)
        assertEquals("改名", dao.members["a"]!!.name)
    }

    @Test
    fun `an explicit order from the caller is never overwritten`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertMember(member("a", sortOrder = 5))
        val writer = writer(dao)

        writer.saveMember(member("b", sortOrder = 2))

        assertEquals(2, dao.members["b"]!!.sortOrder)
    }

    @Test
    fun `updating a group field leaves the rest untouched`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
        val writer = writer(dao)

        writer.update("conv-1") { it.copy(imageGenModel = "Qwen:wanx", maxImagesPerTurn = 3) }

        val group = dao.group("conv-1")!!
        assertEquals("群", group.name)
        assertEquals("Qwen:wanx", group.imageGenModel)
        assertEquals(3, group.maxImagesPerTurn)
    }

    @Test
    fun `updating a group that does not exist is a no-op`() = runTest {
        val dao = FakeGroupDao()
        writer(dao).update("missing") { it.copy(name = "x") }
        assertNull(dao.group("missing"))
    }

    @Test
    fun `renaming also renames the conversation and ignores a blank name`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertGroup(GroupEntity(id = "conv-1", name = "旧名", createdAt = 1L))
        val renamed = mutableListOf<Pair<String, String>>()
        val writer = writer(dao, renamed)

        writer.rename("conv-1", "  新名  ")
        writer.rename("conv-1", "   ")

        assertEquals("新名", dao.group("conv-1")!!.name)
        assertEquals(listOf("conv-1" to "新名"), renamed)
    }

    @Test
    fun `listen mode is normalized on the way in`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertGroup(GroupEntity(id = "conv-1", name = "群", createdAt = 1L))
        val writer = writer(dao)

        writer.setListenMode("conv-1", "program")
        assertEquals(GroupEntity.LISTEN_PROGRAM, dao.group("conv-1")!!.listenMode)

        writer.setListenMode("conv-1", "nonsense")
        assertEquals(GroupEntity.LISTEN_ALL, dao.group("conv-1")!!.listenMode)
    }

    @Test
    fun `deleting a member removes only that member`() = runTest {
        val dao = FakeGroupDao()
        dao.upsertMember(member("a"))
        dao.upsertMember(member("b"))

        writer(dao).deleteMember("a", "conv-1")

        assertTrue(dao.members.containsKey("b"))
        assertNull(dao.members["a"])
    }
}
