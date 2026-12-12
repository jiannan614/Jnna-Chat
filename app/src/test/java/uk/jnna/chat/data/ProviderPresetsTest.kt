package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderPresetsTest {

    @Test
    fun everyPresetHasAUniqueIdAndDisplayName() {
        val ids = ProviderPresets.all.map { it.id }
        val names = ProviderPresets.all.map { it.displayName }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun curatedListIsExactlyTheVendorsWithAVerifiedDialect() {
        // The list is a claim about the request builder, not a marketing list: every vendor here has
        // an entry in VendorDialectTable, so its preset sends the fields its endpoint documents.
        // DeepSeek stays a real built-in adapter and is therefore absent.
        assertEquals(
            listOf(
                "通义千问", "豆包", "腾讯混元", "智谱 GLM", "Kimi",
                "文心一言", "讯飞星火", "MiniMax", "阶跃星辰",
            ),
            OpenAiCompatiblePresets.all.map { it.displayName },
        )
    }

    @Test
    fun everyOpenAiCompatiblePresetPinsADialectTheTableActuallyHas() {
        // A preset whose flavor has no table entry would silently fall back to the compatibility
        // body, i.e. a vendor-private field the endpoint needs would never be sent.
        OpenAiCompatiblePresets.all.forEach { preset ->
            assertNotEquals(
                "${preset.displayName} must not be GENERIC",
                VendorFlavor.GENERIC,
                preset.flavor,
            )
            assertNotEquals(
                "${preset.displayName} must not be AUTO",
                VendorFlavor.AUTO,
                preset.flavor,
            )
            assertNotEquals(
                "${preset.displayName} must not be SILICONFLOW (no dialect entry)",
                VendorFlavor.SILICONFLOW,
                preset.flavor,
            )
        }
    }

    @Test
    fun presetsSeedOnlyTextModels() {
        // Image/video ids would land in a chat picker and fail on the first message.
        val imageMarkers = listOf("image", "seedream", "wanx", "cogview", "t2v", "i2v", "video")
        ProviderPresets.all.forEach { preset ->
            preset.defaultModels.forEach { model ->
                imageMarkers.forEach { marker ->
                    assertFalse(
                        "${preset.displayName} seeds a non-text model: $model",
                        model.lowercase().contains(marker),
                    )
                }
            }
        }
    }

    @Test
    fun ollamaIsOfferedAsACompatibilityModeLocalEndpoint() {
        val ollama = ProviderPresets.byDisplayName("Ollama 本地")!!
        assertEquals(VendorFlavor.GENERIC, ollama.flavor)
        // A local endpoint receives a plain body: no reasoning field, no vendor dialect.
        assertEquals(ThinkingDialect.NONE, ollama.thinkingDialect)
        assertTrue(ollama.baseUrl.startsWith("http://127.0.0.1"))
        assertTrue(ollama.baseUrl.endsWith("/v1"))
    }

    @Test
    fun domesticPresetsKeepTheirVendorFlavor() {
        ProviderPresets.all
            .filter { it.id != "ollama" }
            .forEach { preset ->
                assertNotEquals(
                    "${preset.displayName} must pin its vendor dialect",
                    VendorFlavor.AUTO,
                    preset.flavor,
                )
            }
    }

    @Test
    fun displayNamesAreTheLookupKeyUsedBySettings() {
        ProviderPresets.all.forEach { preset ->
            assertEquals(preset, ProviderPresets.byDisplayName(preset.displayName))
            assertEquals(preset, ProviderPresets.byId(preset.id))
        }
    }
}
