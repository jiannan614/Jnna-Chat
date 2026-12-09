package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W6 · G15: which models answer with a video.
 *
 * The failure mode this guards against is routing a chat model to a job endpoint (or the reverse):
 * both fail with an error the user cannot interpret.
 */
class ModelVideoCapabilityTest {

    @Test
    fun `the curated video ids are recognised with and without a provider prefix`() {
        listOf(
            "sora-2",
            "sora-2-pro",
            "OpenAI:sora-2",
            "grok-imagine-video-1.5",
            "xAI:grok-imagine-video-1.5",
            "veo-3.1-generate-001",
            "veo-2.0-generate-001",
        ).forEach { id ->
            assertTrue(id, ModelVideoCapabilityResolver.isVideoModel(id))
        }
    }

    @Test
    fun `chat and image models are never video models`() {
        listOf(
            "gpt-6-astra",
            "claude-opus-5",
            "deepseek-chat",
            "gemini-2.5-flash",
            "gemini-2.5-flash-image",
            "gpt-image-1",
            "grok-imagine-image",
            "a-model-with-video-in-its-name",
        ).forEach { id ->
            assertFalse(id, ModelVideoCapabilityResolver.isVideoModel(id))
        }
    }

    @Test
    fun `preset text model lists never contain a video model`() {
        val presetModels = ProviderPresets.all.flatMap { it.defaultModels }
        assertTrue("presets must seed at least one model", presetModels.isNotEmpty())
        presetModels.forEach { id ->
            assertFalse(id, ModelVideoCapabilityResolver.isVideoModel(id))
        }
    }

    @Test
    fun `text model defaults filter video models out`() {
        val filtered = ModelVideoCapabilityResolver.textModelDefaults(
            listOf("qwen-plus", "sora-2", "hy4", "veo-3.1-generate-001"),
        )
        assertEquals(listOf("qwen-plus", "hy4"), filtered)
    }
}
