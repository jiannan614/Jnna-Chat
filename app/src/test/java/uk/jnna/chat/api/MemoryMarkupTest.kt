package uk.jnna.chat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMarkupTest {
    @Test
    fun `a complete block is removed with its surrounding blank lines`() {
        val raw = "记住这件事。\n\n<memory_ops>{\"ops\":[{\"op\":\"save\",\"content\":\"用户爱喝美式\"}]}</memory_ops>\n\ntail"

        val strip = MemoryMarkup.stripForDisplay(raw)

        assertFalse(strip.contains("<memory_ops>"))
        assertTrue(strip.contains("记住这件事。"))
        assertTrue(strip.contains("tail"))
    }

    @Test
    fun `an unterminated block is dropped to the end so it never flashes mid-stream`() {
        val streaming = "回答中。<memory_ops>{\"ops\":[{\"op\":\"save\",\"content\":\"半截"

        val strip = MemoryMarkup.stripForDisplay(streaming)

        assertEquals("回答中。", strip.trim())
        assertFalse(strip.contains("{\"ops\""))
    }

    @Test
    fun `multiple blocks all disappear`() {
        val raw = "a<memory_ops>{\"ops\":[]}</memory_ops>b<memory_ops>{\"ops\":[]}</memory_ops>c"

        assertEquals("abc", MemoryMarkup.stripForDisplay(raw))
    }

    @Test
    fun `plain text is returned untouched`() {
        val raw = "普通回答，没有任何协议。"
        assertEquals(raw, MemoryMarkup.stripForDisplay(raw))
        val extraction = MemoryMarkup.extractAndStrip(raw)
        assertEquals(raw, extraction.text)
        assertTrue(extraction.ops.isEmpty())
    }

    @Test
    fun `extractAndStrip returns clean prose plus typed operations`() {
        val raw = """
            好的，我记住了。

            <memory_ops>
            {"ops":[
              {"op":"save","content":"用户在开发 Jnna"},
              {"op":"update","id":1,"content":"用户换了一家咖啡店"},
              {"op":"delete","id":2}
            ]}
            </memory_ops>
        """.trimIndent()

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals("好的，我记住了。", extraction.text)
        assertEquals(
            listOf(
                MemoryOp.Save("用户在开发 Jnna"),
                MemoryOp.Update("1", "用户换了一家咖啡店"),
                MemoryOp.Delete("2"),
            ),
            extraction.ops,
        )
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `the phase-two protocol parses set, scoped save, and string refs`() {
        val raw = """
            <memory_ops>{"ops":[
              {"op":"set","key":"tech_stack","content":"Python, Kotlin, Vue"},
              {"op":"save","scope":"user","kind":"event","content":"2026-12 决定改用 Vue"},
              {"op":"save","scope":"conversation","content":"当前在调登录页"},
              {"op":"update","ref":"g1","content":"改期到 2027-01"},
              {"op":"delete","ref":"2"}
            ]}</memory_ops>
        """.trimIndent()

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(
                MemoryOp.Set("tech_stack", "Python, Kotlin, Vue"),
                MemoryOp.Save("2026-12 决定改用 Vue", global = true, kind = "event"),
                MemoryOp.Save("当前在调登录页"),
                MemoryOp.Update("g1", "改期到 2027-01"),
                MemoryOp.Delete("2"),
            ),
            extraction.ops,
        )
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `a malformed ref shape is dropped per-op`() {
        val raw = "<memory_ops>{\"ops\":[{\"op\":\"delete\",\"ref\":\"abc\"}," +
            "{\"op\":\"update\",\"ref\":\"g\",\"content\":\"x\"},{\"op\":\"delete\",\"ref\":\"g2\"}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(listOf(MemoryOp.Delete("g2")), extraction.ops)
        assertEquals(2, extraction.dropped)
    }

    @Test
    fun `one broken entry does not take the batch down`() {
        val raw = "<memory_ops>{\"ops\":[{\"op\":\"save\",\"content\":\"好的\"}," +
            "{\"op\":\"update\"},{\"op\":\"nonsense\",\"content\":\"x\"},{\"op\":\"delete\",\"id\":3}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(listOf(MemoryOp.Save("好的"), MemoryOp.Delete("3")), extraction.ops)
        assertEquals(2, extraction.dropped)
    }

    @Test
    fun `invalid json is dropped without throwing`() {
        val extraction = MemoryMarkup.extractAndStrip("<memory_ops>not json</memory_ops>")
        assertTrue(extraction.ops.isEmpty())
        assertEquals(1, extraction.dropped)
        assertEquals("", extraction.text)
    }

    @Test
    fun `the op tag is never left in the persisted text`() {
        val extraction = MemoryMarkup.extractAndStrip(
            "正文<memory_ops>{\"ops\":[{\"op\":\"save\",\"content\":\"x\"}]}</memory_ops>",
        )
        assertFalse(extraction.text.contains("memory_ops"))
    }

    @Test
    fun `type routes a write to the profile or to the global bucket`() {
        val raw = """
            <memory_ops>{"ops":[
              {"op":"set","type":"identity","content":"后端工程师"},
              {"op":"save","type":"memory","content":"2026-12 决定改用 Vue"}
            ]}</memory_ops>
        """.trimIndent()

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(
                MemoryOp.Set("identity", "后端工程师"),
                MemoryOp.Save("2026-12 决定改用 Vue", global = true),
            ),
            extraction.ops,
        )
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `type decides the destination even when the op says otherwise`() {
        // The model no longer has to know that identity is a profile column: whichever op it
        // reaches for, the category is what routes the write.
        val raw = "<memory_ops>{\"ops\":[" +
            "{\"op\":\"save\",\"type\":\"tech_stack\",\"content\":\"Kotlin\"}," +
            "{\"op\":\"set\",\"type\":\"memory\",\"content\":\"下周搬家\"}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(
                MemoryOp.Set("tech_stack", "Kotlin"),
                MemoryOp.Save("下周搬家", global = true),
            ),
            extraction.ops,
        )
    }

    @Test
    fun `chinese category labels are accepted`() {
        val raw = "<memory_ops>{\"ops\":[" +
            "{\"op\":\"set\",\"type\":\"偏好\",\"content\":\"不吃辣\"}," +
            "{\"op\":\"save\",\"type\":\"更多记忆\",\"content\":\"养了一只狗\"}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(
                MemoryOp.Set("preferences", "不吃辣"),
                MemoryOp.Save("养了一只狗", global = true),
            ),
            extraction.ops,
        )
    }

    @Test
    fun `an unknown type falls back to the legacy fields`() {
        val raw = "<memory_ops>{\"ops\":[" +
            "{\"op\":\"save\",\"type\":\"hobby\",\"scope\":\"user\",\"content\":\"集邮\"}," +
            "{\"op\":\"set\",\"type\":\"hobby\",\"key\":\"ongoing\",\"content\":\"重构 Jnna\"}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(
                MemoryOp.Save("集邮", global = true),
                MemoryOp.Set("ongoing", "重构 Jnna"),
            ),
            extraction.ops,
        )
    }

    @Test
    fun `update and delete ignore type and still need a ref`() {
        val raw = "<memory_ops>{\"ops\":[" +
            "{\"op\":\"update\",\"type\":\"identity\",\"ref\":\"g1\",\"content\":\"改写\"}," +
            "{\"op\":\"delete\",\"type\":\"memory\",\"ref\":\"2\"}]}</memory_ops>"

        val extraction = MemoryMarkup.extractAndStrip(raw)

        assertEquals(
            listOf(MemoryOp.Update("g1", "改写"), MemoryOp.Delete("2")),
            extraction.ops,
        )
    }
}
