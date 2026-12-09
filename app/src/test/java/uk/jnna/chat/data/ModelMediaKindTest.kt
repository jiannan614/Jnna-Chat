package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design decision (2026-12-09): media models must not appear in the conversation picker.
 *
 * The classification is the contract; the pickers are wired on top of it. The three families are
 * deliberately asserted with real vendor ids, because the whole point of the decision is that
 * `sora-2` and `gpt-image-1` behave differently from `gemini-3-pro-image` in the UI.
 */
class ModelMediaKindTest {

    @Test
    fun `a text model is chat`() {
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("OpenAI:gpt-6.2-astra"))
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("DeepSeek:deepseek-chat"))
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("Grok:grok-4.7"))
    }

    @Test
    fun `a chat-integrated image model stays chat`() {
        // Gemini "Nano Banana": the picture arrives inside the ordinary reply, so a turn with it is
        // still a conversation and the picker must keep offering it.
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("Gemini:gemini-3-pro-image"))
        assertEquals(
            ModelMediaKind.CHAT,
            ModelMediaKindResolver.kindOf("Gemini:gemini-nano-banana-2.1"),
        )
    }

    @Test
    fun `a standalone image model is image, not chat`() {
        assertEquals(ModelMediaKind.IMAGE, ModelMediaKindResolver.kindOf("OpenAI:gpt-image-1"))
        assertEquals(ModelMediaKind.IMAGE, ModelMediaKindResolver.kindOf("xAI:grok-imagine-image-2.0"))
        assertEquals(ModelMediaKind.IMAGE, ModelMediaKindResolver.kindOf("Google:imagen-4.0-generate-001"))
    }

    @Test
    fun `a pure video model is video`() {
        assertEquals(ModelMediaKind.VIDEO, ModelMediaKindResolver.kindOf("OpenAI:sora-2"))
        assertEquals(ModelMediaKind.VIDEO, ModelMediaKindResolver.kindOf("Google:veo-3.1-generate-001"))
        assertEquals(ModelMediaKind.VIDEO, ModelMediaKindResolver.kindOf("xAI:grok-imagine-video"))
    }

    @Test
    fun `an unknown id never becomes media`() {
        // The regression that matters: a relay id nobody curated must stay a chat model, otherwise
        // enabling a media family would silently empty someone's picker.
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("relay:some-model-2026"))
        assertEquals(ModelMediaKind.CHAT, ModelMediaKindResolver.kindOf("relay:a-model-with-image-in-its-name"))
    }

    @Test
    fun `the conversation picker keeps chat models only`() {
        val enabled = listOf(
            "OpenAI:gpt-6.2-astra",
            "OpenAI:gpt-image-1",
            "OpenAI:sora-2",
            "Gemini:gemini-3-pro-image",
        )
        assertEquals(
            listOf("OpenAI:gpt-6.2-astra", "Gemini:gemini-3-pro-image"),
            ModelMediaKindResolver.chatSelectable(enabled),
        )
        assertEquals(listOf("OpenAI:gpt-image-1"), ModelMediaKindResolver.imageSelectable(enabled))
        assertEquals(listOf("OpenAI:sora-2"), ModelMediaKindResolver.videoSelectable(enabled))
    }

    @Test
    fun `the chat selector and the image bridge agree on what an image model is`() {
        val ids = listOf(
            "OpenAI:gpt-image-1",
            "Gemini:gemini-3-pro-image",
            "OpenAI:gpt-6.2-astra",
        )
        // The drawer's image cell and the classification must not drift: a model the bridge can use
        // is exactly a model the conversation picker hides.
        assertEquals(
            ModelImageCapabilityResolver.bridgeImageModels(ids),
            ModelMediaKindResolver.imageSelectable(ids),
        )
    }

    @Test
    fun `the conversation picker is filtered in the composer`() {
        val source = readAppSource("ui/chat/bottombar/ChatBottomBar.kt")
        assertTrue(
            "the model menu must offer chat models only",
            source.contains("ModelMediaKindResolver.chatSelectable(enabledModels)"),
        )
        assertTrue(
            "a model chosen from a media slot must still be sendable",
            source.contains("enabledModels.contains(selectedModel)"),
        )
    }

    @Test
    fun `the drawer offers a video slot`() {
        val host = readAppSource("ui/chat/ComposerDrawerHost.kt")
        assertTrue(host.contains("ModelMediaKindResolver.videoSelectable(enabledModels)"))
        assertTrue(host.contains("videoGenerationVisible = videoModels.isNotEmpty()"))
    }

    private fun readAppSource(relativePath: String): String {
        var cursor: java.io.File? = java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            listOf(
                java.io.File(directory, "app/src/main/java/uk/jnna/chat/$relativePath"),
                java.io.File(directory, "src/main/java/uk/jnna/chat/$relativePath"),
            ).firstOrNull(java.io.File::isFile)?.let { return it.readText() }
            cursor = directory.parentFile
        }
        error("Unable to locate $relativePath from ${System.getProperty("user.dir")}")
    }
}
