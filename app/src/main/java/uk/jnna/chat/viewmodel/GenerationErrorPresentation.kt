package uk.jnna.chat.viewmodel

import android.content.Context
import androidx.annotation.StringRes
import uk.jnna.chat.R
import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.ProviderFailureClassifier
import uk.jnna.chat.api.ProviderFailureKind
import uk.jnna.chat.api.extractStructuredProviderHttpErrorMessage
import uk.jnna.chat.data.ProviderRoute
import java.util.Locale

private val persistedNetworkErrorRegex =
    Regex("""^Network error \((-?\d+)\):\s*(.+)$""", RegexOption.IGNORE_CASE)
private val persistedNetworkDetailRegex =
    Regex("""^Network error:\s*(.+)$""", RegexOption.IGNORE_CASE)
private val opaqueGenerationIdentifierRegex =
    Regex("^[A-Za-z0-9.-]+(?:_[A-Za-z0-9.-]+)+$")

internal enum class KnownGenerationErrorDetail {
    CONNECTION_CLOSED,
    CONNECTION_REFUSED,
    CONNECTION_RESET,
    UNKNOWN_HOST,
    TLS_FAILURE,
}

internal fun knownGenerationErrorDetail(detail: String): KnownGenerationErrorDetail? {
    val normalized = detail.trim().trimEnd('.').lowercase(Locale.ROOT)
    return when (normalized) {
        "connection closed",
        "closed connection",
        "connection was closed" -> KnownGenerationErrorDetail.CONNECTION_CLOSED
        "connection refused",
        "failed to connect" -> KnownGenerationErrorDetail.CONNECTION_REFUSED
        "connection reset",
        "connection reset by peer" -> KnownGenerationErrorDetail.CONNECTION_RESET
        "unknown host",
        "unable to resolve host" -> KnownGenerationErrorDetail.UNKNOWN_HOST
        "tls failure",
        "tls handshake failed",
        "ssl handshake failed" -> KnownGenerationErrorDetail.TLS_FAILURE
        else -> null
    }
}

@StringRes
internal fun KnownGenerationErrorDetail.stringResourceId(): Int = when (this) {
    KnownGenerationErrorDetail.CONNECTION_CLOSED -> R.string.generation_error_connection_closed
    KnownGenerationErrorDetail.CONNECTION_REFUSED -> R.string.generation_error_connection_refused
    KnownGenerationErrorDetail.CONNECTION_RESET -> R.string.generation_error_connection_reset
    KnownGenerationErrorDetail.UNKNOWN_HOST -> R.string.generation_error_unknown_host
    KnownGenerationErrorDetail.TLS_FAILURE -> R.string.generation_error_tls_failure
}

@StringRes
internal fun GenerationError.ownedGenerationErrorStringResourceId(): Int? = when (this) {
    is GenerationError.Network -> when (ProviderFailureClassifier.classify(statusCode, message)) {
        ProviderFailureKind.AUTH -> R.string.generation_error_authentication
        ProviderFailureKind.FORBIDDEN -> R.string.generation_error_forbidden
        ProviderFailureKind.PAYMENT -> R.string.generation_error_payment
        ProviderFailureKind.QUOTA -> R.string.generation_error_quota
        ProviderFailureKind.RATE_LIMIT -> R.string.generation_error_rate_limit
        ProviderFailureKind.MODEL_MISSING -> R.string.generation_error_model_missing
        ProviderFailureKind.BAD_REQUEST -> R.string.generation_error_bad_request
        ProviderFailureKind.SERVER -> R.string.generation_error_server
        ProviderFailureKind.TIMEOUT -> R.string.generation_error_timeout
        ProviderFailureKind.CONNECT_FAILED,
        ProviderFailureKind.OTHER -> R.string.generation_error_generic
    }
    is GenerationError.SseParse -> R.string.generation_error_sse_parse
    is GenerationError.MalformedToolCall -> R.string.generation_error_malformed_tool_call
    is GenerationError.IncompleteStream -> when {
        toolCallInFlight && stopReason != null ->
            R.string.generation_error_incomplete_tool_stream_reason
        toolCallInFlight -> R.string.generation_error_incomplete_tool_stream
        stopReason != null -> R.string.generation_error_incomplete_stream_reason
        else -> R.string.generation_error_incomplete_stream
    }
    is GenerationError.OutputTruncated -> R.string.generation_error_output_truncated
    is GenerationError.ToolExecution -> R.string.generation_error_tool_execution
    is GenerationError.Transcription -> R.string.generation_error_transcription
    is GenerationError.Embedding -> R.string.generation_error_embedding
    is GenerationError.RequestFormat -> R.string.generation_error_request_format
    GenerationError.Cancelled -> R.string.generation_error_cancelled
    GenerationError.Timeout -> R.string.generation_error_timeout
    is GenerationError.Unknown ->
        if (cause.localizedMessage.isNullOrBlank()) R.string.generation_error_unexpected else null
    is GenerationError.Api,
    is GenerationError.Configuration -> null
}

/**
 * 49: the sentence a user reads when a provider request failed.
 *
 * [egress] is the exit the failed request actually used, when the caller knows it. It changes the
 * advice for the two transport failures — a timeout through a tunnel and a timeout over a direct
 * connection are different problems, and telling the user which one they had is the difference
 * between "wait" and "switch the connection method".
 */
internal fun localizedGenerationError(
    context: Context,
    error: GenerationError,
    egress: ProviderRoute? = null,
): String = when (error) {
    is GenerationError.Network -> when (ProviderFailureClassifier.classify(error.statusCode, error.message)) {
        ProviderFailureKind.TIMEOUT -> context.getString(
            R.string.generation_error_timeout_exit,
            exitLabel(context, egress),
        )
        ProviderFailureKind.CONNECT_FAILED -> context.getString(
            R.string.generation_error_connect_exit,
            exitLabel(context, egress),
        )
        ProviderFailureKind.AUTH -> context.getString(R.string.generation_error_authentication)
        ProviderFailureKind.FORBIDDEN -> context.getString(R.string.generation_error_forbidden)
        ProviderFailureKind.PAYMENT -> context.getString(R.string.generation_error_payment)
        ProviderFailureKind.QUOTA -> context.getString(R.string.generation_error_quota)
        ProviderFailureKind.RATE_LIMIT -> context.getString(R.string.generation_error_rate_limit)
        ProviderFailureKind.MODEL_MISSING -> context.getString(R.string.generation_error_model_missing)
        ProviderFailureKind.BAD_REQUEST -> context.getString(R.string.generation_error_bad_request)
        ProviderFailureKind.SERVER -> context.getString(R.string.generation_error_server)
        ProviderFailureKind.OTHER -> context.getString(R.string.generation_error_generic)
    }
    is GenerationError.Api ->
        // This type carries no status code, so only the words can be read: a quota word still earns
        // the quota advice, everything else gets the generic sentence plus the diagnostics hint.
        if (ProviderFailureClassifier.isQuotaExhausted(error.code) ||
            ProviderFailureClassifier.isQuotaExhausted(error.type) ||
            ProviderFailureClassifier.isQuotaExhausted(error.message)
        ) {
            context.getString(R.string.generation_error_quota)
        } else {
            context.getString(R.string.generation_error_generic)
        }
    is GenerationError.SseParse ->
        context.getString(R.string.generation_error_sse_parse)
    is GenerationError.MalformedToolCall -> context.getString(
        R.string.generation_error_malformed_tool_call,
        error.cause,
    )
    is GenerationError.IncompleteStream -> when {
        error.toolCallInFlight && error.stopReason != null -> context.getString(
            R.string.generation_error_incomplete_tool_stream_reason,
            error.provider,
            error.stopReason,
        )
        error.toolCallInFlight -> context.getString(
            R.string.generation_error_incomplete_tool_stream,
            error.provider,
        )
        error.stopReason != null -> context.getString(
            R.string.generation_error_incomplete_stream_reason,
            error.provider,
            error.stopReason,
        )
        else -> context.getString(
            R.string.generation_error_incomplete_stream,
            error.provider,
        )
    }
    is GenerationError.OutputTruncated -> context.getString(
        R.string.generation_error_output_truncated,
        error.stopReason ?: "max_tokens",
    )
    is GenerationError.ToolExecution -> context.getString(
        R.string.generation_error_tool_execution,
        error.toolName,
        localizedKnownOrNormalizedDetail(context, error.message),
    )
    is GenerationError.Transcription -> context.getString(
        R.string.generation_error_transcription,
        localizedKnownOrNormalizedDetail(context, error.message),
    )
    is GenerationError.Embedding -> context.getString(
        R.string.generation_error_embedding,
        localizedKnownOrNormalizedDetail(context, error.message),
    )
    is GenerationError.Configuration ->
        localizedKnownOrNormalizedDetail(context, error.message)
    is GenerationError.RequestFormat -> context.getString(
        R.string.generation_error_request_format,
        error.provider,
        normalizeGenerationErrorDetail(error.details),
    )
    is GenerationError.Unknown -> error.cause.localizedMessage
        ?.takeIf(String::isNotBlank)
        ?.let { localizedKnownOrNormalizedDetail(context, it) }
        ?: context.getString(R.string.generation_error_unexpected)
    GenerationError.Cancelled -> context.getString(R.string.generation_error_cancelled)
    GenerationError.Timeout -> context.getString(
        R.string.generation_error_timeout_exit,
        exitLabel(context, egress),
    )
}

/** The exit a request used, in the words the network page uses for the same three choices. */
internal fun exitLabel(context: Context, egress: ProviderRoute?): String = when (egress) {
    ProviderRoute.DIRECT -> context.getString(R.string.generation_exit_direct)
    ProviderRoute.TUNNEL -> context.getString(R.string.generation_exit_tunnel)
    ProviderRoute.LOCAL_PROXY -> context.getString(R.string.generation_exit_local_proxy)
    // Unknown is stated as unknown: guessing "direct" would send the user to fix the wrong thing.
    null -> context.getString(R.string.generation_exit_unknown)
}

/**
 * The sentence for a provider that answered with an HTTP failure, resolved from resources.
 *
 * Used where there is no [GenerationError] to localize — the model list refresh — so both surfaces
 * read from one table and neither one shows a bare status code.
 */
internal fun Context.providerFailureSentence(statusCode: Int, detail: String?): String {
    val kind = ProviderFailureClassifier.classify(statusCode, detail)
    return when (kind) {
        ProviderFailureKind.TIMEOUT ->
            getString(R.string.generation_error_timeout_exit, exitLabel(this, null))
        ProviderFailureKind.CONNECT_FAILED ->
            getString(R.string.generation_error_connect_exit, exitLabel(this, null))
        else -> getString(plainSentenceFor(kind) ?: R.string.generation_error_generic)
    }
}

/** The sentence for a cause, without the exit wording that the two transport kinds need. */
@StringRes
private fun plainSentenceFor(kind: ProviderFailureKind): Int? = when (kind) {
    ProviderFailureKind.AUTH -> R.string.generation_error_authentication
    ProviderFailureKind.FORBIDDEN -> R.string.generation_error_forbidden
    ProviderFailureKind.PAYMENT -> R.string.generation_error_payment
    ProviderFailureKind.QUOTA -> R.string.generation_error_quota
    ProviderFailureKind.RATE_LIMIT -> R.string.generation_error_rate_limit
    ProviderFailureKind.MODEL_MISSING -> R.string.generation_error_model_missing
    ProviderFailureKind.BAD_REQUEST -> R.string.generation_error_bad_request
    ProviderFailureKind.SERVER -> R.string.generation_error_server
    ProviderFailureKind.OTHER -> null
    ProviderFailureKind.TIMEOUT,
    ProviderFailureKind.CONNECT_FAILED -> null
}

/**
 * An error row written by an older version is still a provider failure, so it is read back through
 * the same table instead of being replayed as a code plus the provider's English. Rows whose cause
 * the table cannot name keep their detail: there, the detail is the only information there is.
 */
private fun Context.persistedSentenceFor(statusCode: Int, detail: String): String? =
    when (val kind = ProviderFailureClassifier.classify(statusCode, detail)) {
        ProviderFailureKind.TIMEOUT ->
            getString(R.string.generation_error_timeout_exit, exitLabel(this, null))
        ProviderFailureKind.CONNECT_FAILED ->
            getString(R.string.generation_error_connect_exit, exitLabel(this, null))
        else -> plainSentenceFor(kind)?.let(::getString)
    }

internal fun normalizePersistedGenerationErrorText(
    context: Context,
    rawText: String,
): String {
    val trimmed = rawText.trim()
    knownGenerationErrorDetail(trimmed)?.let {
        return context.getString(it.stringResourceId())
    }
    persistedNetworkErrorRegex.matchEntire(trimmed)?.let { match ->
        val statusCode = match.groupValues[1].toIntOrNull() ?: 0
        val detail = match.groupValues[2].trim()
        knownGenerationErrorDetail(detail)?.let {
            return context.getString(it.stringResourceId())
        }
        if (statusCode > 0) {
            context.persistedSentenceFor(statusCode, detail)?.let { return it }
        }
        return if (statusCode <= 0) {
            context.getString(
                R.string.generation_error_network,
                normalizeGenerationErrorDetailForDisplay(detail),
            )
        } else {
            context.getString(
                R.string.generation_error_network_http,
                statusCode,
                normalizeGenerationErrorDetailForDisplay(detail),
            )
        }
    }
    persistedNetworkDetailRegex.matchEntire(trimmed)?.let { match ->
        val detail = match.groupValues[1].trim()
        knownGenerationErrorDetail(detail)?.let {
            return context.getString(it.stringResourceId())
        }
        return context.getString(
            R.string.generation_error_network,
            normalizeGenerationErrorDetailForDisplay(detail),
        )
    }
    return when {
        trimmed.equals(
            "Authentication failed. Please check your API key.",
            ignoreCase = true,
        ) -> context.getString(R.string.generation_error_authentication)
        trimmed.equals(
            "Rate limit exceeded. Please wait and try again.",
            ignoreCase = true,
        ) -> context.getString(R.string.generation_error_rate_limit)
        trimmed.equals("Generation cancelled.", ignoreCase = true) ->
            context.getString(R.string.generation_error_cancelled)
        trimmed.equals("Request timed out.", ignoreCase = true) ->
            context.getString(R.string.generation_error_timeout)
        trimmed.equals("An unexpected error occurred.", ignoreCase = true) ->
            context.getString(R.string.generation_error_unexpected)
        trimmed.startsWith("error:", ignoreCase = true) ->
            normalizeGenerationErrorDetailForDisplay(trimmed.substringAfter(':').trim())
        else -> normalizeGenerationErrorDetailForDisplay(trimmed)
    }
}

internal fun extractStructuredGenerationErrorDetail(detail: String): String? =
    extractStructuredProviderHttpErrorMessage(detail)

private fun normalizeGenerationErrorDetailForDisplay(detail: String): String =
    normalizeGenerationErrorDetail(
        extractStructuredGenerationErrorDetail(detail) ?: detail,
    )

internal fun normalizeGenerationErrorDetail(detail: String): String {
    val trimmed = detail.trim()
    if (trimmed.isEmpty() || isOpaqueGenerationErrorDetail(trimmed)) return trimmed
    val firstLetter = trimmed.indexOfFirst(Char::isLetter)
    if (firstLetter < 0 || !trimmed[firstLetter].isLowerCase()) return trimmed
    return buildString(trimmed.length) {
        append(trimmed, 0, firstLetter)
        append(trimmed[firstLetter].titlecase())
        append(trimmed, firstLetter + 1, trimmed.length)
    }
}

private fun localizedKnownOrNormalizedDetail(
    context: Context,
    detail: String,
): String = knownGenerationErrorDetail(detail)
    ?.let { context.getString(it.stringResourceId()) }
    ?: normalizeGenerationErrorDetail(detail)

private fun isOpaqueGenerationErrorDetail(detail: String): Boolean {
    val lower = detail.lowercase(Locale.ROOT)
    return detail.startsWith('{') ||
        detail.startsWith('[') ||
        lower.startsWith("http://") ||
        lower.startsWith("https://") ||
        lower.startsWith("java.") ||
        lower.startsWith("kotlin.") ||
        detail.contains('\n') ||
        opaqueGenerationIdentifierRegex.matches(detail) ||
        opaqueGenerationIdentifierRegex.matches(detail.substringBefore(':', ""))
}
