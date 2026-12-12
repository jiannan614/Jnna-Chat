package uk.jnna.chat.tunnel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * The SOCKS self-test that turns "SOCKS server general failure" into a reply code (43, §一).
 *
 * Framing is asserted byte for byte, and the reply path is exercised against a stub SOCKS server so a
 * regression in the parser shows up here instead of on a phone with no way to see what happened.
 */
class TunnelProbeTest {

    private val host = "api.deepseek.com"

    @Test
    fun `the request is a greeting plus a CONNECT for the name, never a resolved address`() {
        val bytes = TunnelProbe.encodeConnectRequest(host, 443)
        assertEquals(0x05, bytes[0].toInt())
        assertEquals(0x01, bytes[1].toInt())
        assertEquals(0x00, bytes[2].toInt())
        assertEquals(0x05, bytes[3].toInt())
        assertEquals(0x01, bytes[4].toInt())
        assertEquals(0x00, bytes[5].toInt())
        // 0x03 = domain name: the exit resolves it, which is the behaviour being verified.
        assertEquals(0x03, bytes[6].toInt())
        assertEquals(host.length, bytes[7].toInt())
        assertEquals(host, String(bytes.copyOfRange(8, 8 + host.length)))
        assertEquals(0x01, bytes[8 + host.length].toInt())
        assertEquals(0xBB.toByte(), bytes[9 + host.length])
        assertEquals(10 + host.length, bytes.size)
    }

    @Test
    fun `reply codes map to sentences a user can act on`() {
        assertTrue(TunnelProbe.describeReply(0x01).contains("节点拨号失败"))
        assertTrue(TunnelProbe.describeReply(0x04).contains("不可达"))
        assertTrue(TunnelProbe.describeReply(0x05).contains("拒绝"))
        assertTrue(TunnelProbe.describeReply(0x7F).contains("未知"))
    }

    @Test
    fun `a successful reply is reported as reachable`() {
        val outcome = probeAgainstStub { socket ->
            val request = readExactly(socket.getInputStream(), 10 + host.length)
            assertArrayEquals(TunnelProbe.encodeConnectRequest(host, 443), request)
            socket.getOutputStream().write(byteArrayOf(0x05, 0x00))
            socket.getOutputStream().write(
                byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0),
            )
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is TunnelProbe.Outcome.Reachable)
    }

    @Test
    fun `a failure reply is reported with its code`() {
        val outcome = probeAgainstStub { socket ->
            readExactly(socket.getInputStream(), 10 + host.length)
            socket.getOutputStream().write(byteArrayOf(0x05, 0x00))
            socket.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is TunnelProbe.Outcome.SocksReply)
        assertEquals(0x01, (outcome as TunnelProbe.Outcome.SocksReply).code)
    }

    @Test
    fun `a port nobody listens on is reported as no listener`() {
        val port = ServerSocket(0).use { it.localPort }
        val outcome = TunnelProbe.run(localPort = port, timeoutMillis = 1_000)
        assertFalse(outcome is TunnelProbe.Outcome.Reachable)
        assertTrue(outcome is TunnelProbe.Outcome.ListenerUnavailable)
    }

    private fun probeAgainstStub(handler: (Socket) -> Unit): TunnelProbe.Outcome {
        val server = ServerSocket(0)
        try {
            thread(isDaemon = true) { runCatching { server.accept().use(handler) } }
            return TunnelProbe.run(localPort = server.localPort, timeoutMillis = 3_000)
        } finally {
            runCatching { server.close() }
        }
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n <= 0) break
            read += n
        }
        return buffer.copyOf(read)
    }
}
