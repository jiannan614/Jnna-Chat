package uk.jnna.chat.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract for the five presets of the protocol-native batch.
 *
 * Kept out of `ProviderPresetsTest` on purpose: that file asserts the curated domestic list
 * verbatim, and this batch must never be able to change what that list claims.
 */
class ProtocolProviderPresetsTest {

    private val expected = mapOf(
        "openai" to Triple(CustomEndpointProtocol.OPENAI, true, VendorFlavor.OPENAI),
        "grok" to Triple(CustomEndpointProtocol.OPENAI, true, VendorFlavor.XAI),
        "gemini" to Triple(CustomEndpointProtocol.GOOGLE, false, VendorFlavor.GENERIC),
        "claude" to Triple(CustomEndpointProtocol.ANTHROPIC, false, VendorFlavor.GENERIC),
        "mimo" to Triple(CustomEndpointProtocol.OPENAI, true, VendorFlavor.MIMO),
    )

    @Test
    fun `the batch is exactly the five documented presets`() {
        assertEquals(
            listOf("openai", "grok", "gemini", "claude", "mimo"),
            ProtocolProviderPresets.all.map { it.id },
        )
    }

    @Test
    fun `ids and display names are unique`() {
        val all = ProtocolProviderPresets.all
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertEquals(all.size, all.map { it.displayName }.distinct().size)
        assertEquals(all.size, ProtocolProviderPresets.displayNames.size)
    }

    @Test
    fun `protocol transport and flavor match the locked table`() {
        ProtocolProviderPresets.all.forEach { preset ->
            val (protocol, responses, flavor) = expected.getValue(preset.id)
            assertEquals("${preset.id} protocol", protocol, preset.protocol)
            assertEquals("${preset.id} responsesApiEnabled", responses, preset.responsesApiEnabled)
            assertEquals("${preset.id} flavor", flavor, preset.flavor)
        }
    }

    @Test
    fun `an available preset either pins a dialect entry or speaks a native protocol`() {
        ProtocolProviderPresets.all.filter { it.available }.forEach { preset ->
            assertFalse("${preset.id} must not pin AUTO", preset.flavor == VendorFlavor.AUTO)
            if (preset.protocol != CustomEndpointProtocol.OPENAI) {
                // A native-protocol vendor builds its own body: there is no OpenAI-compatible
                // dialect to claim, so GENERIC is the honest value.
                assertEquals("${preset.id} flavor", VendorFlavor.GENERIC, preset.flavor)
                return@forEach
            }
            assertFalse("${preset.id} must not pin GENERIC", preset.flavor == VendorFlavor.GENERIC)
            assertTrue(
                "${preset.id} pins ${preset.flavor} but VendorDialectTable has no entry for it",
                VendorDialectTable.of(preset.flavor) != null,
            )
        }
    }

    @Test
    fun `a preset is unavailable exactly while its protocol has no provider class`() {
        // Both native protocols landed: Anthropic in W3, Gemini in W4.
        val unavailable = ProtocolProviderPresets.all.filter { !it.available }
        assertTrue("every preset must be usable now", unavailable.isEmpty())
        assertTrue(ProtocolProviderPresets.claude.available)
        assertEquals(CustomEndpointProtocol.ANTHROPIC, ProtocolProviderPresets.claude.protocol)
        assertTrue(ProtocolProviderPresets.gemini.available)
        assertEquals(CustomEndpointProtocol.GOOGLE, ProtocolProviderPresets.gemini.protocol)
        ProtocolProviderPresets.all
            .filter { it.protocol != CustomEndpointProtocol.OPENAI }
            .forEach { preset ->
                assertFalse(
                    "${preset.id} must not open a Responses transport on a native protocol",
                    preset.responsesApiEnabled,
                )
                assertTrue("${preset.id} must explain itself", preset.note.isNotBlank())
            }
    }

    @Test
    fun `only the responses transport presets open it`() {
        assertTrue(ProtocolProviderPresets.openAi.responsesApiEnabled)
        assertTrue(ProtocolProviderPresets.grok.responsesApiEnabled)
        assertTrue(ProtocolProviderPresets.mimo.responsesApiEnabled)
        assertFalse(ProtocolProviderPresets.gemini.responsesApiEnabled)
        assertFalse(ProtocolProviderPresets.claude.responsesApiEnabled)
    }

    @Test
    fun `starter models stay text-only and current`() {
        val openAi = ProtocolProviderPresets.openAi.defaultModels
        assertTrue("the OpenAI preset must be usable before the first sync", openAi.isNotEmpty())
        openAi.forEach { id ->
            assertTrue("$id is not an OpenAI id", id.startsWith("gpt-"))
            assertFalse("$id is an image model", id.contains("image"))
        }
        val mimo = ProtocolProviderPresets.mimo.defaultModels
        assertEquals(
            listOf("mimo-v2.6-flash", "mimo-v2.6-pro", "mimo-v2.6-pro-ultraspeed"),
            mimo,
        )
        mimo.forEach { id -> assertFalse("$id is a retired v2.5 model", id.contains("v2.5")) }
    }

    @Test
    fun `the settings page lists every preset in the built-in group with no region split`() {
        val settings = readAppSource("ui/settings/SettingsProviderPage.kt")
        // 决定 V (2026-12-09): one flat built-in list. The app ships to a global audience, so the
        // The legacy two-section partition of this object is gone.
        assertTrue(
            "every preset must be rendered from the single list",
            settings.contains("ProtocolProviderPresets.all.forEach"),
        )

    }

    @Test
    fun `the curated OpenAI-compatible list is untouched by this batch`() {
        val curated = OpenAiCompatiblePresets.all.map { it.displayName }
        assertEquals("the curated list is still the nine verified vendors", 9, curated.size)
        ProtocolProviderPresets.all.forEach { preset ->
            assertFalse(
                "${preset.displayName} must not join the curated list",
                curated.contains(preset.displayName),
            )
        }
        // And it must not be reachable from the domestic preset list either.
        assertFalse(ProviderPresets.all.any { it.displayName == ProtocolProviderPresets.openAi.displayName })
    }

    @Test
    fun `settings and onboarding create a preset with its own protocol and transport`() {
        val settings = readAppSource("ui/settings/SettingsProviderPage.kt")
        val welcome = readAppSource("ui/onboarding/WelcomeScreen.kt")

        listOf(settings to "settings", welcome to "onboarding").forEach { (source, where) ->
            assertTrue("$where must pass the preset protocol", source.contains("protocol = preset.protocol"))
            assertTrue(
                "$where must pass the preset transport",
                source.contains("responsesApiEnabled = preset.responsesApiEnabled"),
            )
        }
        assertTrue(
            "an unavailable preset must not be tappable",
            settings.contains("enabled = preset.available") &&
                settings.contains("R.string.provider_preset_native_pending"),
        )
        assertTrue(
            "onboarding must not offer a preset that cannot answer",
            welcome.contains("ProtocolProviderPresets.all.filter { it.available }"),
        )
    }

    @Test
    fun `the disabled note exists in every language`() {
        val resDir = locateResDir()
        // Only directories that actually carry a strings.xml: `values-night` and friends hold
        // colours and themes, not strings.
        val dirs = resDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("values") && File(it, "strings.xml").isFile }
            .orEmpty()
        assertTrue("no values directories found", dirs.size >= 12)
        dirs.forEach { dir ->
            assertTrue(
                "${dir.name} is missing provider_preset_native_pending",
                File(dir, "strings.xml").readText().contains("provider_preset_native_pending"),
            )
        }
    }

    private fun locateResDir(): File {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            listOf(
                File(directory, "app/src/main/res"),
                File(directory, "src/main/res"),
            ).firstOrNull(File::isDirectory)?.let { return it }
            cursor = directory.parentFile
        }
        error("Unable to locate res from ${System.getProperty("user.dir")}")
    }

    private fun readAppSource(relativePath: String): String {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            listOf(
                File(directory, "app/src/main/java/uk/jnna/chat/$relativePath"),
                File(directory, "src/main/java/uk/jnna/chat/$relativePath"),
            ).firstOrNull(File::isFile)?.let { return it.readText() }
            cursor = directory.parentFile
        }
        error("Unable to locate $relativePath from ${System.getProperty("user.dir")}")
    }
}
