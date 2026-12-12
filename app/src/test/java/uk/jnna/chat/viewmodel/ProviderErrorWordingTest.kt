package uk.jnna.chat.viewmodel

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.R
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.ui.chat.message.buildErrorDiagnostics

/**
 * 49: the sentence a user reads, and the block they can hand over.
 *
 * Two rules are asserted here rather than eyeballed:
 *  - **no code, no provider English** in what is shown;
 *  - **the code and the provider name are still there** in what is copied, without the key.
 *
 * The exit is part of the sentence for transport failures: "timed out through the tunnel" and
 * "timed out directly" lead to different actions.
 */
class ProviderErrorWordingTest {

    private fun context(): Context {
        val plain = mapOf(
            R.string.generation_error_authentication to "AUTH",
            R.string.generation_error_forbidden to "FORBIDDEN",
            R.string.generation_error_payment to "PAYMENT",
            R.string.generation_error_quota to "QUOTA",
            R.string.generation_error_rate_limit to "RATE",
            R.string.generation_error_model_missing to "MODEL",
            R.string.generation_error_bad_request to "BAD",
            R.string.generation_error_server to "SERVER",
            R.string.generation_error_generic to "GENERIC",
            R.string.generation_error_diag_title to "TITLE",
            R.string.generation_error_diag_unknown to "unknown",
            R.string.generation_exit_direct to "direct",
            R.string.generation_exit_tunnel to "tunnel",
            R.string.generation_exit_local_proxy to "proxy",
            R.string.generation_exit_unknown to "unknown",
        )
        val formatted = mapOf(
            R.string.generation_error_timeout_exit to "TIMEOUT:",
            R.string.generation_error_connect_exit to "CONNECT:",
            R.string.generation_error_diag_provider to "PROVIDER:",
            R.string.generation_error_diag_exit to "EXIT:",
            R.string.generation_error_diag_status to "STATUS:",
            R.string.generation_error_diag_detail to "DETAIL:",
        )
        return mockk(relaxed = true) {
            every { getString(any()) } answers { plain[firstArg<Int>()] ?: "?${firstArg<Int>()}" }
            every { getString(any(), *anyVararg()) } answers {
                val head = formatted[firstArg<Int>()] ?: "?${firstArg<Int>()}:"
                head + (args[1] as Array<*>).joinToString(",") { it.toString() }
            }
        }
    }

    @Test
    fun `each provider failure reads as a cause and an action`() {
        val context = context()
        val cases = mapOf(
            GenerationError.Network(401, "bad key") to "AUTH",
            GenerationError.Network(403, "bad key") to "FORBIDDEN",
            GenerationError.Network(402, "no funds") to "PAYMENT",
            GenerationError.Network(404, "no model") to "MODEL",
            GenerationError.Network(400, "bad params") to "BAD",
            GenerationError.Network(429, "slow down") to "RATE",
            GenerationError.Network(429, "insufficient_quota") to "QUOTA",
            GenerationError.Network(500, "boom") to "SERVER",
            GenerationError.Network(418, "teapot") to "GENERIC",
        )
        cases.forEach { (error, expected) ->
            assertEquals(expected, localizedGenerationError(context, error))
        }
    }

    @Test
    fun `a timeout names the exit it used`() {
        val context = context()
        assertEquals(
            "TIMEOUT:tunnel",
            localizedGenerationError(context, GenerationError.Timeout, ProviderRoute.TUNNEL),
        )
        assertEquals(
            "TIMEOUT:direct",
            localizedGenerationError(context, GenerationError.Timeout, ProviderRoute.DIRECT),
        )
        assertEquals(
            "TIMEOUT:proxy",
            localizedGenerationError(context, GenerationError.Timeout, ProviderRoute.LOCAL_PROXY),
        )
        // No record of the exit is stated as unknown, not guessed as direct.
        assertEquals("TIMEOUT:unknown", localizedGenerationError(context, GenerationError.Timeout, null))
    }

    @Test
    fun `a refused connection also names the exit`() {
        val context = context()
        assertEquals(
            "CONNECT:tunnel",
            localizedGenerationError(
                context,
                GenerationError.Network(0, "Connection refused"),
                ProviderRoute.TUNNEL,
            ),
        )
    }

    @Test
    fun `an api error body never reaches the user verbatim`() {
        val context = context()
        // The provider's own English sentence and code are diagnostics material, not a user message.
        assertEquals(
            "QUOTA",
            localizedGenerationError(context, GenerationError.Api("insufficient_quota", "billing_error", "You exceeded your quota")),
        )
        assertEquals(
            "GENERIC",
            localizedGenerationError(context, GenerationError.Api("invalid_request_error", null, "unknown field 'foo'")),
        )
    }

    @Test
    fun `the diagnostics block keeps the code and the provider and drops the key`() {
        val context = context()
        val text = buildErrorDiagnostics(
            context = context,
            provider = "DeepSeek",
            egress = ProviderRoute.TUNNEL,
            errorText = "Network error (429): {\"error\":{\"message\":\"sk-proj-abc123DEF456ghi789 quota\"}}",
        )

        assertTrue(text.contains("PROVIDER:DeepSeek"))
        assertTrue(text.contains("EXIT:tunnel"))
        assertTrue(text.contains("STATUS:429"))
        assertFalse("the key must not be in the copy", text.contains("sk-proj-abc123"))
        assertTrue("the provider sentence stays for support", text.contains("quota"))
    }

    @Test
    fun `an old row without a provider still produces a usable block`() {
        val context = context()
        val text = buildErrorDiagnostics(context, provider = null, egress = null, errorText = "请求超时。")
        assertTrue(text.contains("PROVIDER:unknown"))
        assertTrue(text.contains("STATUS:unknown"))
        assertFalse(text.contains("EXIT:"))
    }
}
