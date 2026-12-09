package uk.jnna.chat.api.anthropic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Endpoint, header and pagination construction for the native Messages protocol. */
class AnthropicWireTest {

    @Test
    fun `a bare host gets the versioned path with the unversioned one as fallback`() {
        assertEquals(
            listOf(
                "https://api.anthropic.com/v1/messages",
                "https://api.anthropic.com/messages",
            ),
            anthropicEndpointCandidates("https://api.anthropic.com/", "messages"),
        )
    }

    @Test
    fun `a versioned base only gets the path`() {
        assertEquals(
            listOf("https://api.anthropic.com/v1/messages"),
            anthropicEndpointCandidates("https://api.anthropic.com/v1", "messages"),
        )
        assertEquals(
            listOf("https://api.xiaomimimo.com/anthropic/v1/messages"),
            anthropicEndpointCandidates("https://api.xiaomimimo.com/anthropic/v1", "messages"),
        )
    }

    @Test
    fun `a full endpoint is used verbatim`() {
        assertEquals(
            listOf("https://api.xiaomimimo.com/anthropic/v1/messages"),
            anthropicEndpointCandidates("https://api.xiaomimimo.com/anthropic/v1/messages", "messages"),
        )
    }

    @Test
    fun `a blank base URL yields no candidate instead of a relative endpoint`() {
        assertTrue(anthropicEndpointCandidates("   ", "messages").isEmpty())
    }

    @Test
    fun `request headers carry the key, the version and the extended-cache beta only for 1h`() {
        val oneHour = anthropicRequestHeaders("sk-test", "1h")
        assertEquals("sk-test", oneHour["x-api-key"])
        assertEquals(ANTHROPIC_VERSION, oneHour["anthropic-version"])
        assertEquals(ANTHROPIC_EXTENDED_CACHE_BETA, oneHour["anthropic-beta"])
        assertEquals("application/json", oneHour["Content-Type"])

        val fiveMinutes = anthropicRequestHeaders("sk-test", "5m")
        assertFalse(fiveMinutes.containsKey("anthropic-beta"))

        val blank = anthropicRequestHeaders("", "5m")
        assertFalse("a blank key must not produce an empty x-api-key header", blank.containsKey("x-api-key"))
    }

    @Test
    fun `model pagination uses after_id`() {
        assertEquals(
            "https://api.anthropic.com/v1/models?after_id=claude-opus-5-5",
            nextAnthropicModelPageUrl("https://api.anthropic.com/v1/models", "claude-opus-5-5"),
        )
    }
}
