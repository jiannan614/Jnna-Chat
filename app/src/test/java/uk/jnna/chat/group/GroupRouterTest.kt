package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity

/**
 * §3 routing, with the owner's 2026-11-28 clarification of "address": a member name that opens the
 * message, or `@name`, addresses that member; a name anywhere else only counts in 程序判断 mode.
 * The five-member cap therefore bites only in 程序判断 mode (D14).
 */
class GroupRouterTest {

    private fun member(id: String, name: String, triggers: List<String> = emptyList()) = GroupMemberEntity(
        id = id,
        groupId = "g1",
        name = name,
        model = "qwen-plus",
        temperature = 0.7f,
        maxOutput = 1024,
        thinkingLevel = "medium",
        color = 0,
        triggers = triggers,
    )

    private val six = listOf(
        member("m1", "张三"),
        member("m2", "李四"),
        member("m3", "王五"),
        member("m4", "赵六"),
        member("m5", "钱七"),
        member("m6", "孙八"),
    )

    @Test
    fun anOpeningNameAddressesOnlyThatMemberInBothModes() {
        listOf(GroupEntity.LISTEN_ALL, GroupEntity.LISTEN_PROGRAM).forEach { mode ->
            val route = GroupRouter.route("张三，你看下这个", six, mode)
            assertEquals(mode, listOf("m1"), route.memberIds)
            assertEquals(mode, GroupRouteReason.ADDRESSED, route.reason)
        }
    }

    @Test
    fun anAtMentionAddressesAMemberWithoutOpeningTheMessage() {
        val route = GroupRouter.route("这个需求 @李四 来评一下", six, GroupEntity.LISTEN_ALL)

        assertEquals(listOf("m2"), route.memberIds)
        assertEquals(GroupRouteReason.ADDRESSED, route.reason)
        // The full-width handle is the one Chinese keyboards produce.
        assertEquals(
            listOf("m3"),
            GroupRouter.route("请 ＠王五 确认", six, GroupEntity.LISTEN_ALL).memberIds,
        )
    }

    @Test
    fun anOpeningRunOfNamesAddressesAllOfThem() {
        // §3's own example: "张三李四" → those two, and nobody else.
        val route = GroupRouter.route("张三李四，你们看看", six, GroupEntity.LISTEN_ALL)

        assertEquals(listOf("m1", "m2"), route.memberIds)
        assertEquals(GroupRouteReason.ADDRESSED, route.reason)
    }

    @Test
    fun aLongerNameIsNeverReadAsAMemberWhoseNameIsItsPrefix() {
        val members = listOf(member("m1", "张三"), member("m2", "张三丰"))

        val route = GroupRouter.route("张三丰，你来说", members, GroupEntity.LISTEN_ALL)

        assertEquals(listOf("m2"), route.memberIds)
    }

    @Test
    fun allModeCallsEveryoneWhenNobodyIsAddressedRegardlessOfTheCap() {
        // D14: 全听 does not cap. Six members, no name at the start, no @.
        val route = GroupRouter.route("这个怎么做好一点", six, GroupEntity.LISTEN_ALL)

        assertEquals(six.map { it.id }, route.memberIds)
        assertEquals(GroupRouteReason.EVERYONE, route.reason)
    }

    @Test
    fun programModeCallsOnlyBodyMentionsAndCapsThemAtFive() {
        val route = GroupRouter.route(
            "刚才张三说的、李四提的、王五问的、赵六写的、钱七想的、孙八做的",
            six,
            GroupEntity.LISTEN_PROGRAM,
        )

        assertEquals(GroupRouter.MAX_PROGRAM_TARGETS, route.memberIds.size)
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5"), route.memberIds)
        assertEquals(GroupRouteReason.BODY_MENTIONED, route.reason)
    }

    @Test
    fun programModeCallsNobodyWhenNoNameAppearsInTheBody() {
        val route = GroupRouter.route("这个怎么做好一点", six, GroupEntity.LISTEN_PROGRAM)

        assertTrue(route.memberIds.isEmpty())
        assertEquals(GroupRouteReason.NOBODY, route.reason)
    }

    @Test
    fun addressingIgnoresTheCapEvenWithMoreThanFiveMembers() {
        val text = "@张三 @李四 @王五 @赵六 @钱七 @孙八 都看一下"
        val route = GroupRouter.route(text, six, GroupEntity.LISTEN_PROGRAM)

        assertEquals(6, route.memberIds.size)
        assertEquals(GroupRouteReason.ADDRESSED, route.reason)
    }

    @Test
    fun aLongNameInsideTheBodyDoesNotAlsoCountAsItsPrefix() {
        val members = listOf(member("m1", "张三"), member("m2", "张三丰"), member("m3", "李四"))

        val route = GroupRouter.route("张三丰今天说的那件事", members, GroupEntity.LISTEN_PROGRAM)

        assertEquals(listOf("m2"), route.memberIds)
    }

    @Test
    fun aTriggerWordWakesItsMemberInProgramMode() {
        // 主人 2026-11-28：触发词升级为唤醒词——与成员名等效，但只作用于程序判断的正文命中。
        val members = listOf(
            member("m1", "张三", triggers = listOf("产品")),
            member("m2", "李四", triggers = listOf("接口")),
        )

        val route = GroupRouter.route("产品那边在推进", members, GroupEntity.LISTEN_PROGRAM)

        assertEquals(listOf("m1"), route.memberIds)
        assertEquals(GroupRouteReason.BODY_MENTIONED, route.reason)
    }

    @Test
    fun aTriggerWordIsNotAnAddress() {
        // 触发词出现在开头也不算点名：点名只认成员名/@，所以全听模式仍是全员。
        val members = listOf(
            member("m1", "张三", triggers = listOf("产品")),
            member("m2", "李四"),
        )

        val route = GroupRouter.route("产品上线了吗", members, GroupEntity.LISTEN_ALL)

        assertEquals(GroupRouteReason.EVERYONE, route.reason)
        assertEquals(2, route.memberIds.size)
    }

    @Test
    fun namesAndTriggersShareTheFiveMemberCap() {
        val members = (1..6).map { index ->
            member("m$index", "成员$index", triggers = listOf("话题$index"))
        }
        val text = "刚才话题1、话题2、话题3、话题4、话题5、话题6都提到了"

        val route = GroupRouter.route(text, members, GroupEntity.LISTEN_PROGRAM)

        assertEquals(GroupRouter.MAX_PROGRAM_TARGETS, route.memberIds.size)
    }

    @Test
    fun aGroupWithoutMembersNeverCallsAnyone() {
        assertTrue(
            GroupRouter.route("张三在吗", emptyList(), GroupEntity.LISTEN_ALL).memberIds.isEmpty(),
        )
        assertTrue(
            GroupRouter.route("随便说点", emptyList(), GroupEntity.LISTEN_PROGRAM).memberIds.isEmpty(),
        )
    }

    @Test
    fun anUnknownPersistedModeReadsAsAll() {
        val route = GroupRouter.route("随便说点", six, "something-new")

        assertEquals(GroupRouteReason.EVERYONE, route.reason)
        assertEquals(6, route.memberIds.size)
    }
}
