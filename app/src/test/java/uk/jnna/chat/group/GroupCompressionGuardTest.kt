package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §8's guards, clause by clause: the summary keeps what must survive, and nothing is compressed twice. */
class GroupCompressionGuardTest {

    private fun preserved(source: String, summary: String, members: List<String> = emptyList()) =
        GroupCompressionGuard.summaryPreserves(source, summary, members)

    @Test
    fun aSummaryThatDropsANegationIsRejected() {
        val source = "不要用敬语，回答简短一点"
        assertFalse(preserved(source, "回答简短一点"))
        assertTrue(preserved(source, "不要用敬语，回答简短一点"))
    }

    @Test
    fun aSummaryThatDropsANumberIsRejected() {
        val source = "把这轮预算改成 3000，最多 5 个人"
        assertFalse(preserved(source, "调整预算与人数"))
        assertFalse(preserved(source, "预算 3000"))
        assertTrue(preserved(source, "预算 3000，最多 5 个人"))
    }

    @Test
    fun aSummaryThatDropsAQuotedSpanOrNameLikeTokenIsRejected() {
        assertFalse(preserved("采用《需求文档》的方案", "采用方案"))
        assertTrue(preserved("采用《需求文档》的方案", "采用《需求文档》"))
        // Model ids and version numbers count as names.
        assertFalse(preserved("默认模型是 deepseek-v4-flash", "默认模型是它"))
        assertTrue(preserved("默认模型是 deepseek-v4-flash", "默认 deepseek-v4-flash"))
    }

    @Test
    fun aSummaryThatDropsAMemberNameIsRejected() {
        val source = "张三负责接口，李四负责界面"
        assertFalse(preserved(source, "分工已定", listOf("张三", "李四")))
        assertFalse(preserved(source, "张三负责接口", listOf("张三", "李四")))
        assertTrue(preserved(source, "张三负责接口，李四负责界面", listOf("张三", "李四")))
    }

    @Test
    fun anEmptySummaryIsNeverAcceptedButAnEmptySourceIs() {
        assertFalse(preserved("有内容", ""))
        assertTrue(preserved("", ""))
    }

    @Test
    fun aRowThatWasAlreadySummarisedIsNotCompressedAgain() {
        // §8: 带水位线禁止重复压. A summary plus a watermark means "done"; a later timestamp does
        // not unlock it, only a brand-new row can.
        assertFalse(GroupCompressionGuard.canCompress(hasSummary = true, watermark = 100L))
        assertTrue(GroupCompressionGuard.canCompress(hasSummary = false, watermark = null))
        assertTrue(GroupCompressionGuard.canCompress(hasSummary = true, watermark = null))
        assertTrue(GroupCompressionGuard.canCompress(hasSummary = false, watermark = 100L))
    }

    @Test
    fun theWatermarkRecordsWhenTheSourceWasCompressed() {
        assertEquals(1234L, GroupCompressionGuard.watermarkFor(1234L))
    }

    @Test
    fun theFourCategoriesMapToTheirDocumentedCompressionTreatment() {
        assertEquals(CompressionPolicy.NEVER, GroupCompressionGuard.compressionPolicy(MessageTags.HARD_RULE))
        assertEquals(
            CompressionPolicy.FACT_CARD,
            GroupCompressionGuard.compressionPolicy(MessageTags.DECISION),
        )
        assertEquals(
            CompressionPolicy.FACT_CARD_OVERWRITE,
            GroupCompressionGuard.compressionPolicy(MessageTags.PROGRESS),
        )
        // §8: chitchat 不进上下文层（原文仍冷存），so it is not a compression target either.
        assertEquals(
            CompressionPolicy.NOT_INJECTED,
            GroupCompressionGuard.compressionPolicy(MessageTags.CHITCHAT),
        )
    }
}
