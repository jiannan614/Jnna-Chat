package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import uk.jnna.chat.viewmodel.GroupMemberEndpoint
import uk.jnna.chat.viewmodel.groupMemberAdmission
import uk.jnna.chat.viewmodel.testGenerationAdmissionSnapshot
import uk.jnna.chat.data.local.GroupMemberEntity

/**
 * P7 成本护栏：全听不卡人数，程序判断模式下每一种「成员不被调用」的情况都要有名字。
 *
 * The four non-delivery cases this package can name from the specification:
 *  1. 程序判断 + 正文没有成员名 → 整轮不调用任何成员（§3：命中失败则不调用）；
 *  2. 程序判断 + 命中超过 5 人 → 第 6 人及之后不调用（D14 的 5 人上限）；
 *  3. 群里没有成员 → 全听也无人可调（不是"卡住"，是没有人）；
 *  4. 成员引用的提供商已被删除 → 该成员被剔除，其余照常（启动器返回 null）。
 *
 * The "全听不卡上限" case lives in [GroupRouterTest] (`allModeCallsEveryoneWhenNobodyIsAddressed…`).
 */
class GroupNonDeliveryTest {

    private fun member(id: String, name: String) = GroupMemberEntity(
        id = id,
        groupId = "g1",
        name = name,
        model = "qwen-plus",
        temperature = 0.7f,
        maxOutput = 1024,
        thinkingLevel = "medium",
        color = 0,
    )

    private fun isCalled(name: String, text: String, members: List<GroupMemberEntity>, mode: String): Boolean {
        val route = GroupRouter.route(text, members, mode)
        return members.first { it.name == name }.id in route.memberIds
    }

    @Test
    fun case1_programModeWithNoNameInTheBodyCallsNobody() {
        val members = listOf(member("m1", "张三"), member("m2", "李四"))

        val route = GroupRouter.route("这个想法还行", members, GroupEntity.LISTEN_PROGRAM)

        assertTrue(route.memberIds.isEmpty())
        assertEquals(GroupRouteReason.NOBODY, route.reason)
    }

    @Test
    fun case2_theSixthMentionedMemberIsNotCalledInProgramMode() {
        val names = listOf("张三", "李四", "王五", "赵六", "钱七", "孙八")
        val members = names.mapIndexed { index, name -> member("m${index + 1}", name) }
        // The names must NOT open the message: an opening run would be 点名, which ignores the cap.
        val text = "刚才张三李四王五赵六钱七孙八都说了"

        val route = GroupRouter.route(text, members, GroupEntity.LISTEN_PROGRAM)

        assertEquals(5, route.memberIds.size)
        assertTrue(isCalled("张三", text, members, GroupEntity.LISTEN_PROGRAM))
        assertTrue(isCalled("钱七", text, members, GroupEntity.LISTEN_PROGRAM))
        assertFalse(isCalled("孙八", text, members, GroupEntity.LISTEN_PROGRAM))
    }

    @Test
    fun case3_aGroupWithoutMembersCallsNobodyEvenInAllMode() {
        val route = GroupRouter.route("大家看看", emptyList(), GroupEntity.LISTEN_ALL)

        assertTrue(route.memberIds.isEmpty())
        assertEquals(GroupRouteReason.NOBODY, route.reason)
    }

    @Test
    fun case4_aMemberWhoseProviderIsGoneIsDroppedNotFatal() {
        // Routing still names it; the admission step is what removes it, so a deleted provider
        // skips one member instead of failing the whole turn.
        val base = testGenerationAdmissionSnapshot(selectedModelId = "Qwen:qwen-plus")
        val admission = groupMemberAdmission(
            base = base,
            member = member("m1", "张三"),
            endpoint = GroupMemberEndpoint(
                selectedModelId = "Kimi:kimi-k3",
                providerName = "Kimi",
                apiModelId = "kimi-k3",
                apiKey = "key",
                baseUrl = null,
            ),
            trigger = ChatMessage(text = "张三在吗", participant = Participant.USER),
        )

        assertNull(admission)
    }

    @Test
    fun allModeNeverCapsEvenWithTwelveMembers() {
        val members = (1..12).map { member("m$it", "成员$it") }

        val route = GroupRouter.route("开始吧", members, GroupEntity.LISTEN_ALL)

        assertEquals(12, route.memberIds.size)
        assertEquals(GroupRouteReason.EVERYONE, route.reason)
    }

}
