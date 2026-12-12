package uk.jnna.chat.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.LocalProxyKind

/**
 * G18: the proxy decision table.
 *
 * Every case here is one the engine cannot defend against on its own: a proxy that is half
 * configured must go direct rather than make every request look like a dead network, and the
 * loopback/private ranges must stay bypassed no matter what the user typed (决定 F).
 *
 * 48: [ProxySettingsSynchronizer.resolve] now returns the switch, the endpoint and the bypass list
 * together, because one resolved value feeds both the per-provider routing decision and the HTTP
 * client. The assertions moved down one field (`.config`) rather than changing meaning.
 */
class ProxySettingsSynchronizerTest {

    private fun resolve(
        enabled: Boolean = true,
        type: String = "http",
        host: String = "127.0.0.1",
        port: String = "7890",
        username: String = "",
        password: String = "",
        bypass: String = "",
    ) = ProxySettingsSynchronizer.resolve(enabled, type, host, port, username, password, bypass)

    @Test
    fun `the switch being off means direct`() {
        val resolved = resolve(enabled = false)
        assertFalse(resolved.enabled)
        assertNull(resolved.config)
    }

    @Test
    fun `a blank host or an illegal port means no endpoint, not a broken network`() {
        assertNull(resolve(host = "   ").config)
        assertNull(resolve(port = "").config)
        assertNull(resolve(port = "not-a-number").config)
        assertNull(resolve(port = "0").config)
        assertNull(resolve(port = "65536").config)
        assertNull(resolve(port = "-1").config)
    }

    @Test
    fun `the switch stays on even when the endpoint is unusable`() {
        // The switch is the user's intent; the config is whether it can be honoured. Keeping these
        // apart is what lets the routing page say "on, but not filled in" instead of "off".
        val resolved = resolve(port = "")
        assertTrue(resolved.enabled)
        assertNull(resolved.config)
    }

    @Test
    fun `http and socks are told apart by the stored type word`() {
        assertEquals(LocalProxyKind.HTTP, resolve(type = "http").config?.kind)
        assertEquals(LocalProxyKind.SOCKS5, resolve(type = "socks").config?.kind)
        assertEquals(LocalProxyKind.SOCKS5, resolve(type = "SOCKS5").config?.kind)
        // Anything unrecognised falls back to HTTP rather than silently disabling the proxy.
        assertEquals(LocalProxyKind.HTTP, resolve(type = "weird").config?.kind)
    }

    @Test
    fun `credentials are carried and trimmed`() {
        val config = requireNotNull(resolve(username = "  alice  ", password = "s3cret").config)
        assertEquals("alice", config.username)
        assertEquals("s3cret", config.password)
        assertEquals("127.0.0.1", config.host)
        assertEquals(7890, config.port)
    }

    @Test
    fun `a port that is not on the chip list is still accepted`() {
        // 48: the chips are shortcuts, not the allowed set — 12345 must resolve like 7890 does.
        val config = requireNotNull(resolve(port = "12345").config)
        assertEquals(12345, config.port)
    }

    @Test
    fun `loopback and private ranges stay bypassed whatever the user typed`() {
        val resolved = resolve(bypass = "example.com")
        assertTrue(resolved.bypass.contains("example.com"))
        for (entry in ProxySettingsSynchronizer.MANDATORY_BYPASS) {
            assertTrue("missing mandatory bypass $entry", resolved.bypass.contains(entry))
        }
    }

    @Test
    fun `a user who deliberately empties the list still cannot route localhost through the proxy`() {
        val resolved = resolve(bypass = "")
        assertTrue(resolved.bypass.contains("127.0.0.1"))
        assertTrue(resolved.bypass.contains("localhost"))
        assertTrue(resolved.bypass.contains("::1"))
    }

    @Test
    fun `bypass entries are split on every separator a user might type`() {
        val resolved = resolve(
            bypass = "a.example.com, b.example.com\nc.example.com; d.example.com e.example.com",
        )
        for (host in listOf("a.example.com", "b.example.com", "c.example.com", "d.example.com", "e.example.com")) {
            assertTrue("missing $host", resolved.bypass.contains(host))
        }
    }

    @Test
    fun `mergeBypass drops blanks and duplicates`() {
        val merged = ProxySettingsSynchronizer.mergeBypass("\n\n localhost ,, , ")
        assertEquals(merged.distinct(), merged)
        assertEquals(1, merged.count { it == "localhost" })
    }
}
