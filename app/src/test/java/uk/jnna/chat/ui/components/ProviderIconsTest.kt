package uk.jnna.chat.ui.components

import uk.jnna.chat.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The provider icon mapping, asserted against the names the settings list actually passes in.
 *
 * The regression this guards is specific and was real: the protocol-native presets used to be named
 * `OpenAI GPT` / `Grok (xAI)` / `Gemini (Google)` / `Claude (Anthropic)`, and the mapping used to
 * match bare vendor words only — so every protocol-native row fell through to the generic terminal
 * icon while the domestic ones looked right. The rows are now named by model family only (`GPT`,
 * `Grok`, …), but a record an earlier build created still carries its old name until the startup
 * rename retires it, so both spellings must keep resolving.
 */
class ProviderIconsTest {

    @Test
    fun `OpenCode Go uses its monochrome provider icon`() {
        assertEquals(R.drawable.provider_opencode, providerIcon("OpenCode Go"))
    }

    @Test
    fun `every protocol-native preset display name gets its own mark`() {
        assertEquals(R.drawable.provider_openai, providerIcon("GPT"))
        assertEquals(R.drawable.provider_xai, providerIcon("Grok"))
        assertEquals(R.drawable.provider_google, providerIcon("Gemini"))
        assertEquals(R.drawable.provider_anthropic, providerIcon("Claude"))
        assertEquals(R.drawable.provider_mimo, providerIcon("小米 MiMo"))
    }

    @Test
    fun `the names an earlier build shipped still resolve while a record waits to be renamed`() {
        assertEquals(R.drawable.provider_openai, providerIcon("OpenAI GPT"))
        assertEquals(R.drawable.provider_xai, providerIcon("Grok (xAI)"))
        assertEquals(R.drawable.provider_google, providerIcon("Gemini (Google)"))
        assertEquals(R.drawable.provider_anthropic, providerIcon("Claude (Anthropic)"))
    }

    @Test
    fun `bare vendor words still resolve, for hand-named providers`() {
        assertEquals(R.drawable.provider_xai, providerIcon("xai"))
        assertEquals(R.drawable.provider_xai, providerIcon("Grok"))
        assertEquals(R.drawable.provider_mimo, providerIcon("MiMo"))
        assertEquals(R.drawable.provider_google, providerIcon("Gemini"))
        assertEquals(R.drawable.provider_anthropic, providerIcon("Claude"))
        assertEquals(R.drawable.provider_openai, providerIcon("openai"))
    }

    @Test
    fun `no preset name, current or retired, falls through to the generic icon`() {
        val names = uk.jnna.chat.data.ProtocolProviderPresets.displayNames +
            uk.jnna.chat.data.ProtocolProviderPresets.renamedFrom.keys
        names.forEach { name ->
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
