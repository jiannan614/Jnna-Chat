package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant

/**
 * §8's five layers: the order is fixed, L2 survives an empty recent window, and the two prompts
 * (D8) land in the two documented positions.
 */
class GroupContextAssemblerTest {

    private fun member(
        role: String = "你是张三，负责产品",
        user: String = "请用一句话回答",
        name: String = "张三",
    ) = GroupMemberEntity(
        id = "m1",
        groupId = "g1",
        name = name,
        rolePrompt = role,
        userPrompt = user,
        model = "qwen-plus",
        temperature = 0.7f,
        maxOutput = 1024,
        thinkingLevel = "medium",
        color = 0,
    )

    private fun message(id: String, text: String, participant: Participant = Participant.USER) =
        ChatMessage(id = id, text = text, participant = participant)

    private val trigger = message("u3", "这轮怎么定")

    @Test
    fun theFiveLayersKeepTheirDocumentedOrder() {
        val pkg = GroupContextAssembler.assemble(
            member = member(),
            trigger = trigger,
            recentMessages = listOf(message("u1", "第一轮"), message("a1", "回复一", Participant.MODEL)),
            hardRules = listOf("不要用敬语"),
            facts = listOf(GroupFactCard("f1", GroupFactCard.KIND_DECISION, "采用 A 方案", updatedAt = 2)),
            groupMemory = "<user_memory>\n[1] 用户喜欢深夜写代码\n</user_memory>",
        )

        assertEquals(
            listOf(
                GroupContextLayer.L1_ROLE,
                GroupContextLayer.L2_HARD_RULES,
                GroupContextLayer.L3_RECENT_TURNS,
                GroupContextLayer.L4_FACTS_AND_MEMORY,
                GroupContextLayer.L5_TRIGGER,
            ),
            pkg.layers,
        )
    }

    @Test
    fun theRolePromptOpensTheSystemPosition() {
        val pkg = GroupContextAssembler.assemble(member = member(role = "你是张三，负责产品"), trigger = trigger)

        assertTrue(pkg.systemText.startsWith("你是张三，负责产品"))
    }

    @Test
    fun hardRulesSurviveEvenWhenTheRecentWindowIsEmpty() {
        // §8: hard_rule is never compressed — trimming L3 may not remove it.
        val pkg = GroupContextAssembler.assemble(
            member = member(),
            trigger = trigger,
            recentMessages = emptyList(),
            hardRules = listOf("必须用中文", "不要提价格"),
        )

        assertTrue(pkg.systemText.contains("【硬性约束】"))
        assertTrue(pkg.systemText.contains("- 必须用中文"))
        assertTrue(pkg.systemText.contains("- 不要提价格"))
    }

    @Test
    fun theTwoPromptsStayInTheirOwnPositions() {
        val pkg = GroupContextAssembler.assemble(
            member = member(role = "角色提示词", user = "用户提示词"),
            trigger = trigger,
        )

        // D8: role prompt → system; user prompt → one user message inside the conversation.
        assertTrue(pkg.systemText.contains("角色提示词"))
        assertFalse(pkg.systemText.contains("用户提示词"))
        val prompt = requireNotNull(pkg.userPromptMessage)
        assertEquals(Participant.USER, prompt.participant)
        assertEquals("用户提示词", prompt.text)
        // The trigger comes before the member's prompt, and the prompt is last.
        assertEquals(listOf("u3", prompt.id), pkg.messages.map { it.id })
        assertEquals(prompt.id, pkg.messages.last().id)
    }

    @Test
    fun anEmptyUserPromptAddsNoMessage() {
        val pkg = GroupContextAssembler.assemble(
            member = member(user = "   "),
            trigger = trigger,
        )

        assertNull(pkg.userPromptMessage)
        assertEquals(listOf("u3"), pkg.messages.map { it.id })
    }

    @Test
    fun recentTurnsKeepTheirOriginalOrderAndPrecedeTheTrigger() {
        val recent = listOf(
            message("u1", "第一轮"),
            ChatMessage(id = "a1", text = "回复一", participant = Participant.MODEL),
            message("u2", "第二轮"),
        )

        val pkg = GroupContextAssembler.assemble(member = member(user = ""), trigger = trigger, recentMessages = recent)

        assertEquals(listOf("u1", "a1", "u2", "u3"), pkg.messages.map { it.id })
        assertEquals("第一轮", pkg.messages.first().text)
    }

    @Test
    fun factsAndMemoryFollowTheHardRulesInTheSystemBlock() {
        val pkg = GroupContextAssembler.assemble(
            member = member(role = "角色"),
            trigger = trigger,
            hardRules = listOf("不许改需求"),
            facts = listOf(
                GroupFactCard("f1", GroupFactCard.KIND_DECISION, "采用 A 方案", updatedAt = 1),
                GroupFactCard("f2", GroupFactCard.KIND_PROGRESS, "接口已联调", updatedAt = 2),
            ),
            groupMemory = "<user_memory>\n[1] 用户在开发 Jnna\n</user_memory>",
        )

        val text = pkg.systemText
        val roleAt = text.indexOf("角色")
        val rulesAt = text.indexOf("【硬性约束】")
        val factsAt = text.indexOf("【群事实】")
        val memoryAt = text.indexOf("<user_memory>")
        assertTrue(roleAt in 0 until rulesAt)
        assertTrue(rulesAt < factsAt)
        assertTrue(factsAt < memoryAt)
        // Fact cards keep the conclusion and its kind, oldest first (去污染 §3.3 format).
        assertTrue(text.indexOf("【群事实·已定】采用 A 方案") < text.indexOf("【群事实·进度】接口已联调"))
    }

    @Test
    fun emptyBlocksAddNoHeadings() {
        val pkg = GroupContextAssembler.assemble(
            member = member(role = "角色", user = ""),
            trigger = trigger,
            hardRules = listOf("   "),
            facts = emptyList(),
            groupMemory = "   ",
        )

        assertEquals("角色", pkg.systemText)
        assertFalse(pkg.systemText.contains("【"))
    }

    @Test
    fun aMemberWithoutAnyPromptStillGetsAnIdentity() {
        // An empty role prompt used to leave L1 blank, and the model answered as a generic
        // assistant. The name (plus the role label) is now the floor.
        val pkg = GroupContextAssembler.assemble(
            member = member(role = "", user = ""),
            trigger = trigger,
        )

        assertTrue(pkg.systemText.startsWith("你是张三"))
        assertEquals(listOf("u3"), pkg.messages.map { it.id })
    }
}
