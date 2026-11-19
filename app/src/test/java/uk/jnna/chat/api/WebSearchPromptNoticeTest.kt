package uk.jnna.chat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.VendorFlavor

class WebSearchPromptNoticeTest {

    private fun userMessage() = OpenAiMessage(
        role = "user",
        content = listOf(OpenAiContentPart(type = "text", text = "今天宁德天气")),
    )

    private fun systemMessage(text: String) = OpenAiMessage(
        role = "system",
        content = listOf(OpenAiContentPart(type = "text", text = text)),
    )

    @Test
    fun hostedToolVendorsAreToldToCallTheTool() {
        val notice = webSearchPromptNotice(VendorFlavor.GLM)!!
        assertTrue(notice.contains("web_search"))
        assertTrue(notice.contains("不要回答"))
        // Spark's tool is the same shape, so it gets the same instruction.
        assertEquals(notice, webSearchPromptNotice(VendorFlavor.SPARK))
    }

    @Test
    fun deepSeekKeepsTheServerSideWording() {
        val notice = webSearchPromptNotice(VendorFlavor.DEEPSEEK)!!
        // DeepSeek searches on its own: the model must NOT emit a call.
        assertTrue(notice.contains("server", ignoreCase = true) || notice.contains("API", ignoreCase = true))
        assertTrue(!notice.contains("<web_search_tool>"))
    }

    @Test
    fun deepSeekNoticeOverridesTheNoRealTimeDataInstruction() {
        val notice = webSearchPromptNotice(VendorFlavor.DEEPSEEK)!!
        // The default prompt ends with "不要声称你能访问工具、文件或实时数据"; without an
        // explicit override the model obeys it and answers "我无法联网搜索" even though the
        // server-side tool is declared. The notice must cancel that instruction.
        assertTrue(notice.contains("does NOT apply", ignoreCase = true))
        assertTrue(notice.contains("ENABLED", ignoreCase = true))
        assertTrue(notice.contains("Never say you cannot search", ignoreCase = true))
    }

    @Test
    fun bodySwitchVendorsGetTheEnabledNotice() {
        listOf(VendorFlavor.QWEN, VendorFlavor.HUNYUAN, VendorFlavor.ERNIE, VendorFlavor.MINIMAX)
            .forEach { flavor ->
                val notice = webSearchPromptNotice(flavor)!!
                assertTrue("$flavor", notice.contains("<web_search_enabled>"))
            }
    }

    @Test
    fun vendorsWithoutSearchOweNoNotice() {
        assertNull(webSearchPromptNotice(VendorFlavor.KIMI))
        assertNull(webSearchPromptNotice(VendorFlavor.STEP))
        assertNull(webSearchPromptNotice(VendorFlavor.SILICONFLOW))
    }

    @Test
    fun noticeIsAppendedAfterTheExistingSystemMessage() {
        val messages = listOf(
            systemMessage("你是一个乐于助人的助手。不要声称你能访问实时数据。"),
            userMessage(),
        ).withWebSearchNotice(VendorFlavor.GLM)
        assertEquals(2, messages.size)
        val system = messages.first()
        assertEquals("system", system.role)
        val text = system.content.orEmpty().joinToString("") { it.text.orEmpty() }
        assertTrue(text.startsWith("你是一个乐于助人的助手"))
        assertTrue(text.indexOf("<web_search_tool>") > text.indexOf("不要声称"))
        assertEquals("user", messages[1].role)
    }

    @Test
    fun aMissingSystemMessageGetsOneInserted() {
        val messages = listOf(userMessage()).withWebSearchNotice(VendorFlavor.QWEN)
        assertEquals(2, messages.size)
        assertEquals("system", messages.first().role)
        assertTrue(messages.first().content.orEmpty().first().text!!.contains("<web_search_enabled>"))
    }

    @Test
    fun noticeCarriesTodaysRealDate() {
        val messages = listOf(systemMessage("默认"), userMessage()).withWebSearchNotice(VendorFlavor.DEEPSEEK)
        val text = messages.first().content.orEmpty().joinToString("") { it.text.orEmpty() }
        // The date anchor must be present so the model does not guess and search stale data.
        assertTrue(text.contains("Today is ", ignoreCase = true))
        assertTrue(text.contains("use this date", ignoreCase = true))
    }
}
