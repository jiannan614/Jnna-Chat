package uk.jnna.chat.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileEntity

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

    // ── Global layer: profile block, key events, g-numbering ──────────────────────────

    private fun profileField(key: String, content: String) =
        uk.jnna.chat.data.local.UserProfileEntity(key = key, content = content, updatedAt = 1)

    private fun event(id: String, content: String, createdAt: Long, pinned: Boolean = false) =
        MemoryEntity(
            id = id,
            scope = MemoryScope.USER,
            content = content,
            createdAt = createdAt,
            updatedAt = createdAt,
            kind = MemoryEntity.KIND_EVENT,
            pinned = pinned,
        )

    @Test
    fun `the profile renders in whitelist order with the hard instruction verbatim`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = emptyList(),
            autoWrite = false,
            profile = listOf(
                profileField("tech_stack", "Python, Kotlin"),
                profileField("identity", "后端工程师"),
            ),
        )

        val section = requireNotNull(injection.section)
        assertTrue(section.contains("<user_profile>"))
        assertTrue(section.contains(MemoryPromptSection.HARD_INSTRUCTION))
        assertTrue(section.indexOf("- identity:") < section.indexOf("- tech_stack:"))
        // Empty whitelist fields are skipped entirely.
        assertFalse(section.contains("- preferences:"))
        assertFalse(section.contains("- ongoing:"))
    }

    @Test
    fun `global events get g-numbering frozen into their own map`() {
        val injection = MemoryPromptSection.build(
            conversationId = "c1",
            rows = listOf(row("a", "对话事实", 10)),
            autoWrite = false,
            globalRows = listOf(event("e2", "后发生", 20), event("e1", "先发生", 10)),
        )

        assertEquals(mapOf(1 to "e1", 2 to "e2"), injection.gRefToRowId)
        assertEquals(mapOf(1 to "a"), injection.refToRowId)
        val section = requireNotNull(injection.section)
        assertTrue(section.contains("[g1] 先发生"))
        assertTrue(section.contains("[g2] 后发生"))
        // Injection order: profile/events before the conversation block.
        assertTrue(section.indexOf("<key_events>") < section.indexOf("<user_memory>"))
    }

    @Test
    fun `the global cap drops the oldest but never a pinned event`() {
        val rows = (1..25).map { index ->
            event("e-$index", "事件$index", index.toLong(), pinned = index == 1)
        }

        val injection = MemoryPromptSection.build("c1", emptyList(), autoWrite = false, globalRows = rows)

        assertEquals(MemoryPromptSection.MAX_GLOBAL_ENTRIES, injection.gRefToRowId.size)
        // The pinned oldest row survives; the drop starts from the oldest non-pinned one.
        assertTrue(injection.gRefToRowId.containsValue("e-1"))
        assertFalse(injection.gRefToRowId.containsValue("e-2"))
        assertTrue(injection.gRefToRowId.containsValue("e-25"))
    }

    @Test
    fun `the global character cap also protects pinned rows`() {
        val wide = "x".repeat(900)
        val rows = listOf(
            event("pin", wide, 1, pinned = true),
            event("e2", wide, 2),
            event("e3", wide, 3),
        )

        val injection = MemoryPromptSection.build("c1", emptyList(), autoWrite = false, globalRows = rows)

        assertTrue(injection.gRefToRowId.containsValue("pin"))
        assertEquals(2, injection.gRefToRowId.size)
    }

    @Test
    fun `the settings preview carries only the profile and the global events`() {
        val preview = MemoryPromptSection.buildPreview(
            profile = listOf(
                UserProfileEntity(key = "identity", content = "后端工程师", updatedAt = 1),
            ),
            globalRows = listOf(event("e-1", "2026-12 决定改用 Vue", 10)),
        )

        val text = requireNotNull(preview)
        assertTrue(text.contains("<user_profile>"))
        assertTrue(text.contains("后端工程师"))
        assertTrue(text.contains("<key_events>"))
        assertTrue(text.contains("2026-12 决定改用 Vue"))
        // The page cannot edit conversation rows, conflict clauses or the write protocol, so the
        // preview must not pretend they are part of what these five blocks produce.
        assertFalse(text.contains("memory_protocol"))
        assertFalse(text.contains("memory_ops"))
        assertFalse(text.contains("<user_memory>"))
    }

    @Test
    fun `the preview is null when nothing is remembered`() {
        assertNull(MemoryPromptSection.buildPreview(emptyList(), emptyList()))
    }
}
