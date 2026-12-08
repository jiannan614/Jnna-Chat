package uk.jnna.chat.ui.settings.group

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.jnna.chat.model.ModelThinkingCapability

/**
 * Group overhaul §3.2: a member's thinking level must be one its model actually accepts.
 *
 * The stored value is what the group admission sends, and the request builder resolves it against
 * the model again — so a level the model does not have would either be rejected by the endpoint or
 * silently mean something else. The editor clamps it at write time instead of offering a dead option.
 */
class GroupMemberThinkingClampTest {

    private val qwenLike = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "xhigh"),
    )
    private val forcedThinking = ModelThinkingCapability(
        canDisableThinking = false,
        supportedEfforts = listOf("low", "high"),
    )
    private val noEffortSelector = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
    )

    @Test
    fun `a supported level is kept`() {
        assertEquals("medium", clampThinkingLevel("medium", qwenLike))
    }

    @Test
    fun `an unsupported level lands on the nearest accepted one`() {
        // `high` is not in the model's list; `xhigh` is one step up and `medium` one step down, and
        // equal distances resolve upward so the request never asks for less thinking than it wanted.
        assertEquals("xhigh", clampThinkingLevel("high", qwenLike))
    }

    @Test
    fun `off is kept only when the endpoint can disable thinking`() {
        assertEquals("off", clampThinkingLevel("off", qwenLike))
        assertEquals("low", clampThinkingLevel("off", forcedThinking))
        assertEquals("low", clampThinkingLevel("none", forcedThinking))
    }

    @Test
    fun `a model without an effort selector stores off`() {
        assertEquals("off", clampThinkingLevel("high", noEffortSelector))
        assertEquals("off", clampThinkingLevel("off", noEffortSelector))
    }

    @Test
    fun `an unknown value never reaches the request`() {
        assertEquals("medium", clampThinkingLevel("budget:dynamic", qwenLike))
        assertEquals("low", clampThinkingLevel("  QUICK  ", qwenLike))
    }
}
