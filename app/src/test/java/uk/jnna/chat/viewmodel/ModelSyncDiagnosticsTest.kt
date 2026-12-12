package uk.jnna.chat.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** §二: the copyable failure text must never carry a credential. */
class ModelSyncDiagnosticsTest {

    @Test
    fun `没有失败时不产生诊断文本`() {
        assertNull(modelSyncDiagnosticsText(emptyList()))
    }

    @Test
    fun `诊断文本包含厂商与原因且不含 key`() {
        val text = modelSyncDiagnosticsText(
            listOf(
                ProviderModelSyncFailure(
                    providerName = "Claude",
                    reason = "HTTP 401：密钥无效或已过期",
                ),
            )
        )
        requireNotNull(text)
        assertTrue(text.contains("provider=Claude"))
        assertTrue(text.contains("HTTP 401"))
        assertTrue(text.contains("apiKey=(not included)"))
        // 任何形似凭据的内容都不允许出现
        assertFalse(text.contains("sk-"))
        assertFalse(text.contains("Bearer"))
        assertFalse(text.lowercase().contains("authorization"))
    }

    @Test
    fun `状态码仍在诊断里_界面句子里没有`() {
        val text = modelSyncDiagnosticsText(
            listOf(
                ProviderModelSyncFailure(
                    providerName = "Claude",
                    reason = "密钥没有通过校验。",
                    statusCode = 401,
                ),
            )
        )
        requireNotNull(text)
        // 49：人看到的是句子，支持需要的是状态码，两者分开保存。
        assertTrue(text.contains("status=401"))
        assertFalse(text.contains("HTTP"))
    }

    @Test
    fun `多条失败逐行列出`() {
        val text = modelSyncDiagnosticsText(
            listOf(
                ProviderModelSyncFailure("Gemini", "超时"),
                ProviderModelSyncFailure("Grok", "响应无法解析"),
            )
        )
        requireNotNull(text)
        assertTrue(text.lines().any { it.startsWith("provider=Gemini ") })
        assertTrue(text.lines().any { it.startsWith("provider=Grok ") })
    }
}
