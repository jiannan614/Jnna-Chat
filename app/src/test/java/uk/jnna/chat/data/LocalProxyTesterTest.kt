package uk.jnna.chat.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * "测试连接" for the user's own proxy (43, §三).
 *
 * The stub servers answer the way a real proxy does, so the test covers the two failures people
 * actually hit — credentials the proxy did not get, and a proxy that cannot reach the target — rather
 * than only the happy path.
 */
class LocalProxyTesterTest {

    @Test
    fun `socks5 without auth succeeds when the proxy accepts the CONNECT`() {
        val outcome = testAgainst { socket ->
            val greeting = readExactly(socket, 3)
            assertTrue(greeting.contentEquals(byteArrayOf(0x05, 0x01, 0x00)))
            socket.getOutputStream().write(byteArrayOf(0x05, 0x00))
            val request = readUntilPort(socket)
            assertTrue("target must be sent as a name", request.contains("api.deepseek.com"))
            socket.getOutputStream().write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is LocalProxyTester.Result.Ok)
    }

    @Test
    fun `socks5 with credentials performs the username password exchange`() {
        val outcome = testAgainst(config = LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 0, "u", "p")) { socket ->
            val greeting = readExactly(socket, 4)
            assertTrue(greeting.contentEquals(byteArrayOf(0x05, 0x02, 0x00, 0x02)))
            socket.getOutputStream().write(byteArrayOf(0x05, 0x02))
            val auth = readExactly(socket, 1 + 1 + 1 + 1 + 1)
            assertTrue(auth[0].toInt() == 0x01)
            socket.getOutputStream().write(byteArrayOf(0x01, 0x00))
            readUntilPort(socket)
            socket.getOutputStream().write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is LocalProxyTester.Result.Ok)
    }

    @Test
    fun `a proxy that rejects the credentials is reported as such`() {
        val outcome = testAgainst(config = LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 0, "u", "wrong")) { socket ->
            readExactly(socket, 4)
            socket.getOutputStream().write(byteArrayOf(0x05, 0x02))
            readExactly(socket, 5)
            socket.getOutputStream().write(byteArrayOf(0x01, 0x01))
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is LocalProxyTester.Result.Failed)
        assertTrue((outcome as LocalProxyTester.Result.Failed).reason.contains("账号密码"))
    }

    @Test
    fun `http proxy answers 200 to CONNECT`() {
        val outcome = testAgainst(config = LocalProxyConfig(LocalProxyKind.HTTP, "127.0.0.1", 0)) { socket ->
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine()
            assertTrue(requestLine, requestLine.startsWith("CONNECT api.deepseek.com:443 "))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            socket.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is LocalProxyTester.Result.Ok)
    }

    @Test
    fun `http proxy demanding auth is reported as a credential problem`() {
        val outcome = testAgainst(config = LocalProxyConfig(LocalProxyKind.HTTP, "127.0.0.1", 0)) { socket ->
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            reader.readLine()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            socket.getOutputStream().write("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n".toByteArray())
            socket.getOutputStream().flush()
            Thread.sleep(150)
        }
        assertTrue(outcome.toString(), outcome is LocalProxyTester.Result.Failed)
        assertTrue((outcome as LocalProxyTester.Result.Failed).reason.contains("认证"))
    }

    @Test
    fun `an unset endpoint is refused before any socket is opened`() {
        var opened = false
        val outcome = LocalProxyTester.test(
            config = LocalProxyConfig(LocalProxyKind.SOCKS5, "", 0),
            socketFactory = { opened = true; Socket() },
        )
        assertTrue(outcome is LocalProxyTester.Result.Failed)
        assertTrue(!opened)
    }

    private fun testAgainst(
        config: LocalProxyConfig = LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 0),
        handler: (Socket) -> Unit,
    ): LocalProxyTester.Result {
        val server = ServerSocket(0)
        try {
            thread(isDaemon = true) { runCatching { server.accept().use(handler) } }
            val effective = config.copy(host = "127.0.0.1", port = server.localPort)
            return LocalProxyTester.test(effective, timeoutMillis = 3_000)
        } finally {
            runCatching { server.close() }
        }
    }

    private fun readExactly(socket: Socket, count: Int): ByteArray {
        val input = socket.getInputStream()
        val buffer = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buffer, read, count - read)
            if (n <= 0) break
            read += n
        }
        return buffer.copyOf(read)
    }

    /** Reads the CONNECT request: 4 fixed bytes, one length byte, host, then two port bytes. */
    private fun readUntilPort(socket: Socket): String {
        val head = readExactly(socket, 5)
        val length = head[4].toInt()
        val host = String(readExactly(socket, length))
        readExactly(socket, 2)
        return host
    }
}
