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
        // MiniMax's OpenAI-compatible reference documents no `reasoning_effort` at all, so the
        // Responses path must not project one either — same policy as the Chat path.
        assertNull(body.reasoning)
        assertEquals("MiniMax-M3.1-Flash", body.model)
        assertTrue(body.input.isNotEmpty())
    }

    @Test
    fun minimaxWithoutSearchSendsNoTools() {
        val body = buildResponsesRequestBody(minimax(search = false), messages(), "MiniMax")
        assertNull(body.tools)
    }

    @Test
    fun minimaxResponsesPathSendsNoReasoningObject() {
        val body = buildResponsesRequestBody(
            minimax(search = false).copy(thinkingLevel = "minimal"),
            messages(),
            "MiniMax",
        )
        // No effort enum is documented for MiniMax, so nothing is sent — not even a clamped value.
        // If the vendor later documents `reasoning.effort` on the Responses endpoint, tighten this
        // into an enum-clamping assertion instead of a null one.
        assertNull(body.reasoning)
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

    @Test
    fun theOpenAiPresetKeepsTheSummaryButXaiAndMiMoNeverSendIt() {
        // `reasoning.summary` is OpenAI's own control. xAI and MiMo document no such field, and an
        // undocumented field on a Responses request is a 400 waiting to happen — so the effort is
        // sent and the summary is withheld.
        val openAi = buildResponsesRequestBody(
            ProviderConfig(
                apiKey = "key",
                modelId = "gpt-6.2-astra",
                vendorFlavor = VendorFlavor.OPENAI,
                thinkingEnabled = true,
                thinkingLevel = "high",
            ),
            messages(),
            "OpenAI GPT",
        )
        assertEquals("high", openAi.reasoning?.effort)
        assertEquals("auto", openAi.reasoning?.summary)

        listOf(
            // xAI documents low/high, so `high` passes through; MiMo documents one level only, so
            // anything clamps to `low`.
            VendorFlavor.XAI to ("grok-4.7" to "high"),
            VendorFlavor.MIMO to ("mimo-v2.6-pro" to "low"),
        ).forEach { (flavor, modelAndEffort) ->
            val (modelId, expectedEffort) = modelAndEffort
            val body = buildResponsesRequestBody(
                ProviderConfig(
                    apiKey = "key",
                    modelId = modelId,
                    vendorFlavor = flavor,
                    thinkingEnabled = true,
                    thinkingLevel = "high",
                ),
                messages(),
                flavor.name,
            )
            assertEquals("$flavor effort", expectedEffort, body.reasoning?.effort)
            assertNull("$flavor must not send reasoning.summary", body.reasoning?.summary)
        }
    }

    @Test
    fun mimoNeverDeclaresTheHostedSearchTool() {
        // The switch defaults to on, so without the transport gate every MiMo request would carry
        // a `web_search` tool whose field shape was never verified.
        val body = buildResponsesRequestBody(
            ProviderConfig(
                apiKey = "key",
                modelId = "mimo-v2.6-pro",
                vendorFlavor = VendorFlavor.MIMO,
                openAiWebSearchEnabled = true,
                thinkingEnabled = true,
                thinkingLevel = "low",
            ),
            messages(),
            "小米 MiMo",
        )
        assertNull(body.tools)
    }
}
