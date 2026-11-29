package uk.jnna.chat.ui.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the merged-font approach.
 *
 * The default family is one file per weight that carries Inter glyphs for Latin/digits and MiSans
 * glyphs for hanzi — Compose cannot express a per-character fallback across weights, so the two
 * faces are merged at build preparation time (see `development/字体-Inter-MiSans.md`). These tests
 * exist because the failure modes are silent: dropping a weight quietly degrades bold text to the
 * nearest neighbour, and shipping a full-range CJK font instead of the GB2312 subset silently adds
 * ~30 MB to the APK.
 */
class InterMiSansFontSourceContractTest {
    @Test
    fun `default type family is the Inter-MiSans merge with four weights`() {
        val source = sourceFile("app/src/main/java/uk/jnna/chat/ui/theme/Type.kt").readText()

        assertTrue(source.contains("val InterMiSansFamily = FontFamily("))
        listOf("regular", "medium", "semibold", "bold").forEach { weight ->
            assertTrue("missing $weight", source.contains("R.font.jnna_sans_$weight"))
        }
        assertEquals(4, Regex("R\\.font\\.jnna_sans_").findAll(source).count())
    }

    @Test
    fun `font resources are exactly the four merged files within the subset budget`() {
        val merged = sourceFile("app/src/main/res/font").listFiles()
            .orEmpty()
            .filter { it.name.startsWith("jnna_sans_") }
            .sortedBy { it.name }

        assertEquals(
            listOf(
                "jnna_sans_bold.ttf",
                "jnna_sans_medium.ttf",
                "jnna_sans_regular.ttf",
                "jnna_sans_semibold.ttf",
            ),
            merged.map { it.name },
        )
        // GB2312 subset lands at ~1.8 MB per weight; a full-range CJK font is 7–8 MB. The ceiling
        // catches an accidental full-range replacement before it ships tens of megabytes.
        merged.forEach { file ->
            assertTrue(
                "${file.name} is ${file.length()} bytes, exceeding the subset budget",
                file.length() in 1_000_000L..2_600_000L,
            )
        }
    }

    @Test
    fun `no legacy variable font remains anywhere`() {
        val fonts = sourceFile("app/src/main/res/font").listFiles().orEmpty()
        assertFalse(fonts.any { it.name.startsWith("mioutfit_") })

        val source = sourceFile("app/src/main/java/uk/jnna/chat/ui/theme/Type.kt").readText()
        assertFalse(source.contains("mioutfit_variable"))
    }

    private fun sourceFile(relativePath: String): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            File(directory, relativePath).takeIf(File::exists)?.let { return it }
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relativePath")
    }
}
