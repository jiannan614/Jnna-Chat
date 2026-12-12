package uk.jnna.chat.ui.components

import uk.jnna.chat.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The provider icon mapping, asserted against the names the settings list actually passes in.
 *
 * The regression this guards is specific and was real: the protocol-native presets are named
 * `OpenAI GPT` / `Grok (xAI)` / `Gemini (Google)` / `Claude (Anthropic)` / `小米 MiMo`, and the
 * mapping used to match bare vendor words only — so every protocol-native row fell through to the generic
 * terminal icon while the domestic ones looked right. A test on the preset display names catches
 * that; a test on `"openai"` would have stayed green through the whole bug.
 */
class ProviderIconsTest {

    @Test
    fun `OpenCode Go uses its monochrome provider icon`() {
        assertEquals(R.drawable.provider_opencode, providerIcon("OpenCode Go"))
    }

    @Test
    fun `every protocol-native preset display name gets its own mark`() {
        assertEquals(R.drawable.provider_openai, providerIcon("OpenAI GPT"))
        assertEquals(R.drawable.provider_xai, providerIcon("Grok (xAI)"))
        assertEquals(R.drawable.provider_google, providerIcon("Gemini (Google)"))
        assertEquals(R.drawable.provider_anthropic, providerIcon("Claude (Anthropic)"))
        assertEquals(R.drawable.provider_mimo, providerIcon("小米 MiMo"))
    }

    @Test
    fun `bare vendor words still resolve, for hand-named providers`() {
        assertEquals(R.drawable.provider_xai, providerIcon("xai"))
        assertEquals(R.drawable.provider_xai, providerIcon("Grok"))
        assertEquals(R.drawable.provider_mimo, providerIcon("MiMo"))
        assertEquals(R.drawable.provider_google, providerIcon("Gemini"))
        assertEquals(R.drawable.provider_anthropic, providerIcon("Claude"))
    }

    @Test
    fun `no protocol-native preset falls through to the generic icon`() {
        listOf("OpenAI GPT", "Grok (xAI)", "Gemini (Google)", "Claude (Anthropic)", "小米 MiMo")
            .forEach { name ->
                assertNotEquals(
                    "$name must not render as the hand-added-endpoint fallback",
                    R.drawable.provider_custom,
                    providerIcon(name),
                )
            }
    }

    @Test
    fun `an unknown endpoint still gets the terminal fallback`() {
        assertEquals(R.drawable.provider_custom, providerIcon("my-relay.example.com"))
        assertEquals(R.drawable.provider_custom, providerIcon(""))
    }
}
