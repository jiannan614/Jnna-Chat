package uk.jnna.chat.viewmodel

import uk.jnna.chat.readLocaleStringResourceSources
import uk.jnna.chat.R
import uk.jnna.chat.api.GenerationError
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationErrorPresentationTest {
    @Test
    fun `typed app owned generation failures map to localized resources`() {
        val expected = mapOf(
            GenerationError.Network(400, "ignored") to R.string.generation_error_bad_request,
            GenerationError.Network(401, "ignored") to R.string.generation_error_authentication,
            GenerationError.Network(402, "ignored") to R.string.generation_error_payment,
            GenerationError.Network(403, "ignored") to R.string.generation_error_forbidden,
            GenerationError.Network(404, "ignored") to R.string.generation_error_model_missing,
            GenerationError.Network(429, "slow down") to R.string.generation_error_rate_limit,
            GenerationError.Network(429, "insufficient_quota") to R.string.generation_error_quota,
            GenerationError.Network(503, "ignored") to R.string.generation_error_server,
            GenerationError.Network(418, "teapot") to R.string.generation_error_generic,
            GenerationError.SseParse("raw", "cause") to R.string.generation_error_sse_parse,
            GenerationError.IncompleteStream("Provider", null, false, true) to
                R.string.generation_error_incomplete_stream,
            GenerationError.IncompleteStream("Provider", null, true, true) to
                R.string.generation_error_incomplete_tool_stream,
            GenerationError.OutputTruncated("Provider", "max_tokens") to
                R.string.generation_error_output_truncated,
            GenerationError.ToolExecution("tool", "{}", "detail") to
                R.string.generation_error_tool_execution,
            GenerationError.Transcription("image", "detail") to
                R.string.generation_error_transcription,
            GenerationError.Embedding("model", "detail") to R.string.generation_error_embedding,
            GenerationError.RequestFormat("Provider", "detail") to
                R.string.generation_error_request_format,
            GenerationError.Cancelled to R.string.generation_error_cancelled,
            GenerationError.Timeout to R.string.generation_error_timeout,
            GenerationError.Unknown(RuntimeException()) to R.string.generation_error_unexpected,
        )

        expected.forEach { (error, resourceId) ->
            assertEquals(resourceId, error.ownedGenerationErrorStringResourceId())
        }
        assertNull(GenerationError.Api(null, null, "provider detail").ownedGenerationErrorStringResourceId())
        assertNull(GenerationError.Configuration("config detail").ownedGenerationErrorStringResourceId())
        assertNull(GenerationError.Unknown(RuntimeException("opaque detail")).ownedGenerationErrorStringResourceId())
    }

    @Test
    fun `known transport details are case insensitive and resource owned`() {
        assertEquals(
            KnownGenerationErrorDetail.CONNECTION_CLOSED,
            knownGenerationErrorDetail("connection closed"),
        )
        assertEquals(
            KnownGenerationErrorDetail.CONNECTION_CLOSED,
            knownGenerationErrorDetail("Connection Closed"),
        )
        assertEquals(
            R.string.generation_error_connection_closed,
            KnownGenerationErrorDetail.CONNECTION_CLOSED.stringResourceId(),
        )
        assertEquals(
            R.string.generation_error_connection_refused,
            KnownGenerationErrorDetail.CONNECTION_REFUSED.stringResourceId(),
        )
        assertEquals(
            R.string.generation_error_connection_reset,
            KnownGenerationErrorDetail.CONNECTION_RESET.stringResourceId(),
        )
        assertEquals(
            R.string.generation_error_unknown_host,
            KnownGenerationErrorDetail.UNKNOWN_HOST.stringResourceId(),
        )
        assertEquals(
            R.string.generation_error_tls_failure,
            KnownGenerationErrorDetail.TLS_FAILURE.stringResourceId(),
        )
        assertNull(knownGenerationErrorDetail("provider-specific failure"))
    }

    @Test
    fun `plain prose is sentence cased without rewriting opaque diagnostics`() {
        assertEquals("Connection closed", normalizeGenerationErrorDetail("connection closed"))
        assertEquals("Already Correct", normalizeGenerationErrorDetail("Already Correct"))
        assertEquals("{\"error\":\"bad\"}", normalizeGenerationErrorDetail("{\"error\":\"bad\"}"))
        assertEquals("invalid_request_error", normalizeGenerationErrorDetail("invalid_request_error"))
        assertEquals(
            "invalid_request_error: bad request",
            normalizeGenerationErrorDetail("invalid_request_error: bad request"),
        )
        assertEquals("https://example.com/error", normalizeGenerationErrorDetail("https://example.com/error"))
    }

    @Test
    fun `persisted network wrapper delegates its detail to the localized boundary`() {
        val context = mockk<Context>()
        every { context.getString(R.string.generation_error_connection_closed) } returns
            "Connection closed."
        assertEquals(
            context.getString(R.string.generation_error_connection_closed),
            normalizePersistedGenerationErrorText(context, "Network error (0): connection closed"),
        )
    }

    @Test
    fun `persisted network json displays one decoded human message`() {
        val context = mockk<Context>()
        val rawJson = "{\"balance\":0.57287809,\"code\":\"INSUFFICIENT_BALANCE\"," +
            "\"error\":{\"code\":\"INSUFFICIENT_BALANCE\"," +
            "\"message\":\"【账户余额不足】当前可用余额 $0.57\\n" +
            "按量计费需要可用余额 \\u003e 0 才能发起请求。\\n" +
            "去充值：https://api.lmuai.com/purchase?recharge=1\"," +
            "\"type\":\"billing_error\"}," +
            "\"message\":\"duplicate envelope message\"," +
            "\"reason\":\"insufficient balance\"}"
        // 49: a 403 whose body is about balance is a billing failure, so this old row now reads as
        // "top up" instead of replaying the code with the provider's JSON attached.
        every { context.getString(R.string.generation_error_payment) } returns "余额不足，去充值。"

        assertEquals(
            "余额不足，去充值。",
            normalizePersistedGenerationErrorText(
                context,
                "Network error (403): $rawJson",
            ),
        )
    }

    @Test
    fun `a persisted row whose cause cannot be named keeps its detail`() {
        val context = mockk<Context>()
        // 418 is not a cause this app can advise on, so the detail is all the user has to report.
        every {
            context.getString(R.string.generation_error_network_http, 418, "Brewing")
        } returns "网络错误（418）：Brewing"

        assertEquals(
            "网络错误（418）：Brewing",
            normalizePersistedGenerationErrorText(context, "Network error (418): Brewing"),
        )
    }

    @Test
    fun `persisted network wrapper extracts primitive error value`() {
        val context = mockk<Context>()
        // 49: 400 is a cause the table names, so the old row reads as "the parameters were refused"
        // rather than as a code next to the provider's sentence.
        every { context.getString(R.string.generation_error_bad_request) } returns "参数被拒绝。"

        assertEquals(
            "参数被拒绝。",
            normalizePersistedGenerationErrorText(
                context,
                """Network error (400): {"error":"Invalid JSON"}""",
            ),
        )
        assertEquals(
            "Invalid JSON",
            extractStructuredGenerationErrorDetail("""{"error":"Invalid JSON"}"""),
        )
    }

    @Test
    fun `structured error extraction uses supported precedence and safe fallback`() {
        assertEquals(
            "nested",
            extractStructuredGenerationErrorDetail(
                """{"error":{"message":"nested"},"message":"top","reason":"reason"}""",
            ),
        )
        assertEquals(
            "top",
            extractStructuredGenerationErrorDetail("""{"message":"top","reason":"reason"}"""),
        )
        assertEquals(
            "Invalid JSON",
            extractStructuredGenerationErrorDetail("""{"error":"Invalid JSON"}"""),
        )
        assertEquals(
            "detail",
            extractStructuredGenerationErrorDetail("""{"detail":"detail"}"""),
        )
        assertEquals(
            "description",
            extractStructuredGenerationErrorDetail("""{"error_description":"description"}"""),
        )
        assertEquals(
            "root message",
            extractStructuredGenerationErrorDetail(""""root message""""),
        )
        assertEquals(
            "reason",
            extractStructuredGenerationErrorDetail("""{"reason":"reason"}"""),
        )
        assertNull(extractStructuredGenerationErrorDetail("{bad"))
        assertNull(extractStructuredGenerationErrorDetail("""["message"]"""))
        assertNull(extractStructuredGenerationErrorDetail("""{"code":"opaque"}"""))
    }

    @Test
    fun `chat generation consumers use typed localized presentation`() {
        val generation = sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationManager.kt",
        ) + sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationOutputAccumulator.kt",
        )
        val transcription = sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/TranscriptionManager.kt",
        )
        val bar = sourceFile(
            "app/src/main/java/uk/jnna/chat/ui/chat/message/GenerationErrorBar.kt",
        )

        // 49: every consumer passes the exit the failed request used, so the two transport sentences
        // can name it instead of saying "network problem".
        assertTrue(generation.contains("localizedGenerationError("))
        assertTrue(generation.contains("ProviderEgressLog.lastRouteFor(providerName)"))
        assertFalse(generation.contains("generationErrorMessage = event.message"))
        assertTrue(transcription.contains("localizedGenerationError("))
        assertTrue(transcription.contains("ProviderEgressLog.lastRouteFor(ctx.transcriptionProviderName)"))
        assertFalse(transcription.contains("streamError = event.message"))
        assertTrue(bar.contains("normalizePersistedGenerationErrorText("))
    }

    @Test
    fun `Local semantic error code reaches live and final persisted segments`() {
        val generation = sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationManager.kt",
        ) + sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationOutputAccumulator.kt",
        )
        val streaming = sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationStreamingSegments.kt",
        )
        val liveProjection = generation
            .substringAfter("segments = buildLiveSegments(")
            .substringBefore("retryText = output.retryText")
        val finalProjection = generation
            .substringAfter("val generatedMessage = GenerationFinalSnapshot(")
            .substringBefore(").toMessage()")
        val errorSegmentProjection = streaming
            .substringAfter("errorMessage?.takeIf { it.isNotBlank() }")
            .substringBefore("result.addAll(citations)")
        val finalMessageProjection = streaming
            .substringAfter("internal fun GenerationFinalSnapshot.toMessage(): ChatMessage")

        assertTrue(liveProjection.contains("generationErrorMessage"))
        assertTrue(liveProjection.contains("generationErrorCode"))
        assertTrue(finalProjection.contains("errorMessage = output.generationErrorMessage"))
        assertTrue(finalProjection.contains("errorCode = output.generationErrorCode"))
        assertTrue(streaming.contains("errorCode: String? = null"))
        assertTrue(errorSegmentProjection.contains("errorCode = errorCode"))
        assertTrue(streaming.contains("val errorCode: String? = null"))
        assertTrue(finalMessageProjection.contains("errorMessage,"))
        assertTrue(finalMessageProjection.contains("errorCode,"))
    }

    @Test
    fun `terminal finalization failures escape to the bound Run recovery owner`() {
        val generation = sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationManager.kt",
        ) + sourceFile(
            "app/src/main/java/uk/jnna/chat/viewmodel/GenerationOutputAccumulator.kt",
        )
        val failureLog =
            "DebugLog.e(\"AgoraVM\", \"Failed to execute terminal generation effect\", e)"
        val afterFailureLog = generation.substringAfter(failureLog, missingDelimiterValue = "")

        assertTrue(afterFailureLog.trimStart().startsWith("throw e"))
    }

    @Test
    fun `every supported locale owns the generation error key set`() {
        val keys = setOf(
            "generation_error_authentication",
            "generation_error_forbidden",
            "generation_error_payment",
            "generation_error_quota",
            "generation_error_model_missing",
            "generation_error_bad_request",
            "generation_error_generic",
            "generation_error_timeout_exit",
            "generation_error_connect_exit",
            "generation_exit_direct",
            "generation_exit_tunnel",
            "generation_exit_local_proxy",
            "generation_exit_unknown",
            "generation_error_copy_diagnostics",
            "generation_error_diag_copied",
            "generation_error_diag_title",
            "generation_error_diag_provider",
            "generation_error_diag_exit",
            "generation_error_diag_status",
            "generation_error_diag_detail",
            "generation_error_diag_unknown",
            "generation_error_rate_limit",
            "generation_error_server",
            "generation_error_network",
            "generation_error_network_http",
            "generation_error_sse_parse",
            "generation_error_incomplete_stream",
            "generation_error_incomplete_tool_stream",
            "generation_error_incomplete_stream_reason",
            "generation_error_incomplete_tool_stream_reason",
            "generation_error_output_truncated",
            "generation_error_tool_execution",
            "generation_error_transcription",
            "generation_error_embedding",
            "generation_error_request_format",
            "generation_error_cancelled",
            "generation_error_timeout",
            "generation_error_unexpected",
            "generation_error_connection_closed",
            "generation_error_connection_refused",
            "generation_error_connection_reset",
            "generation_error_unknown_host",
            "generation_error_tls_failure",
            "low_context_mode",
            "low_context_mode_default_desc",
            "learn_more",
        )
        val directories = listOf(
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-vi",
            "values-zh",
            "values-zh-rTW",
        )
        val defaults = stringValues(sourceFile("app/src/main/res/values/strings.xml"))
        assertTrue(defaults.keys.containsAll(keys))
        directories.forEach { directory ->
            val localized = stringValues(sourceFile("app/src/main/res/$directory/strings.xml"))
            assertTrue("$directory missing ${keys - localized.keys}", localized.keys.containsAll(keys))
            keys.forEach { key ->
                assertNotEquals("$directory left $key in English", defaults[key], localized[key])
            }
        }
    }

    private fun stringValues(xml: String): Map<String, String> =
        Regex("""<string name="([^"]+)"(?: [^>]*)?>([^<]*)</string>""")
            .findAll(xml)
            .associate { it.groupValues[1] to it.groupValues[2] }

    private fun sourceFile(relativePath: String): String {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, relativePath)
            if (candidate.isFile) {
                return if (candidate.name == "strings.xml") {
                    candidate.readLocaleStringResourceSources()
                } else candidate.readText()
            }
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relativePath")
    }
}
