package uk.jnna.chat.data

import org.junit.Assert.assertEquals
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
    fun curatedListKeepsOnlyTheThreeAdaptedVendors() {
        // Cutting the ecosystem is a product decision, not an accident: DeepSeek stays a real
        // adapter, these three stay curated, everything else (GLM included) is a hand-added
        // compatibility endpoint.
        assertEquals(
            listOf("通义千问", "豆包", "腾讯混元"),
            DomesticProviderPresets.all.map { it.displayName },
        )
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
