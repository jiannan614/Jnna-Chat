package uk.jnna.chat.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.HttpClient

/**
 * Tthe proxy decision table.
 *
 * Every case here is one the engine cannot defend against on its own: a proxy that is half
 * configured must go direct rather than make every request look like a dead network, and the
 * loopback/private ranges must stay bypassed no matter what the user typed (design decision).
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
        assertNull(resolve(enabled = false))
    }

    @Test
    fun `a blank host or an illegal port means direct, not a broken network`() {
        assertNull(resolve(host = "   "))
        assertNull(resolve(port = ""))
        assertNull(resolve(port = "not-a-number"))
        assertNull(resolve(port = "0"))
        assertNull(resolve(port = "65536"))
        assertNull(resolve(port = "-1"))
    }

    @Test
    fun `http and socks are told apart by the stored type word`() {
        assertEquals(HttpClient.ProxyType.HTTP, resolve(type = "http")?.type)
        assertEquals(HttpClient.ProxyType.SOCKS, resolve(type = "socks")?.type)
        assertEquals(HttpClient.ProxyType.SOCKS, resolve(type = "SOCKS5")?.type)
        // Anything unrecognised falls back to HTTP rather than silently disabling the proxy.
        assertEquals(HttpClient.ProxyType.HTTP, resolve(type = "weird")?.type)
    }

    @Test
    fun `credentials are carried and trimmed`() {
        val config = requireNotNull(resolve(username = "  alice  ", password = "s3cret"))
        assertEquals("alice", config.username)
        assertEquals("s3cret", config.password)
        assertEquals("127.0.0.1", config.host)
        assertEquals(7890, config.port)
    }

    @Test
    fun `loopback and private ranges stay bypassed whatever the user typed`() {
        val config = requireNotNull(resolve(bypass = "example.com"))
        assertTrue(config.bypass.contains("example.com"))
        for (entry in ProxySettingsSynchronizer.MANDATORY_BYPASS) {
            assertTrue("missing mandatory bypass $entry", config.bypass.contains(entry))
        }
    }

    @Test
    fun `a user who deliberately empties the list still cannot route localhost through the proxy`() {
        val config = requireNotNull(resolve(bypass = ""))
        assertTrue(config.bypass.contains("127.0.0.1"))
        assertTrue(config.bypass.contains("localhost"))
        assertTrue(config.bypass.contains("::1"))
    }

    @Test
    fun `bypass entries are split on every separator a user might type`() {
        val config = requireNotNull(
            resolve(bypass = "a.example.com, b.example.com\nc.example.com; d.example.com e.example.com"),
        )
        for (host in listOf("a.example.com", "b.example.com", "c.example.com", "d.example.com", "e.example.com")) {
            assertTrue("missing $host", config.bypass.contains(host))
        }
    }

    @Test
    fun `mergeBypass drops blanks and duplicates`() {
        val merged = ProxySettingsSynchronizer.mergeBypass("\n\n localhost ,, , ")
        assertEquals(merged.distinct(), merged)
        assertEquals(1, merged.count { it == "localhost" })
    }
}
