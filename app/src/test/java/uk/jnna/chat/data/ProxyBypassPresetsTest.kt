package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 44: the bypass list is three named switches, not a CIDR text box.
 *
 * What is asserted is the round trip the settings page relies on — what is stored, what the switches
 * read back, and that turning one off cannot take the others with it.
 */
class ProxyBypassPresetsTest {

    @Test
    fun `an unset list starts with loopback and the local network on`() {
        val selected = ProxyBypassPresets.select("")
        assertEquals(setOf(ProxyBypassPreset.LOOPBACK, ProxyBypassPreset.LAN), selected)
        assertFalse(selected.contains(ProxyBypassPreset.LOCAL_NAMES))
    }

    @Test
    fun `compose then select round trips every non-empty combination`() {
        // The empty set is the one combination that cannot round trip by design: an unset list means
        // "defaults" (loopback + LAN), which is what a fresh install gets.
        for (loopback in listOf(true, false)) {
            for (lan in listOf(true, false)) {
                for (local in listOf(true, false)) {
                    val chosen = buildSet {
                        if (loopback) add(ProxyBypassPreset.LOOPBACK)
                        if (lan) add(ProxyBypassPreset.LAN)
                        if (local) add(ProxyBypassPreset.LOCAL_NAMES)
                    }
                    if (chosen.isEmpty()) continue
                    val stored = ProxyBypassPresets.compose(chosen)
                    assertEquals("stored=[$stored]", chosen, ProxyBypassPresets.select(stored))
                }
            }
        }
        assertEquals(
            setOf(ProxyBypassPreset.LOOPBACK, ProxyBypassPreset.LAN),
            ProxyBypassPresets.select(ProxyBypassPresets.compose(emptySet())),
        )
    }

    @Test
    fun `a list typed by hand in an earlier version is replaced by the switches`() {
        // An old free-text value with a made-up range: after the first save only presets remain.
        val stored = ProxyBypassPresets.compose(
            ProxyBypassPresets.toggle(ProxyBypassPresets.select("192.168.5.0/24\nmyhost"), ProxyBypassPreset.LAN),
        )
        assertFalse(stored.contains("192.168.5.0/24"))
        assertFalse(stored.contains("myhost"))
        assertTrue(stored.contains("10.0.0.0/8"))
    }

    @Test
    fun `toggling one switch leaves the others untouched`() {
        val start = setOf(ProxyBypassPreset.LOOPBACK, ProxyBypassPreset.LAN)
        val off = ProxyBypassPresets.toggle(start, ProxyBypassPreset.LOOPBACK)
        assertEquals(setOf(ProxyBypassPreset.LAN), off)
        assertEquals(start, ProxyBypassPresets.toggle(off, ProxyBypassPreset.LOOPBACK))
    }

    @Test
    fun `every preset entry is something the bypass matcher understands`() {
        // The matcher in HttpClient accepts an exact host, a `*.suffix` wildcard, or an IPv4 CIDR.
        val cidr = Regex("^\\d{1,3}(\\.\\d{1,3}){3}/\\d{1,2}$")
        ProxyBypassPreset.entries.flatMap { preset -> preset.entries.toList() }.forEach { entry ->
            val supported = cidr.matches(entry) || entry.startsWith("*.") || !entry.contains('/')
            assertTrue("unsupported bypass entry: $entry", supported)
        }
    }
}
