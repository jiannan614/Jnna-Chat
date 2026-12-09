package uk.jnna.chat.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.viewmodel.customEndpointBaseUrlCandidates

/**
 * G13: the protocol picker offers the two native protocols and the endpoint resolver stops
 * returning nothing for them.
 */
class CustomEndpointProtocolSelectionTest {

    @Test
    fun `a hand-added provider can pick both native protocols`() {
        assertEquals(
            listOf(
                CustomEndpointProtocol.OPENAI,
                CustomEndpointProtocol.GOOGLE,
                CustomEndpointProtocol.ANTHROPIC,
            ),
            CustomEndpointProtocol.selectable,
        )
    }

    @Test
    fun `a native protocol resolves the endpoint exactly as the user wrote it`() {
        // No `/v1` guessing: Gemini's version segment is `v1beta` and Anthropic's messages path is
        // built by its own provider, so the OpenAI convention would be wrong for one of them.
        assertEquals(
            listOf("https://api.anthropic.com"),
            customEndpointBaseUrlCandidates(
                CustomEndpointProtocol.ANTHROPIC,
                "https://api.anthropic.com/",
            ),
        )
        assertEquals(
            listOf("https://generativelanguage.googleapis.com"),
            customEndpointBaseUrlCandidates(
                CustomEndpointProtocol.GOOGLE,
                "  https://generativelanguage.googleapis.com  ",
            ),
        )
    }

    @Test
    fun `an unknown protocol still resolves nothing`() {
        assertEquals(
            emptyList<String?>(),
            customEndpointBaseUrlCandidates(CustomEndpointProtocol.UNKNOWN, "https://relay.example"),
        )
    }

    @Test
    fun `the add dialog creates the provider with the picked protocol`() {
        val source = readSettingsSource("SettingsProviderPage.kt")
        assertTrue(
            "the dialog must offer every selectable protocol",
            source.contains("CustomEndpointProtocol.selectable.forEach"),
        )
        assertTrue(
            "the dialog must not hard-code OpenAI any more",
            !source.contains("protocol = CustomEndpointProtocol.OPENAI,"),
        )
        assertTrue(
            "the picked protocol has to reach the provider record",
            source.contains("onAdd(trimmedName, trimmedUrl, protocol)"),
        )
        listOf(
            "provider_protocol_label",
            "provider_protocol_openai",
            "provider_protocol_google",
            "provider_protocol_anthropic",
        ).forEach { key ->
            assertTrue("missing string resource: $key", source.contains("R.string.$key"))
        }
    }

    private fun readSettingsSource(fileName: String): String {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            listOf(
                File(directory, "app/src/main/java/uk/jnna/chat/ui/settings/$fileName"),
                File(directory, "src/main/java/uk/jnna/chat/ui/settings/$fileName"),
            ).firstOrNull(File::isFile)?.let { return it.readText() }
            cursor = directory.parentFile
        }
        error("Unable to locate $fileName from ${System.getProperty("user.dir")}")
    }
}
