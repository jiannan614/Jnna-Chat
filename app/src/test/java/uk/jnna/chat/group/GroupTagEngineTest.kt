package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §7 word by word: every documented keyword must land in its documented category, priority must
 * hold when several categories match, and "no keyword" must never become chitchat.
 */
class GroupTagEngineTest {

    private fun category(text: String) = GroupTagEngine.tag(text).category

    @Test
    fun everyHardRuleKeywordIsAHardRule() {
        listOf("不要", "必须", "改成", "禁止", "不准", "一定", "不许", "只能").forEach { keyword ->
            assertEquals(keyword, MessageTags.HARD_RULE, category("这轮${keyword}按这个来"))
        }
    }

    @Test
    fun everyDecisionKeywordIsADecision() {
        listOf("决定", "定了", "就这么", "采用", "确认用").forEach { keyword ->
            assertEquals(keyword, MessageTags.DECISION, category("我们${keyword}这个方案"))
        }
    }

    @Test
    fun everyProgressKeywordIsProgress() {
        listOf("正在", "已经", "完成", "下一步", "目前").forEach { keyword ->
            assertEquals(keyword, MessageTags.PROGRESS, category("现在${keyword}推进"))
        }
    }

    @Test
    fun hardRuleOutranksDecisionAndDecisionOutranksProgress() {
        assertEquals(MessageTags.HARD_RULE, category("必须按这个来，我决定采用它"))
        assertEquals(MessageTags.DECISION, category("我已经决定了，就这么办"))
        assertEquals(MessageTags.PROGRESS, category("目前正在推进，已经完成一半"))
    }

    @Test
    fun noKeywordFallsBackToProgressWithLowConfidenceAndNeverToChitchat() {
        val tags = GroupTagEngine.tag("今天天气不错啊")

        // §7: 无命中 → progress / 0.3（保守默认，禁止默认判 chitchat）
        assertEquals(MessageTags.PROGRESS, tags.category)
        assertEquals(0.3f, tags.confidence, 0.0001f)
        assertFalse(tags.category == MessageTags.CHITCHAT)
    }

    @Test
    fun aKeywordHitIsReportedWithFullConfidence() {
        assertEquals(1.0f, GroupTagEngine.tag("必须改").confidence, 0.0001f)
        assertEquals(1.0f, GroupTagEngine.tag("决定用这个").confidence, 0.0001f)
        assertEquals(1.0f, GroupTagEngine.tag("正在做").confidence, 0.0001f)
    }

    @Test
    fun mentionedMembersAreMatchedLongestNameFirstAndReportedOnce() {
        // A member called 张三丰 must not be shadowed by 张三.
        val tags = GroupTagEngine.tag(
            text = "张三丰和张三都看一下，张三再说一遍",
            memberNames = listOf("张三", "张三丰", "李四"),
        )

        assertEquals(listOf("张三丰", "张三"), tags.mentioned)
        assertFalse(tags.mentioned.contains("李四"))
    }

    @Test
    fun topicsAreTheTriggerWordsThatAppearInTheText() {
        val tags = GroupTagEngine.tag(
            text = "让小张和产品看看这个",
            triggers = listOf("小张", "产品", "测试"),
        )

        assertEquals(listOf("小张", "产品"), tags.topics)
    }

    @Test
    fun objectsAreQuotedSpansInTextOrder() {
        val tags = GroupTagEngine.tag(
            text = "把「不要」写成 \"A 方案\"，参考《需求文档》和 `code`，还有 ‘单引号’。".replace("「", "").replace("」", ""),
            memberNames = emptyList(),
        )

        assertEquals(listOf("A 方案", "需求文档", "code", "单引号"), tags.objects)
    }

    @Test
    fun anUnclosedQuoteContributesNoObject() {
        assertTrue(GroupTagEngine.tag("引号没闭合 \"这里").objects.isEmpty())
        assertTrue(GroupTagEngine.tag("书名号没闭合 《文档").objects.isEmpty())
    }

    @Test
    fun emptyInputIsTheConservativeFallbackWithNoNames() {
        val tags = GroupTagEngine.tag("")

        assertEquals(MessageTags.PROGRESS, tags.category)
        assertEquals(0.3f, tags.confidence, 0.0001f)
        assertTrue(tags.mentioned.isEmpty())
        assertTrue(tags.topics.isEmpty())
        assertTrue(tags.objects.isEmpty())
    }

    @Test
    fun blankMemberNamesAndTriggersNeverMatch() {
        val tags = GroupTagEngine.tag("张三 小张", memberNames = listOf("", "  "), triggers = listOf(""))

        assertTrue(tags.mentioned.isEmpty())
        assertTrue(tags.topics.isEmpty())
    }

    @Test
    fun tagsSurviveTheirJsonRoundTripForTheMessageColumn() {
        val tags = MessageTags(
            category = MessageTags.DECISION,
            mentioned = listOf("张三"),
            topics = listOf("产品"),
            objects = listOf("A 方案"),
            confidence = 1.0f,
        )

        val encoded = MessageTags.encode(tags)
        assertEquals(tags, MessageTags.decode(encoded))
        assertNull(MessageTags.decode(null))
        assertNull(MessageTags.decode(""))
        // A corrupt column must not crash a list: it reads as "not tagged".
        assertNull(MessageTags.decode("not json"))
    }
}
