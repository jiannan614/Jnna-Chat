package uk.jnna.chat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMarkupTest {

    @Test
    fun `a complete block is removed with its surrounding blank lines`() {
        val raw = "好的，这就画。\n\n<image_ops>{\"ops\":[{\"prompt\":\"一只橘猫\"}]}</image_ops>\n\ntail"

        val strip = ImageMarkup.stripForDisplay(raw)

        assertFalse(strip.contains("<image_ops>"))
        assertTrue(strip.contains("好的，这就画。"))
        assertTrue(strip.contains("tail"))
    }

    @Test
    fun `an unterminated block is dropped to the end so it never flashes mid-stream`() {
        val streaming = "回答中。<image_ops>{\"ops\":[{\"prompt\":\"半截"

        val strip = ImageMarkup.stripForDisplay(streaming)

        assertEquals("回答中。", strip.trim())
        assertFalse(strip.contains("{\"ops\""))
    }

    @Test
    fun `plain text is returned untouched`() {
        val raw = "普通回答，没有任何协议。"

        assertEquals(raw, ImageMarkup.stripForDisplay(raw))
        val extraction = ImageMarkup.extractAndStrip(raw)
        assertEquals(raw, extraction.text)
        assertTrue(extraction.ops.isEmpty())
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `extractAndStrip returns clean prose plus the requested images`() {
        val raw = """
            好的。

            <image_ops>
            {"ops":[
              {"prompt":"一只戴宇航头盔的橘猫","size":"1024x1792"},
              {"prompt":"同一只猫的正面特写"}
            ]}
            </image_ops>
        """.trimIndent()

        val extraction = ImageMarkup.extractAndStrip(raw)

        assertFalse(extraction.text.contains("<image_ops>"))
        assertEquals(2, extraction.ops.size)
        assertEquals("一只戴宇航头盔的橘猫", extraction.ops[0].prompt)
        assertEquals("1024x1792", extraction.ops[0].size)
        assertEquals(ImageMarkup.DEFAULT_SIZE, extraction.ops[1].size)
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `an unknown size falls back to the default instead of dropping the request`() {
        val raw = "<image_ops>{\"ops\":[{\"prompt\":\"猫\",\"size\":\"4096x4096\"}]}</image_ops>"

        val extraction = ImageMarkup.extractAndStrip(raw)

        assertEquals(1, extraction.ops.size)
        assertEquals(ImageMarkup.DEFAULT_SIZE, extraction.ops[0].size)
        assertEquals(0, extraction.dropped)
    }

    @Test
    fun `one malformed entry is dropped and the rest of the batch survives`() {
        val raw = "<image_ops>{\"ops\":[{\"prompt\":\"猫\"},{\"size\":\"1024x1024\"},{\"prompt\":\"狗\"}]}</image_ops>"

        val extraction = ImageMarkup.extractAndStrip(raw)

        assertEquals(listOf("猫", "狗"), extraction.ops.map { it.prompt })
        assertEquals(1, extraction.dropped)
    }

    @Test
    fun `a block that is not json at all is counted once and never fatal`() {
        val raw = "文字<image_ops>这不是 JSON</image_ops>尾巴"

        val extraction = ImageMarkup.extractAndStrip(raw)

        assertEquals(0, extraction.ops.size)
        assertEquals(1, extraction.dropped)
        assertEquals("文字尾巴", extraction.text)
    }

    @Test
    fun `a fenced block is still parsed, because models like to add fences`() {
        val raw = "<image_ops>```json\n{\"ops\":[{\"prompt\":\"猫\"}]}\n```</image_ops>"

        val extraction = ImageMarkup.extractAndStrip(raw)

        assertEquals(1, extraction.ops.size)
        assertEquals("猫", extraction.ops[0].prompt)
    }

    @Test
    fun `multiple blocks all disappear and every request is kept`() {
        val raw = "a<image_ops>{\"ops\":[{\"prompt\":\"1\"}]}</image_ops>" +
            "b<image_ops>{\"ops\":[{\"prompt\":\"2\"}]}</image_ops>c"

        assertEquals("abc", ImageMarkup.stripForDisplay(raw))
        assertEquals(2, ImageMarkup.extractAndStrip(raw).ops.size)
    }

    @Test
    fun `stripForDisplay and extractAndStrip agree on the clean text`() {
        val raw = "开头\n<image_ops>{\"ops\":[{\"prompt\":\"猫\"}]}</image_ops>\n结尾"

        assertEquals(ImageMarkup.stripForDisplay(raw), ImageMarkup.extractAndStrip(raw).text)
    }
}
