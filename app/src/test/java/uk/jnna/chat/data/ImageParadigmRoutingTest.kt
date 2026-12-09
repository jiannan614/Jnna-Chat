package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W5 · G14: which models draw, and — more importantly — through which door.
 *
 * The two paradigms are not interchangeable: a standalone endpoint has no chat protocol and a
 * chat-integrated model answers `images/generations` with a 404, so a wrong classification fails in
 * a way the user cannot diagnose.
 */
class ImageParadigmRoutingTest {

    @Test
    fun `xai image ids are standalone endpoint models`() {
        listOf("grok-imagine-image", "grok-imagine-image-2.0", "xAI:grok-imagine-image").forEach { id ->
            assertTrue(id, ModelImageCapabilityResolver.isImageModel(id))
            assertEquals(
                id,
                ImageGenerationParadigm.STANDALONE_ENDPOINT,
                ModelImageCapabilityResolver.paradigmOf(id),
            )
            assertFalse(id, ModelImageCapabilityResolver.isChatInlineImageModel(id))
        }
    }

    @Test
    fun `gemini image tiers are chat integrated`() {
        listOf(
            "gemini-2.5-flash-image",
            "gemini-3-pro-image",
            "gemini-3-pro-image-preview",
            "gemini-3.1-flash-image",
            "gemini-3.1-flash-lite-image",
            "gemini-nano-banana-2.1",
            "Google:gemini-2.5-flash-image",
        ).forEach { id ->
            assertTrue(id, ModelImageCapabilityResolver.isImageModel(id))
            assertEquals(id, ImageGenerationParadigm.CHAT_INLINE, ModelImageCapabilityResolver.paradigmOf(id))
            assertTrue(id, ModelImageCapabilityResolver.isChatInlineImageModel(id))
        }
    }

    @Test
    fun `a gemini chat model and a relay id that merely says image stay text models`() {
        listOf(
            "gemini-2.5-flash",
            "gemini-3-pro",
            "a-model-with-image-in-its-name",
            "grok-4.7",
        ).forEach { id ->
            assertFalse(id, ModelImageCapabilityResolver.isImageModel(id))
            assertEquals(id, ModelOutputCapability.TEXT, ModelImageCapabilityResolver.inferFromName(id))
        }
    }

    @Test
    fun `the bridge only offers models that own an images endpoint`() {
        val offered = ModelImageCapabilityResolver.bridgeImageModels(
            listOf(
                "gpt-image-1",
                "grok-imagine-image",
                "gemini-2.5-flash-image",
                "cogview-4",
                "gemini-2.5-flash",
                "deepseek-chat",
            ),
        )

        assertEquals(listOf("gpt-image-1", "grok-imagine-image", "cogview-4"), offered)
    }

    @Test
    fun `an explicit user override still wins over the name`() {
        val forcedText = ModelImageCapabilityResolver.resolve(
            modelId = "gemini-2.5-flash-image",
            explicit = ModelOutputCapability.TEXT,
        )
        assertFalse(forcedText.isImageModel)
        // An override that turns a chat model into an image model must not also change the door it
        // uses: the endpoint is a property of the id, not of the user's toggle.
        assertFalse(ModelImageCapabilityResolver.isChatInlineImageModel("gemini-2.5-flash"))
    }
}
