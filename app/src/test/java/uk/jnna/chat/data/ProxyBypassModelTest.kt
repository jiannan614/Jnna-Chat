package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 45: the 免代理 area — three switches, plus the user's own domains as chips.
 *
 * The tests pin the two things the page can get wrong silently: a hand-typed range must never survive
 * into the stored list, and a domain the user typed in an earlier version must not be lost on upgrade.
 */
class ProxyBypassModelTest {

    @Test
    fun `an untouched install has all three switches on`() {
        val state = ProxyBypassModel.read("", "")
        assertEquals(ProxyBypassModel.DEFAULT_PRESETS, state.presets)
        assertEquals(3, state.presets.size)
        assertTrue(state.customDomains.isEmpty())
    }

    @Test
    fun `a hand typed range is dropped while a domain from the same list is kept`() {
        // The list 44's migration met in the wild: loopback, two private ranges, a hand-typed range
        // that is in no preset, and a printer.
        val stored = "localhost\n127.0.0.1\n10.0.0.0/8\n192.168.0.0/16\n203.0.113.0/24\n" +
            "nas.local\nprinter.corp.example.com"
        val state = ProxyBypassModel.read(stored, "")
        assertEquals(
            setOf(ProxyBypassPreset.LOOPBACK, ProxyBypassPreset.LAN),
            state.presets,
        )
        assertEquals(listOf("nas.local", "printer.corp.example.com"), state.customDomains)
        val composed = ProxyBypassModel.compose(state)
        // Preset CIDRs stay: they are the three groups, and the proxy layer needs them. What must not
        // survive is a range the user typed by hand.
        assertFalse("typed range leaked into the stored list: $composed", composed.contains("203.0.113"))
        assertTrue("LAN preset lost: $composed", composed.contains("192.168.0.0/16"))
    }

    @Test
    fun `compose then read round trips presets and domains`() {
        val state = ProxyBypassState(
            presets = setOf(ProxyBypassPreset.LAN, ProxyBypassPreset.LOCAL_NAMES),
            customDomains = listOf("nas.local", "corp.example.com"),
        )
        val stored = ProxyBypassModel.compose(state)
        val back = ProxyBypassModel.read(stored, "")
        assertEquals(state.presets, back.presets)
        assertEquals(state.customDomains, back.customDomains)
    }

    @Test
    fun `a range is refused with a reason instead of being stored`() {
        val cases = mapOf(
            "10.0.0.0/8" to BypassRejection.ADDRESS_RANGE,
            "192.168.1.1" to BypassRejection.ADDRESS_RANGE,
            "::1" to BypassRejection.ADDRESS_RANGE,
            "  " to BypassRejection.EMPTY,
            "not a domain" to BypassRejection.NOT_A_DOMAIN,
            "https://" to BypassRejection.EMPTY,
        )
        cases.forEach { (input, expected) ->
            assertEquals("input=[$input]", expected, ProxyBypassModel.classify(input, emptyList()))
        }
    }

    @Test
    fun `a pasted url is reduced to its host and accepted`() {
        val result = ProxyBypassModel.add("HTTPS://NAS.Local:5000/admin?x=1", emptyList())
        assertNull(result.rejection)
        assertEquals(listOf("nas.local"), result.domains)
    }

    @Test
    fun `a wildcard suffix is accepted and a duplicate is refused`() {
        val first = ProxyBypassModel.add("*.corp.example.com", emptyList())
        assertNull(first.rejection)
        assertEquals(listOf("*.corp.example.com"), first.domains)
        val again = ProxyBypassModel.add("*.CORP.example.com", first.domains)
        assertEquals(BypassRejection.DUPLICATE, again.rejection)
        assertEquals(first.domains, again.domains)
    }

    @Test
    fun `removing a chip leaves the others alone`() {
        val domains = listOf("a.local", "b.local", "c.local")
        assertEquals(listOf("a.local", "c.local"), ProxyBypassModel.remove("b.local", domains))
    }

    @Test
    fun `the list is capped with a reason rather than growing without bound`() {
        val full = (1..ProxyBypassModel.MAX_DOMAINS).map { "h$it.local" }
        val result = ProxyBypassModel.add("one-more.local", full)
        assertEquals(BypassRejection.TOO_MANY, result.rejection)
        assertEquals(full, result.domains)
    }

    @Test
    fun `turning a switch off keeps the user's domains`() {
        val state = ProxyBypassState(
            presets = ProxyBypassModel.DEFAULT_PRESETS,
            customDomains = listOf("nas.local"),
        )
        val next = ProxyBypassModel.toggle(state, ProxyBypassPreset.LOCAL_NAMES)
        assertFalse(ProxyBypassPreset.LOCAL_NAMES in next.presets)
        assertEquals(listOf("nas.local"), next.customDomains)
    }
}
