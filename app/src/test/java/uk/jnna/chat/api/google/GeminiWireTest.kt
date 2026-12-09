package uk.jnna.chat.api.google

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Endpoint construction, headers and model-list parsing for the native protocol. */
class GeminiWireTest {

    @Test
    fun `a bare host gets the documented version and a v1 fallback`() {
        val candidates = geminiStreamEndpointCandidates(
            "https://generativelanguage.googleapis.com",
            "gemini-3-flash",
        )
        assertEquals(
            listOf(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-3-flash" +
                    ":streamGenerateContent?alt=sse",
                "https://generativelanguage.googleapis.com/v1/models/gemini-3-flash" +
                    ":streamGenerateContent?alt=sse",
            ),
            candidates,
        )
    }

    @Test
    fun `a versioned base only gains the model path`() {
        assertEquals(
            listOf("https://host/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse"),
            geminiStreamEndpointCandidates("https://host/v1beta/", "gemini-2.5-flash"),
        )
    }

    @Test
    fun `a pasted full endpoint is reused as written`() {
        val url = "https://host/v1beta/models/gemini-3-pro:streamGenerateContent"
        assertEquals(
            listOf("https://host/v1beta/models/gemini-3-pro:streamGenerateContent?alt=sse"),
            geminiStreamEndpointCandidates(url, "gemini-3-pro"),
        )
    }

    @Test
    fun `a pasted single-model path and a models prefix in the id both resolve`() {
        assertEquals(
            listOf("https://host/v1beta/models/gemini-3-pro:streamGenerateContent?alt=sse"),
            geminiStreamEndpointCandidates("https://host/v1beta/models/gemini-3-pro", "gemini-3-pro"),
        )
        assertEquals(
            listOf("https://host/v1beta/models/gemini-3-pro:streamGenerateContent?alt=sse"),
            geminiStreamEndpointCandidates("https://host/v1beta/models", "models/gemini-3-pro"),
        )
    }

    @Test
    fun `a pasted key query parameter never reaches the request`() {
        val candidates = geminiStreamEndpointCandidates(
            "https://host/v1beta?key=secret",
            "gemini-3-flash",
        )
        assertTrue(candidates.single().startsWith("https://host/v1beta/models/gemini-3-flash"))
        assertTrue(candidates.none { it.contains("secret") })
    }

    @Test
    fun `a blank base url or model yields no candidate`() {
        assertTrue(geminiStreamEndpointCandidates("  ", "gemini-3-flash").isEmpty())
        assertTrue(geminiStreamEndpointCandidates("https://host", " ").isEmpty())
    }

    @Test
    fun `the key travels in a header`() {
        val headers = geminiRequestHeaders("AIza-test")
        assertEquals("AIza-test", headers["x-goog-api-key"])
        assertEquals("text/event-stream", headers["Accept"])
        assertNull(geminiRequestHeaders("")["x-goog-api-key"])
        assertNull(geminiModelListHeaders("")["x-goog-api-key"])
    }

    @Test
    fun `the model list endpoint is derived from every pasted shape`() {
        assertEquals(
            listOf("https://host/v1beta/models"),
            geminiModelListEndpointCandidates("https://host/v1beta"),
        )
        assertEquals(
            listOf("https://host/v1beta/models"),
            geminiModelListEndpointCandidates(
                "https://host/v1beta/models/gemini-3-pro:streamGenerateContent",
            ),
        )
        assertEquals(
            listOf("https://host/v1beta/models", "https://host/v1/models"),
            geminiModelListEndpointCandidates("https://host"),
        )
    }

    @Test
    fun `the model page strips the models prefix and drops non-chat models`() {
        val page = parseGeminiModelPage(
            """
            {"models":[
              {"name":"models/gemini-3-flash","supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-2.5-flash"}
            ],"nextPageToken":"page-2"}
            """.trimIndent(),
        )
        assertEquals(listOf("gemini-3-flash", "gemini-2.5-flash"), page.ids)
        assertEquals("page-2", page.nextPageToken)
    }

    @Test
    fun `a snake_case model page is accepted and a broken one is empty`() {
        val page = parseGeminiModelPage(
            """{"models":[{"name":"models/gemini-3-pro","supported_generation_methods":["generateContent"]}],"next_page_token":"p"}""",
        )
        assertEquals(listOf("gemini-3-pro"), page.ids)
        assertEquals("p", page.nextPageToken)
        assertTrue(parseGeminiModelPage("[]").ids.isEmpty())
    }

    @Test
    fun `the thinking form follows the documented model family`() {
        assertEquals(GeminiThinkingForm.BUDGET, geminiThinkingForm("gemini-2.5-flash"))
        assertEquals(GeminiThinkingForm.BUDGET, geminiThinkingForm("gemini-1.5-pro"))
        assertEquals(GeminiThinkingForm.LEVEL, geminiThinkingForm("gemini-3-pro-preview"))
        assertEquals(GeminiThinkingForm.LEVEL, geminiThinkingForm("gemini-3.8-flash"))
        assertEquals(GeminiThinkingForm.LEVEL, geminiThinkingForm("models/gemini-4-carbon"))
    }

    @Test
    fun `the next page url carries the page token`() {
        assertEquals(
            "https://host/v1beta/models?pageToken=abc",
            nextGeminiModelPageUrl("https://host/v1beta/models", "abc"),
        )
    }

    @Test
    fun `an exhausted quota is told apart from a rate limit`() {
        val quota = """{"error":{"code":429,"message":"You exceeded your current quota, please """ +
            """check your plan and billing details.","status":"RESOURCE_EXHAUSTED"}}"""
        // The per-minute limit uses the same status and code; only the wording differs, and only the
        // quota one is worth giving up on immediately.
        val rateLimit = """{"error":{"code":429,"message":"Resource has been exhausted (e.g. """ +
            """check quota).","status":"RESOURCE_EXHAUSTED"}}"""

        assertTrue(isExhaustedGeminiQuota(429, quota))
        assertTrue(!isExhaustedGeminiQuota(429, rateLimit))
        // Neither a different status nor a missing body may be read as an exhausted quota.
        assertTrue(!isExhaustedGeminiQuota(503, quota))
        assertTrue(!isExhaustedGeminiQuota(429, null))
    }
}
