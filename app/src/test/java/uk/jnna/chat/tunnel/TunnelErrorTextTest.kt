package uk.jnna.chat.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §四: the engine's English must not reach the user, and every class must name a different next step.
 *
 * The last case matters as much as the others: a message this table does not know must pass through
 * unchanged rather than being replaced by a vague "something went wrong".
 */
class TunnelErrorTextTest {

    @Test
    fun `socks general failure becomes an actionable sentence`() {
        val text = TunnelErrorText.classify("SOCKS server general failure")
        assertTrue(text != null && text.contains("节点拨号不通"))
        assertTrue(text!!.contains("改回直连"))
        assertTrue(text.contains("复制诊断信息"))
    }

    @Test
    fun `the classes are told apart`() {
        assertTrue(TunnelErrorText.classify("Connection refused")!!.contains("连接被拒绝"))
        assertTrue(TunnelErrorText.classify("connect timed out")!!.contains("超时"))
        assertTrue(TunnelErrorText.classify("Network is unreachable")!!.contains("网络不可达"))
        assertTrue(TunnelErrorText.classify("Unable to resolve host")!!.contains("域名解析失败"))
        assertTrue(TunnelErrorText.classify("java.security.cert.CertificateException: bad")!!.contains("证书"))
        assertTrue(TunnelErrorText.classify("TLS handshake failed")!!.contains("握手"))
        assertTrue(TunnelErrorText.classify("operation not permitted")!!.contains("系统不允许"))
    }

    @Test
    fun `an unknown message is left alone`() {
        assertNull(TunnelErrorText.classify("HTTP 418 teapot"))
        assertEquals("HTTP 418 teapot", TunnelErrorText.describe("HTTP 418 teapot"))
        assertEquals("", TunnelErrorText.describe(null))
    }
}
