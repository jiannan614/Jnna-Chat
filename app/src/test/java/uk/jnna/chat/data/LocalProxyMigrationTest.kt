package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 48: 两个本地代理合并为一套.
 *
 * The migration is where data can be lost, so it is asserted rather than trusted: a legacy endpoint
 * is carried over when the settings copy is empty, the settings copy wins when it is complete, and a
 * legacy value that cannot work is not copied into a place the user would think was configured.
 */
class LocalProxyMigrationTest {

    private val legacy = LocalProxyConfig(
        kind = LocalProxyKind.SOCKS5,
        host = "192.168.1.30",
        port = 1080,
        username = "alice",
        password = "s3cret",
    )

    @Test
    fun `an empty settings copy inherits the routing page endpoint`() {
        val moved = LocalProxyMigration.plan(legacy, currentHost = "", currentPort = "")
        assertEquals("192.168.1.30", moved?.host)
        assertEquals(1080, moved?.port)
        assertEquals("socks", moved?.kind)
        assertEquals("alice", moved?.username)
        assertEquals("s3cret", moved?.password)
    }

    @Test
    fun `a half filled settings copy still receives the legacy endpoint`() {
        // Host typed, port not: filling only the port would have produced an address the user never
        // entered, so the whole legacy endpoint comes across.
        val moved = LocalProxyMigration.plan(legacy, currentHost = "127.0.0.1", currentPort = "")
        assertEquals("192.168.1.30", moved?.host)
    }

    @Test
    fun `the network page wins when it is already configured`() {
        assertNull(LocalProxyMigration.plan(legacy, currentHost = "10.0.0.9", currentPort = "7890"))
    }

    @Test
    fun `nothing is moved when the legacy endpoint cannot work`() {
        val broken = legacy.copy(port = 0)
        assertNull(LocalProxyMigration.plan(broken, currentHost = "", currentPort = ""))
        assertNull(LocalProxyMigration.plan(null, currentHost = "", currentPort = ""))
    }

    @Test
    fun `http keeps its kind word`() {
        val moved = LocalProxyMigration.plan(
            legacy.copy(kind = LocalProxyKind.HTTP),
            currentHost = "",
            currentPort = "",
        )
        assertEquals("http", moved?.kind)
    }
}
