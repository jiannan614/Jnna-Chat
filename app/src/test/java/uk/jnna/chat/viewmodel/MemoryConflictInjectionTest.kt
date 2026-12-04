package uk.jnna.chat.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.group.GroupContextAssembler

/**
 * 群聊去污染 §3.3 + 数据控制追加导入: the read path must name the recorder, mark the global layer
 * as the user's, render conflict pairs as 版本1/版本2 and tell the model to ask before converging.
 */
class MemoryConflictInjectionTest {
    private fun row(
        id: String,
        content: String,
        createdAt: Long,
        scope: String = "conversation:g1",
        source: String = MemoryEntity.SOURCE_MODEL,
        conflictOf: String? = null,
    ) = MemoryEntity(
        id = id,
        scope = scope,
        content = content,
        createdAt = createdAt,
        updatedAt = createdAt,
        source = source,
        conflictOf = conflictOf,
    )

    @Test
    fun `group mode names the recorder and ends with the provenance notice`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = listOf(
                row("a", "甲的结论", 10, source = "m1"),
                row("b", "乙的进度", 20, source = "m2"),
            ),
            autoWrite = true,
            sourceNames = mapOf("m1" to "甲", "m2" to "乙"),
            groupMode = true,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[1] 【群记忆·由甲记下】甲的结论"))
        assertTrue(section.contains("[2] 【群记忆·由乙记下】乙的进度"))
        assertTrue(section.contains(GroupContextAssembler.GROUP_FACT_NOTICE))
        assertTrue(injection.conversationBlockPresent)
        // The refs still point at the real rows, so delete/update converge the right version.
        assertEquals(mapOf(1 to "a", 2 to "b"), injection.refToRowId)
    }

    @Test
    fun `group mode marks the global layer as the user's, not a member's`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = emptyList(),
            autoWrite = false,
            profile = listOf(UserProfileEntity(UserProfileKeys.IDENTITY, "UU", 100L)),
            globalRows = listOf(row("e1", "全局事件", 10, scope = MemoryScope.USER)),
            groupMode = true,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains(GroupContextAssembler.GLOBAL_OWNER_NOTICE))
        // No conversation block → the assembler owns the facts-only notice instead.
        assertFalse(injection.conversationBlockPresent)
        assertFalse(section.contains(GroupContextAssembler.GROUP_FACT_NOTICE))
    }

    @Test
    fun `a non-member source never leaks a raw id into the recorder clause`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = listOf(row("a", "手动记忆", 10, source = MemoryEntity.SOURCE_MANUAL)),
            autoWrite = false,
            sourceNames = mapOf("m1" to "甲"),
            groupMode = true,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[1] 手动记忆"))
        assertFalse(section.contains("由manual记下"))
    }

    @Test
    fun `append conflict renders two numbered versions and asks the user`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = listOf(
                row("a", "版本A", 10),
                row("b", "版本B", 20, conflictOf = "a"),
            ),
            autoWrite = true,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[1] 版本A（版本1）"))
        assertTrue(section.contains("[2] 版本B（版本2，与版本1冲突）"))
        assertTrue(section.contains("<memory_conflicts>"))
        assertTrue(section.contains("对话记忆 [1] 与 [2]"))
        assertTrue(section.contains("请先询问用户保留哪一版"))
        assertTrue(section.contains("delete 删除落选版本"))
        assertEquals(mapOf(1 to "a", 2 to "b"), injection.refToRowId)
    }

    @Test
    fun `read-only requests still ask but carry no convergence instructions`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = listOf(
                row("a", "版本A", 10),
                row("b", "版本B", 20, conflictOf = "a"),
            ),
            autoWrite = false,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("请先询问用户保留哪一版"))
        assertFalse(section.contains("delete 删除落选版本"))
    }

    @Test
    fun `an orphaned conflict link renders as a normal row`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = listOf(row("b", "孤儿版本", 20, conflictOf = "deleted-row")),
            autoWrite = true,
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[1] 孤儿版本"))
        assertFalse(section.contains("版本2"))
        assertFalse(section.contains("<memory_conflicts>"))
    }

    @Test
    fun `global events carry the g-numbered conflict pair`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = emptyList(),
            autoWrite = true,
            globalRows = listOf(
                row("ga", "旧事件", 10, scope = MemoryScope.USER),
                row("gb", "新事件", 20, scope = MemoryScope.USER, conflictOf = "ga"),
            ),
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[g1] 旧事件（版本1）"))
        assertTrue(section.contains("[g2] 新事件（版本2，与版本1冲突）"))
        assertTrue(section.contains("全局事件 [g1] 与 [g2]"))
        assertEquals(mapOf(1 to "ga", 2 to "gb"), injection.gRefToRowId)
    }

    @Test
    fun `profile alt content renders both versions and names the field`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = emptyList(),
            autoWrite = true,
            profile = listOf(
                UserProfileEntity(
                    key = UserProfileKeys.IDENTITY,
                    content = "旧身份",
                    updatedAt = 100L,
                    altContent = "新身份",
                    altUpdatedAt = 200L,
                ),
            ),
        )
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("- identity: 旧身份（版本1）"))
        assertTrue(section.contains("- identity: 新身份（版本2，与版本1冲突）"))
        assertTrue(section.contains("画像字段 identity"))
        assertTrue(section.contains("画像用 set 写回保留值"))
    }

    @Test
    fun `identical alt content is not a conflict`() {
        val injection = MemoryPromptSection.build(
            conversationId = "g1",
            rows = emptyList(),
            autoWrite = true,
            profile = listOf(
                UserProfileEntity(
                    key = UserProfileKeys.IDENTITY,
                    content = "相同",
                    updatedAt = 100L,
                    altContent = "相同",
                    altUpdatedAt = 200L,
                ),
            ),
        )
        val section = requireNotNull(injection.section)
        assertFalse(section.contains("版本2"))
        assertFalse(section.contains("<memory_conflicts>"))
    }
}