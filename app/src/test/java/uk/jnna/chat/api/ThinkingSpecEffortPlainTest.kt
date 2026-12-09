package uk.jnna.chat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.jnna.chat.data.SamplingSpec
import uk.jnna.chat.data.SearchSpec
import uk.jnna.chat.data.ThinkingSpec
import uk.jnna.chat.data.TokenField
import uk.jnna.chat.data.TokenSpec
import uk.jnna.chat.data.VendorDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.model.ModelThinkingCapability
import uk.jnna.chat.model.ResolvedThinking

/**
 * Contract for [ThinkingSpec.EffortPlain] — the effort field with **no off value**.
 *
 * The projection is exercised against a hand-built dialect on purpose. Every shipped entry that uses
 * this shape (OpenAI, xAI) documents no way to turn reasoning off, so its capability keeps thinking
 * on and always resolves an effort: the two branches that make EffortPlain different from
 * `EffortOnly` ("off omits the field" and "no effort omits the field") are unreachable through the
 * table and would otherwise ship untested.
 */
class ThinkingSpecEffortPlainTest {

    private val dialect = VendorDialect(
        flavor = VendorFlavor.OPENAI,
        thinking = { ThinkingSpec.EffortPlain() },
        thinkingCapability = {
            ModelThinkingCapability(
                canDisableThinking = true,
                supportedEfforts = listOf("low", "high"),
                supportsThinkingBudget = false,
                supportsEffortWithBudget = false,
            )
        },
        search = SearchSpec.ResponsesApi,
        token = TokenSpec(TokenField.MAX_COMPLETION_TOKENS),
        sampling = { SamplingSpec.Unrestricted },
    )

    private fun project(resolved: ResolvedThinking): OpenAiChatRequest =
        with(DomesticRequestAdapter) {
            OpenAiChatRequest(model = "", messages = emptyList()).projectThinking(
                config = config(),
                dialect = dialect,
                resolved = resolved,
                disabled = resolved.disabled,
                effort = resolved.effort,
            )
        }

    private fun config() = ProviderConfig(
        apiKey = "key",
        modelId = "gpt-6-astra",
        baseUrl = "https://api.openai.com/v1",
        vendorFlavor = VendorFlavor.OPENAI,
        thinkingEnabled = true,
        thinkingLevel = "high",
        thinkingBudgetEnabled = false,
        thinkingBudgetTokens = 4096,
    )

    private fun resolved(
        enabled: Boolean,
        effort: String?,
    ) = ResolvedThinking(
        enabled = enabled,
        effort = effort,
        budgetTokens = null,
        capability = dialect.thinkingCapability("gpt-6-astra"),
    )

    @Test
    fun `an enabled request sends the effort verbatim`() {
        assertEquals("high", project(resolved(enabled = true, effort = "high")).reasoningEffort)
    }

    @Test
    fun `thinking off sends no field at all`() {
        // EffortOnly would write an off value here; EffortPlain has none to write, and an invented
        // string is a 400 on OpenAI. The vendor default stays in charge.
        assertNull(project(resolved(enabled = false, effort = null)).reasoningEffort)
    }

    @Test
    fun `an enabled request without an effort sends no field at all`() {
        assertNull(project(resolved(enabled = true, effort = null)).reasoningEffort)
    }

    @Test
    fun `no switch field is ever written`() {
        val adapted = project(resolved(enabled = true, effort = "low"))
        // The shape is "one field carries the level" — no object switch, no boolean, no budget.
        assertNull(adapted.thinking)
        assertNull(adapted.enableThinking)
        assertNull(adapted.thinkingBudget)
        assertNull(adapted.outputConfig)
    }

    @Test
    fun `the default field name is the OpenAI standard one`() {
        // The projection is keyed on this name; a vendor needing another field must add a branch
        // there rather than silently sending `reasoning_effort`.
        assertEquals("reasoning_effort", ThinkingSpec.EffortPlain().field)
        assertEquals("reasoning_effort", ThinkingSpec.EffortPlain(field = "reasoning_effort").field)
    }
}
