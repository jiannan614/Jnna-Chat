package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelImageCapabilityTest {

    @Test
    fun `an explicit user choice wins over the preset list and the name`() {
        val overridden = ModelImageCapabilityResolver.resolve(
            modelId = "gpt-image-1",
            explicit = ModelOutputCapability.TEXT,
        )
        assertEquals(ModelOutputCapability.TEXT, overridden.output)
        assertEquals(ModelImageCapabilitySource.EXPLICIT, overridden.source)

        val forced = ModelImageCapabilityResolver.resolve(
            modelId = "some-relay-model",
            explicit = ModelOutputCapability.IMAGE,
        )
        assertEquals(ModelOutputCapability.IMAGE, forced.output)
        assertEquals(ModelImageCapabilitySource.EXPLICIT, forced.source)
    }

    @Test
    fun `curated ids are image models with and without a provider prefix`() {
        listOf("gpt-image-1", "OpenAI:gpt-image-1", "cogview-4", "智谱:cogview-4").forEach { id ->
            val capability = ModelImageCapabilityResolver.resolve(id)
            assertTrue(id, capability.isImageModel)
            assertEquals(id, ModelImageCapabilitySource.PRESET, capability.source)
        }
    }

    @Test
    fun `unrecognised ids stay text models so chat models cannot regress`() {
        listOf(
            "gpt-6-astra",
            "claude-opus-5",
            "deepseek-chat",
            "qwen-plus",
            "qwen4-max",
            "doubao-seed-2-1-pro-260628",
            "hy4",
            "hy3",
            "some-relay-model",
            "a-model-with-image-in-its-name",
        ).forEach { id ->
            val capability = ModelImageCapabilityResolver.resolve(id)
            assertFalse(id, capability.isImageModel)
            assertEquals(id, ModelOutputCapability.TEXT, capability.output)
            assertEquals(id, ModelImageCapabilitySource.INFERRED, capability.source)
        }
    }

    @Test
    fun `the name heuristic only recognises outright image families`() {
        assertEquals(
            ModelOutputCapability.IMAGE,
            ModelImageCapabilityResolver.inferFromName("doubao-seedream-3-0-t2i-250415"),
        )
        assertEquals(
            ModelOutputCapability.IMAGE,
            ModelImageCapabilityResolver.inferFromName("black-forest-labs/FLUX.1-schnell"),
        )
        assertEquals(
            ModelOutputCapability.TEXT,
            ModelImageCapabilityResolver.inferFromName("doubao-seed-2-1-pro-260628"),
        )
        assertEquals(
            ModelOutputCapability.TEXT,
            ModelImageCapabilityResolver.inferFromName("gemini-2.5-flash"),
        )
    }

    @Test
    fun `preset text model lists never contain an image model`() {
        val presetModels = ProviderPresets.all.flatMap { it.defaultModels }
        assertTrue("presets must seed at least one model", presetModels.isNotEmpty())
        presetModels.forEach { id ->
            assertFalse(id, ModelImageCapabilityResolver.isImageModel(id))
        }
    }

    @Test
    fun `text model defaults filter image models out`() {
        val filtered = ModelImageCapabilityResolver.textModelDefaults(
            listOf("qwen-plus", "wanx2.1-t2i-turbo", "hy4", "cogview-4"),
        )
        assertEquals(listOf("qwen-plus", "hy4"), filtered)
    }
}
