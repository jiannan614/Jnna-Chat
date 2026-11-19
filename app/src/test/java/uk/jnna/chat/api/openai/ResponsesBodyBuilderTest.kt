package uk.jnna.chat.api.openai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.OpenAiContentPart
import uk.jnna.chat.api.OpenAiMessage
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.data.VendorFlavor

class ResponsesBodyBuilderTest {

    private fun messages() = listOf(
        OpenAiMessage(
            role = "user",
            content = listOf(OpenAiContentPart(type = "text", text = "今天上海天气")),
        ),
    )

    private fun minimax(search: Boolean) = ProviderConfig(
        apiKey = "key",
        modelId = "MiniMax-M3.1-Flash",
        vendorFlavor = VendorFlavor.MINIMAX,
        deepseekWebSearchEnabled = search,
        thinkingEnabled = true,
        thinkingLevel = "high",
    )

    @Test
    fun minimaxSearchAddsTheHostedWebSearchTool() {
        val body = buildResponsesRequestBody(minimax(search = true), messages(), "MiniMax")
        assertEquals(listOf("web_search"), body.tools.orEmpty().map { it.type })
        // `summary` is OpenAI's own field; MiniMax does not document it.
        assertEquals("high", body.reasoning?.effort)
        assertNull(body.reasoning?.summary)
        assertEquals("MiniMax-M3.1-Flash", body.model)
        assertTrue(body.input.isNotEmpty())
    }

    @Test
    fun minimaxWithoutSearchSendsNoTools() {
        val body = buildResponsesRequestBody(minimax(search = false), messages(), "MiniMax")
        assertNull(body.tools)
    }

    @Test
    fun effortIsClampedToTheVendorEnum() {
        val body = buildResponsesRequestBody(
            minimax(search = false).copy(thinkingLevel = "minimal"),
            messages(),
            "MiniMax",
        )
        // MiniMax accepts low/medium/high/xhigh/max; the app's `minimal` clamps upward.
        assertEquals("low", body.reasoning?.effort)
    }

    @Test
    fun openAiCompatibleEndpointsKeepTheirReasoningSummary() {
        val body = buildResponsesRequestBody(
            ProviderConfig(
                apiKey = "key",
                modelId = "gpt-5.2",
                vendorFlavor = VendorFlavor.GENERIC,
                thinkingEnabled = true,
                thinkingLevel = "medium",
            ),
            messages(),
            "OpenAI",
        )
        assertEquals("auto", body.reasoning?.summary)
        assertNull(body.tools)
    }
}
