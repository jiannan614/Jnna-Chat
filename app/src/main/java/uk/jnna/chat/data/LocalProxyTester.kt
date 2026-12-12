package uk.jnna.chat.data

import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64

/**
 * "测试连接" for the user's own proxy (2026-12-11, §三).
 *
 * A TCP connect to the proxy port proves almost nothing: the failure people actually hit is that the
 * proxy is up but cannot reach the target, or wants credentials it did not get. So the test performs
 * the same handshake a provider request would — CONNECT `api.deepseek.com:443` — through the proxy,
 * and reports the step that failed.
 *
 * The destination is sent as a **name**, never pre-resolved: that is exactly the behaviour being
 * verified (the proxy resolves, this device does not), and a proxy that cannot resolve will fail here
 * rather than inside a chat request.
 */
object LocalProxyTester {

    const val PROBE_HOST = "api.deepseek.com"
    const val PROBE_PORT = 443

    sealed class Result {
        data class Ok(val elapsedMs: Long) : Result()
        data class Failed(val reason: String) : Result()
    }

    fun test(
        config: LocalProxyConfig,
        host: String = PROBE_HOST,
        port: Int = PROBE_PORT,
        timeoutMillis: Int = 6_000,
        socketFactory: () -> Socket = { Socket() },
    ): Result {
        if (!config.isUsable) return Result.Failed("代理地址或端口还没填好")
        val started = System.currentTimeMillis()
        val socket = socketFactory()
        return try {
            socket.soTimeout = timeoutMillis
            socket.connect(InetSocketAddress(config.host, config.port), timeoutMillis)
            val failure = when (config.kind) {
                LocalProxyKind.SOCKS5 -> socks5Handshake(socket, config, host, port)
                LocalProxyKind.HTTP -> httpConnectHandshake(socket, config, host, port)
            }
            if (failure != null) Result.Failed(failure) else Result.Ok(System.currentTimeMillis() - started)
        } catch (error: IOException) {
            Result.Failed(error.localizedMessage ?: "连不上代理端口")
        } finally {
            runCatching { socket.close() }
        }
    }

    /** RFC 1928 + RFC 1929. Returns null on success, or the step that failed. */
    internal fun socks5Handshake(socket: Socket, config: LocalProxyConfig, host: String, port: Int): String? {
        val output = socket.getOutputStream()
        val input = socket.getInputStream()
        val wantsAuth = config.username.isNotBlank()
        output.write(if (wantsAuth) byteArrayOf(0x05, 0x02, 0x00, 0x02) else byteArrayOf(0x05, 0x01, 0x00))
        output.flush()
        val choice = ByteArray(2)
        if (!readFully(input, choice)) return "代理没有响应"
        if (choice[0].toInt() != 0x05) return "这个端口不是 SOCKS5 代理"
        when (choice[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                if (!wantsAuth) return "代理要求账号密码，但这里没有填"
                val user = config.username.encodeToByteArray()
                val pass = config.password.encodeToByteArray()
                val auth = ByteArray(3 + user.size + pass.size)
                auth[0] = 0x01
                auth[1] = user.size.toByte()
                user.copyInto(auth, 2)
                auth[2 + user.size] = pass.size.toByte()
                pass.copyInto(auth, 3 + user.size)
                output.write(auth)
                output.flush()
                val authReply = ByteArray(2)
                if (!readFully(input, authReply)) return "代理没有回应认证"
                if ((authReply[1].toInt() and 0xFF) != 0x00) return "代理拒绝了账号密码"
            }
            else -> return "代理不接受免密连接，也不接受账号密码"
        }
        val name = host.encodeToByteArray()
        // A standalone CONNECT (the greeting has already been answered), so VER/CMD/RSV/ATYP/LEN
        // start at offset 0 rather than after the greeting block.
        val request = ByteArray(7 + name.size)
        request[0] = 0x05
        request[1] = 0x01
        request[2] = 0x00
        request[3] = 0x03
        request[4] = name.size.toByte()
        name.copyInto(request, 5)
        val portIndex = 5 + name.size
        request[portIndex] = ((port shr 8) and 0xFF).toByte()
        request[portIndex + 1] = (port and 0xFF).toByte()
        output.write(request)
        output.flush()
        val head = ByteArray(4)
        if (!readFully(input, head)) return "代理在连接目标时断开"
        val code = head[1].toInt() and 0xFF
        if (code != 0x00) {
            return "代理无法连到 $host:$port（SOCKS 回复码 $code，" +
                uk.jnna.chat.tunnel.TunnelProbe.describeReply(code) + "）"
        }
        return null
    }

    /** `CONNECT host:port` with an optional `Proxy-Authorization`, then a 2xx status line. */
    internal fun httpConnectHandshake(socket: Socket, config: LocalProxyConfig, host: String, port: Int): String? {
        val output = socket.getOutputStream()
        val input = socket.getInputStream()
        val target = "$host:$port"
        val request = buildString {
            append("CONNECT $target HTTP/1.1\r\n")
            append("Host: $target\r\n")
            if (config.username.isNotBlank()) {
                val token = Base64.getEncoder()
                    .encodeToString("${config.username}:${config.password}".toByteArray())
                append("Proxy-Authorization: Basic $token\r\n")
            }
            append("\r\n")
        }
        output.write(request.toByteArray())
        output.flush()
        val statusLine = readLine(input) ?: return "代理没有返回状态行"
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: return "代理返回了无法识别的响应"
        return when {
            code in 200..299 -> null
            code == 407 -> "代理要求认证，账号密码不对或没填"
            code == 403 -> "代理拒绝访问 $target"
            code == 502 || code == 504 -> "代理连不到 $target"
            else -> "代理返回 HTTP $code"
        }
    }

    private fun readLine(input: InputStream): String? {
        val buffer = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0) return buffer.toString().ifEmpty { null }
            if (byte == '\n'.code) return buffer.toString().trimEnd('\r')
            if (buffer.length > 512) return buffer.toString()
            buffer.append(byte.toChar())
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val count = input.read(buffer, read, buffer.size - read)
            if (count <= 0) return false
            read += count
        }
        return true
    }
}
