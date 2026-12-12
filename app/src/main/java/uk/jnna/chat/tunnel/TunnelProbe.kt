package uk.jnna.chat.tunnel

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * "测试隧道": one SOCKS5 CONNECT through the local port the engine opened (2026-12-11, 43).
 *
 * The engine's own log says why a dial failed, but only after the user happens to try a provider.
 * This probe asks the same question directly — can this listener reach a public vendor host right
 * now — and reports the SOCKS reply code, which is the difference between "the node is down"
 * (reply 4/5/6), "the engine cannot dial at all" (reply 1, the `general failure` every provider
 * showed) and "the local listener is not there" (no connection at all).
 *
 * The protocol is implemented here rather than delegated to OkHttp on purpose: OkHttp collapses every
 * SOCKS reply into one IOException, and the reply code is the whole diagnostic value.
 */
object TunnelProbe {

    const val DEFAULT_HOST = "api.deepseek.com"
    const val DEFAULT_PORT = 443

    sealed class Outcome {
        data class Reachable(val host: String, val port: Int, val elapsedMs: Long) : Outcome()
        data class SocksReply(val code: Int, val description: String) : Outcome()
        data class ListenerUnavailable(val reason: String) : Outcome()
    }

    /** `05 01 00` (version 5, one method, no auth) followed by CONNECT for [host]:[port]. */
    fun encodeConnectRequest(host: String, port: Int): ByteArray {
        val name = host.encodeToByteArray()
        require(name.isNotEmpty() && name.size <= 255) { "host name must be 1..255 bytes" }
        val request = ByteArray(10 + name.size)
        // Greeting: version 5, one method, "no authentication required".
        request[0] = 0x05
        request[1] = 0x01
        request[2] = 0x00
        // Request: version 5, CONNECT, reserved, address type = domain (DNS happens at the exit).
        request[3] = 0x05
        request[4] = 0x01
        request[5] = 0x00
        request[6] = 0x03
        request[7] = name.size.toByte()
        name.copyInto(request, 8)
        val portIndex = 8 + name.size
        request[portIndex] = ((port shr 8) and 0xFF).toByte()
        request[portIndex + 1] = (port and 0xFF).toByte()
        return request
    }

    /** The reply codes from RFC 1928 §6, in words the UI can show. */
    fun describeReply(code: Int): String = when (code) {
        0x00 -> "成功"
        0x01 -> "隧道已启动，但节点拨号失败（引擎内部错误）"
        0x02 -> "节点拒绝了该连接（策略不允许）"
        0x03 -> "网络不可达，请检查当前网络"
        0x04 -> "目标主机不可达，节点出口可能不通"
        0x05 -> "连接被拒绝，目标或节点拒绝了该端口"
        0x06 -> "TTL 过期，链路不稳定"
        0x07 -> "命令不支持"
        0x08 -> "地址类型不支持"
        else -> "未知错误（SOCKS 回复码 $code）"
    }

    /**
     * Runs the probe. [socketFactory] is injectable so the framing can be tested without a device.
     */
    fun run(
        localPort: Int,
        host: String = DEFAULT_HOST,
        port: Int = DEFAULT_PORT,
        timeoutMillis: Int = 8_000,
        socketFactory: () -> Socket = { Socket() },
    ): Outcome {
        val started = System.currentTimeMillis()
        val socket = socketFactory()
        try {
            socket.soTimeout = timeoutMillis
            socket.connect(InetSocketAddress("127.0.0.1", localPort), timeoutMillis)
            val output = socket.getOutputStream()
            output.write(encodeConnectRequest(host, port))
            output.flush()

            val input = socket.getInputStream()
            val methodReply = ByteArray(2)
            if (!readFully(input, methodReply)) {
                return Outcome.SocksReply(0x01, describeReply(0x01))
            }
            if (methodReply[0].toInt() != 0x05) {
                return Outcome.ListenerUnavailable("本地端口不是 SOCKS5 服务")
            }
            if (methodReply[1].toInt() != 0x00) {
                return Outcome.ListenerUnavailable("本地端口要求认证，无法自检")
            }
            val head = ByteArray(4)
            if (!readFully(input, head)) {
                return Outcome.SocksReply(0x01, describeReply(0x01))
            }
            val code = head[1].toInt() and 0xFF
            if (code != 0x00) return Outcome.SocksReply(code, describeReply(code))
            skipBoundAddress(input, head[3].toInt() and 0xFF)
            return Outcome.Reachable(host, port, System.currentTimeMillis() - started)
        } catch (failure: IOException) {
            return Outcome.ListenerUnavailable(failure.localizedMessage ?: "本地端口连不上")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val count = input.read(buffer, read, buffer.size - read)
            if (count <= 0) return false
            read += count
        }
        return true
    }

    private fun skipBoundAddress(input: java.io.InputStream, addressType: Int) {
        val length = when (addressType) {
            0x01 -> 4
            0x04 -> 16
            0x03 -> input.read().coerceAtLeast(0)
            else -> 0
        }
        runCatching { readFully(input, ByteArray(length + 2)) }
    }
}
