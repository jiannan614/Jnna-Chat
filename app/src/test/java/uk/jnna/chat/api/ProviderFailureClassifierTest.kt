package uk.jnna.chat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 49: status code → cause → action, and the raw values kept only where they belong.
 *
 * The cases below are the ones a user actually meets. Two of them are the reason this table exists:
 * `402` used to read as a generic network failure (some providers bill with it), and every `429` was
 * reported as "too many requests" even when the account's quota was gone — advice that sends people to
 * wait for something that will never come back on its own.
 */
class ProviderFailureClassifierTest {

    @Test
    fun `the status codes name a cause`() {
        assertEquals(ProviderFailureKind.AUTH, ProviderFailureClassifier.classify(401, null))
        assertEquals(ProviderFailureKind.FORBIDDEN, ProviderFailureClassifier.classify(403, null))
        assertEquals(ProviderFailureKind.PAYMENT, ProviderFailureClassifier.classify(402, null))
        assertEquals(ProviderFailureKind.MODEL_MISSING, ProviderFailureClassifier.classify(404, null))
        assertEquals(ProviderFailureKind.BAD_REQUEST, ProviderFailureClassifier.classify(400, null))
        assertEquals(ProviderFailureKind.TIMEOUT, ProviderFailureClassifier.classify(408, null))
        assertEquals(ProviderFailureKind.SERVER, ProviderFailureClassifier.classify(500, null))
        assertEquals(ProviderFailureKind.SERVER, ProviderFailureClassifier.classify(529, null))
        assertEquals(ProviderFailureKind.OTHER, ProviderFailureClassifier.classify(418, null))
    }

    @Test
    fun `429 is split into rate limit and used-up quota`() {
        assertEquals(
            ProviderFailureKind.RATE_LIMIT,
            ProviderFailureClassifier.classify(429, "Rate limit reached for requests"),
        )
        assertEquals(
            ProviderFailureKind.QUOTA,
            ProviderFailureClassifier.classify(429, "You exceeded your current quota"),
        )
        assertEquals(
            ProviderFailureKind.QUOTA,
            ProviderFailureClassifier.classify(429, "insufficient_quota"),
        )
        assertEquals(
            ProviderFailureKind.QUOTA,
            ProviderFailureClassifier.classify(429, "【账户余额不足】按量计费需要可用余额 > 0"),
        )
        assertEquals(
            ProviderFailureKind.QUOTA,
            ProviderFailureClassifier.classify(429, "本月额度已用完"),
        )
    }

    @Test
    fun `no status means the transport never got there`() {
        assertEquals(
            ProviderFailureKind.TIMEOUT,
            ProviderFailureClassifier.classify(0, "timeout"),
        )
        assertEquals(
            ProviderFailureKind.TIMEOUT,
            ProviderFailureClassifier.classify(0, "SocketTimeoutException: timed out"),
        )
        assertEquals(
            ProviderFailureKind.CONNECT_FAILED,
            ProviderFailureClassifier.classify(0, "Connection refused"),
        )
        assertEquals(
            ProviderFailureKind.CONNECT_FAILED,
            ProviderFailureClassifier.classify(0, "Unknown host"),
        )
    }

    @Test
    fun `a billing body wins over the code that carried it`() {
        // Seen in the wild: a 403 whose body is about the balance. Telling the user to check the key
        // sends them to fix the one thing that is not broken.
        assertEquals(
            ProviderFailureKind.PAYMENT,
            ProviderFailureClassifier.classify(403, "【账户余额不足】当前可用余额 $0.57"),
        )
        assertEquals(
            ProviderFailureKind.PAYMENT,
            ProviderFailureClassifier.classify(401, "insufficient balance"),
        )
        assertEquals(
            ProviderFailureKind.AUTH,
            ProviderFailureClassifier.classify(401, "Incorrect API key provided"),
        )
        assertEquals(
            ProviderFailureKind.FORBIDDEN,
            ProviderFailureClassifier.classify(403, "model not enabled for this key"),
        )
    }

    @Test
    fun `quota detection reads words, not the code`() {
        assertTrue(ProviderFailureClassifier.isQuotaExhausted("billing_error"))
        assertFalse(ProviderFailureClassifier.isQuotaExhausted("too many requests"))
        assertFalse(ProviderFailureClassifier.isQuotaExhausted(null))
    }

    @Test
    fun `the status code is recovered from a persisted line in either wrapper`() {
        assertEquals(429, ProviderErrorDiagnostics.statusCodeOf("Network error (429): slow down"))
        assertEquals(401, ProviderErrorDiagnostics.statusCodeOf("网络错误（401）：密钥无效"))
        assertEquals(503, ProviderErrorDiagnostics.statusCodeOf("status=503 upstream"))
        assertNull(ProviderErrorDiagnostics.statusCodeOf("请求超时（这次是走隧道）。检查网络"))
        assertNull(ProviderErrorDiagnostics.statusCodeOf(null))
    }

    @Test
    fun `a credential never survives the copy`() {
        val scrubbed = ProviderErrorDiagnostics.scrub(
            "Network error (401): Incorrect API key provided: sk-proj-abc123DEF456ghi789. " +
                "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig api_key=AIzaSyA1234567890abcd",
        )
        assertFalse("sk- key leaked", scrubbed.contains("sk-proj-abc123"))
        assertFalse("bearer token leaked", scrubbed.contains("eyJhbGciOiJIUzI1NiJ9.payload"))
        assertFalse("google key leaked", scrubbed.contains("AIzaSyA1234567890abcd"))
        assertTrue("the sentence must survive", scrubbed.contains("Network error (401)"))
        assertTrue(scrubbed.contains("<已隐去>"))
    }

    @Test
    fun `scrub keeps ordinary words that merely look long`() {
        val text = "Request timed out while waiting for response headers"
        assertEquals(text, ProviderErrorDiagnostics.scrub(text))
    }
}
