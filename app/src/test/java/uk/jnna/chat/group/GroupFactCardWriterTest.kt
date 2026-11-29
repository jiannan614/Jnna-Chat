package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §8 压缩分治 → 事实卡：only decision/progress produce a card, and the id is what makes a later
 * progress card overwrite rather than pile up.
 */
class GroupFactCardWriterTest {

    private fun tags(
        category: String,
        objects: List<String> = emptyList(),
        topics: List<String> = emptyList(),
    ) = MessageTags(category = category, objects = objects, topics = topics, confidence = 1.0f)

    @Test
    fun aDecisionBecomesOneCardKeepingTheConclusionAndSource() {
        val card = requireNotNull(
            GroupFactCardWriter.cardFor(
                groupId = "g1",
                messageId = "m1",
                text = "决定采用《A 方案》",
                tags = tags(MessageTags.DECISION, objects = listOf("A 方案")),
                now = 10L,
            ),
        )

        assertEquals("g1|decision|A 方案", card.id)
        assertEquals(GroupFactCard.KIND_DECISION, card.kind)
        assertEquals("决定采用《A 方案》", card.conclusion)
        assertEquals("[\"A 方案\"]", card.entitiesJson)
        assertEquals("[\"m1\"]", card.sourceMsgIdsJson)
        assertEquals(10L, card.updatedAt)
    }

    @Test
    fun aProgressCardForTheSameSubjectReplacesTheEarlierOne() {
        val first = requireNotNull(
            GroupFactCardWriter.cardFor(
                "g1", "m1", "接口正在联调", tags(MessageTags.PROGRESS, objects = listOf("支付接口")), 1L,
            ),
        )
        val second = requireNotNull(
            GroupFactCardWriter.cardFor(
                "g1", "m2", "接口已经联调完成", tags(MessageTags.PROGRESS, objects = listOf("支付接口")), 2L,
            ),
        )

        // Same primary key → Room REPLACE overwrites; §8「progress 事实卡覆盖更新」.
        assertEquals(first.id, second.id)
        assertEquals("g1|progress|支付接口", second.id)
        assertEquals("接口已经联调完成", second.conclusion)
    }

    @Test
    fun aDecisionAndAProgressCardNeverCollide() {
        val decision = requireNotNull(
            GroupFactCardWriter.cardFor("g1", "m1", "决定用 A", tags(MessageTags.DECISION, objects = listOf("A")), 1L),
        )
        val progress = requireNotNull(
            GroupFactCardWriter.cardFor("g1", "m2", "A 在推进", tags(MessageTags.PROGRESS, objects = listOf("A")), 1L),
        )

        assertTrue(decision.id != progress.id)
    }

    @Test
    fun hardRulesAndChitchatProduceNoCard() {
        // hard_rule is never compressed (L2 injects it verbatim); chitchat never enters the layers.
        assertNull(
            GroupFactCardWriter.cardFor("g1", "m1", "必须用中文", tags(MessageTags.HARD_RULE), 1L),
        )
        assertNull(
            GroupFactCardWriter.cardFor("g1", "m1", "今天天气不错", tags(MessageTags.CHITCHAT), 1L),
        )
    }

    @Test
    fun theSubjectFallsBackToATriggerThenToTheLeadingText() {
        val byTrigger = requireNotNull(
            GroupFactCardWriter.cardFor(
                "g1", "m1", "产品那边在推进", tags(MessageTags.PROGRESS, topics = listOf("产品")), 1L,
            ),
        )
        assertEquals("g1|progress|产品", byTrigger.id)

        val byText = requireNotNull(
            GroupFactCardWriter.cardFor("g1", "m1", "接口已经联调完成，下一步压测", tags(MessageTags.PROGRESS), 1L),
        )
        assertTrue(byText.id.startsWith("g1|progress|接口已经联调完成"))
    }

    @Test
    fun anEmptyConclusionProducesNoCard() {
        assertNull(
            GroupFactCardWriter.cardFor("g1", "m1", "   ", tags(MessageTags.DECISION, objects = listOf("A")), 1L),
        )
    }

    @Test
    fun sourceIdsAccumulateWithoutDuplicates() {
        val merged = GroupFactCardWriter.mergeSourceIds("[\"m1\",\"m2\"]", "m2")
        assertEquals("[\"m1\",\"m2\"]", merged)
        assertEquals("[\"m1\",\"m2\",\"m3\"]", GroupFactCardWriter.mergeSourceIds(merged, "m3"))
    }
}
