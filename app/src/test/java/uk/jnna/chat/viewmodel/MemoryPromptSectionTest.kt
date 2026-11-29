package uk.jnna.chat.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope

class MemoryPromptSectionTest {
    private fun row(id: String, content: String, createdAt: Long, scope: String = "conversation:c1") =
        MemoryEntity(
            id = id,
            scope = scope,
            content = content,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    @Test
    fun `numbering follows createdAt and the mapping points at real rows`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = listOf(
                row("b", "第二条", 20),
                row("a", "第一条", 10),
            ),
            autoWrite = true,
        )

        assertEquals(mapOf(1 to "a", 2 to "b"), injection.refToRowId)
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[1] 第一条"))
        assertTrue(section.contains("[2] 第二条"))
        assertTrue(section.indexOf("[1]") < section.indexOf("[2]"))
        assertTrue(section.contains("<memory_ops>"))
        assertTrue(section.contains("memory_protocol"))
        assertEquals(MemoryScope.of("c1"), injection.scope)
    }

    @Test
    fun `rows from another scope are never injected`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = listOf(
                row("a", "本会话", 10),
                row("x", "别的会话", 20, scope = MemoryScope.of("c2")),
            ),
            autoWrite = true,
        )

        assertEquals(mapOf(1 to "a"), injection.refToRowId)
        assertFalse(requireNotNull(injection.section).contains("别的会话"))
    }

    @Test
    fun `the cap keeps the newest rows and drops the oldest`() {
        val rows = (1..60).map { index -> row("row-$index", "记忆$index", index.toLong()) }

        val injection = MemoryPromptSection.build("c1", rows, autoWrite = false)

        assertEquals(MemoryPromptSection.MAX_ENTRIES, injection.refToRowId.size)
        assertEquals("row-11", injection.refToRowId[1])
        assertEquals("row-60", injection.refToRowId[50])
    }

    @Test
    fun `the character cap also drops from the front`() {
        val wide = "x".repeat(1000)
        val rows = (1..6).map { index -> row("row-$index", wide, index.toLong()) }

        val injection = MemoryPromptSection.build("c1", rows, autoWrite = false)

        assertEquals(4, injection.refToRowId.size)
        assertEquals("row-3", injection.refToRowId[1])
    }

    @Test
    fun `read-only mode injects the facts but not the write protocol`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = listOf(row("a", "用户喜欢深夜写代码", 10)),
            autoWrite = false,
        )

        val section = requireNotNull(injection.section)
        assertTrue(section.contains("用户喜欢深夜写代码"))
        assertFalse(section.contains("memory_protocol"))
        assertFalse(section.contains("memory_ops"))
    }

    @Test
    fun `an empty list still teaches the protocol so the model can start writing`() {
        val injection = MemoryPromptSection.build("c1", emptyList(), autoWrite = true)

        val section = requireNotNull(injection.section)
        assertFalse(section.contains("<user_memory>"))
        assertTrue(section.contains("memory_protocol"))
        assertTrue(injection.refToRowId.isEmpty())
    }

    @Test
    fun `nothing at all is emitted when both halves are off`() {
        val injection = MemoryPromptSection.build("c1", emptyList(), autoWrite = false)
        assertNull(injection.section)
    }

    @Test
    fun `applyTo keeps the user prompt intact and appends after it`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = listOf(row("a", "事实", 1)),
            autoWrite = true,
        )

        val composed = requireNotNull(MemoryPromptSection.applyTo("你是助手", injection))
        assertTrue(composed.startsWith("你是助手"))
        assertTrue(composed.indexOf("<user_memory>") > composed.indexOf("你是助手"))
        assertEquals("只有用户提示", MemoryPromptSection.applyTo("只有用户提示", MemoryInjection.DISABLED))
        assertNull(MemoryPromptSection.applyTo(null, MemoryInjection.DISABLED))
    }
}
