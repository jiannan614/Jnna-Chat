package uk.jnna.chat.data

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A later design decision (2026-12-09) supersedes the read-only row.
 *
 * An earlier design made the dialect a read-only row because ordinary users were pinning a vendor their relay
 * does not speak. The later decision keeps that concern but fixes it the other way: the real defect was "a stored
 * pin I can never change", and the answer to it is a control — not a silent rewrite to
 * [VendorFlavor.AUTO], which would both overwrite user data and change behaviour without being asked
 * (AUTO re-infers from the host and may resolve somewhere else than the pin did).
 *
 * So the contract is: the picker is back, it lists the whole enumeration, the stored value is never
 * migrated, and the resolved value is still shown next to the stored one so a GENERIC endpoint stays
 * explainable. The other half of that decision — no overseas/domestic provider split — is untouched.
 */
class VendorDialectUserSelectableTest {

    @Test
    fun `the provider detail page offers the dialect picker over the full enumeration`() {
        val detail = readAppSource("ui/settings/SettingsProviderDetailPage.kt")
        assertTrue(
            "the picker must list VendorFlavor.selectable, so new flavors appear without a screen edit",
            detail.contains("VendorFlavor.selectable"),
        )
        assertTrue(
            "a tap must write the chosen dialect",
            detail.contains("setCustomProviderVendorFlavor"),
        )
    }

    @Test
    fun `the row shows the stored dialect and the resolved one`() {
        val detail = readAppSource("ui/settings/SettingsProviderDetailPage.kt")
        assertTrue(
            "the resolved value must stay visible, so a GENERIC endpoint is explainable",
            detail.contains("vendorFlavorLabel(effectiveFlavor)"),
        )
        assertTrue(
            "the stored value must be what the row's trailing label shows",
            detail.contains("vendorFlavorLabel(customConfig.vendorFlavor)"),
        )
        assertTrue("the row must stay labelled", detail.contains("R.string.vendor_flavor_label"))
    }

    @Test
    fun `nothing silently migrates a stored dialect`() {
        val offenders = listOf(
            "data/SettingsManager.kt",
            "data/repository/SettingsRepository.kt",
            "data/CustomProviderConfig.kt",
            "viewmodel/ProviderRegistry.kt",
        ).filter { path ->
            val source = readAppSourceOrNull(path) ?: return@filter false
            // A migration would look like rewriting the field wholesale on read/import.
            Regex("""copy\([^)]*vendorFlavor\s*=\s*VendorFlavor\.AUTO""").containsMatchIn(source) ||
                source.contains("vendorFlavor = VendorFlavor.AUTO) }")
        }
        assertTrue(
            "no source may rewrite a stored dialect to AUTO; found $offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `providers are still not split into overseas and domestic sections`() {
        val detail = readAppSourceOrNull("ui/settings/SettingsProviderPage.kt").orEmpty()
        assertFalse(
            "the flat provider list still stands",
            detail.contains("OverseasProviders.overseas") ||
                detail.contains("OverseasProviders.domestic"),
        )
    }

    private fun readAppSourceOrNull(relativePath: String): String? {
        var cursor: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(8) {
            val directory = checkNotNull(cursor)
            listOf(
                File(directory, "app/src/main/java/uk/jnna/chat/$relativePath"),
                File(directory, "src/main/java/uk/jnna/chat/$relativePath"),
            ).firstOrNull(File::isFile)?.let { return it.readText() }
            cursor = directory.parentFile
        }
        return null
    }

    private fun readAppSource(relativePath: String): String =
        checkNotNull(readAppSourceOrNull(relativePath)) {
            "Unable to locate $relativePath from ${System.getProperty("user.dir")}"
        }
}
