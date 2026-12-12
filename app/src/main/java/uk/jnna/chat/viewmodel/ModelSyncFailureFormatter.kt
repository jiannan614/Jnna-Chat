package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.ModelFetchEmptyResultException
import uk.jnna.chat.api.ModelFetchHttpException
import uk.jnna.chat.api.ModelFetchInvalidResponseException
import uk.jnna.chat.api.ModelFetchTimeoutException
import uk.jnna.chat.api.normalizeModelFetchDetail
import java.net.SocketTimeoutException

internal data class ModelSyncFailureLabels(
    val noModels: String,
    val timeout: String,
    val invalidResponse: String,
    val unknown: String,
    /**
     * 49: the sentence for a provider that answered with an HTTP failure.
     *
     * The default keeps the raw shape for callers that have no resources at hand (unit tests); the
     * app always supplies one built from the same table the chat error bar uses, so a failed refresh
     * never shows the user a bare status code.
     */
    val httpFailure: (Int, String?) -> String = { code, detail ->
        detail?.takeIf(String::isNotBlank)?.let { "HTTP $code — $it" } ?: "HTTP $code"
    },
)

internal data class ProviderModelSyncFailure(
    val providerName: String,
    val reason: String,
    /** Kept for the diagnostics copy only: the reason shown to the user has no code. */
    val statusCode: Int? = null,
)

internal fun modelSyncFailureReason(
    error: Throwable,
    labels: ModelSyncFailureLabels,
): String = when (error) {
    is ModelFetchHttpException -> labels.httpFailure(error.statusCode, error.detail)
    is ModelFetchEmptyResultException -> labels.noModels
    is ModelFetchTimeoutException,
    is SocketTimeoutException,
    -> labels.timeout
    is ModelFetchInvalidResponseException -> {
        val detail = error.cause?.localizedMessage
            ?.let { value -> normalizeModelFetchDetail(value) }
            ?.takeIf(String::isNotBlank)
        if (detail == null) labels.invalidResponse else "${labels.invalidResponse} — $detail"
    }
    else -> error.localizedMessage
        ?.let { value -> normalizeModelFetchDetail(value) }
        ?.takeIf(String::isNotBlank)
        // `SOCKS server general failure` and its relatives are engine vocabulary, not user text; the
        // classifier turns the ones it knows into a sentence with a next step (2026-12-11, §四).
        ?.let { raw -> uk.jnna.chat.tunnel.TunnelErrorText.classify(raw) ?: raw }
        ?: labels.unknown
}

internal fun providerModelSyncFailureMessage(
    failures: List<ProviderModelSyncFailure>,
): String? = failures.takeIf { items -> items.isNotEmpty() }?.joinToString("\n") { failure ->
    val provider = normalizeModelFetchDetail(failure.providerName, maxLength = 80)
        .ifBlank { "?" }
    val reason = normalizeModelFetchDetail(failure.reason).ifBlank { "?" }
    "$provider: $reason"
}

/**
 * Copyable diagnostic text for a failed model refresh.
 *
 * Contains only what is needed to tell one failure from another — the provider and the classified
 * reason. It never carries an API key, an Authorization header or a request body, so pasting it into
 * an issue is safe.
 */
internal fun modelSyncDiagnosticsText(failures: List<ProviderModelSyncFailure>): String? =
    failures.takeIf { items -> items.isNotEmpty() }?.joinToString("\n") { failure ->
        buildString {
            append("provider=")
            append(normalizeModelFetchDetail(failure.providerName, maxLength = 80))
            append(" reason=")
            append(normalizeModelFetchDetail(failure.reason).ifBlank { "?" })
            // 49: the code is still worth reporting — it is just not worth showing.
            failure.statusCode?.let { append(" status=").append(it) }
        }
    }?.let { body ->
        buildString {
            appendLine("Jnna model refresh diagnostics")
            appendLine(body)
            appendLine("apiKey=(not included)")
        }.trimEnd()
    }
