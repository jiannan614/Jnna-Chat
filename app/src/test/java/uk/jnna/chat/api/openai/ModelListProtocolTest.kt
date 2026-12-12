package uk.jnna.chat.api.openai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** §二: the model list is requested with the vendor's own protocol, not one shape for everyone. */
class ModelListProtocolTest {

    @Test
    fun `本机 Ollama 走 api-tags`() {
        assertEquals(
            "http://127.0.0.1:11434/api/tags",
            OllamaModelTags.tagsUrl("http://127.0.0.1:11434/v1"),
        )
        assertEquals(
            "http://localhost:11434/api/tags",
            OllamaModelTags.tagsUrl("http://localhost:11434/v1"),
        )
    }

    @Test
    fun `其他厂商仍走 models`() {
        assertNull(OllamaModelTags.tagsUrl("https://api.deepseek.com/v1"))
        assertNull(OllamaModelTags.tagsUrl("https://api.openai.com/v1"))
        // 远端服务器不自称 Ollama：端口不同就不猜 /api/tags
        assertNull(OllamaModelTags.tagsUrl("http://192.168.1.9:11434/v1"))
        assertNull(OllamaModelTags.tagsUrl("http://127.0.0.1:8000/v1"))
    }
}
