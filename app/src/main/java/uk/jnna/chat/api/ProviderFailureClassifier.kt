package uk.jnna.chat.api

/**
 * 49: one place that turns "the request failed" into "here is what to do about it".
 *
 * Until 48 a failed request either showed the provider's own English sentence or a bare status code,
 * and two of the codes that matter most were simply absent: `402` (some providers bill with it) read
 * as a generic network error, and every `429` was reported as "too many requests" — including the
 * ones that really meant "this account's quota is gone", which sends the user to wait instead of to
 * top up or switch provider.
 *
 * The rule this table encodes: **the words a user reads name a cause and an action, never a code and
 * never the provider's raw error object.** The raw values are kept for the diagnostics export, which
 * is the only place they are useful and the only place they are safe.
 */
enum class ProviderFailureKind {
    /** 401 — the key is wrong, revoked, or was typed wrong. */
    AUTH,

    /** 403 — the key is real but not allowed to use this model or endpoint. */
    FORBIDDEN,

    /** 402 — the account has no balance left (some providers bill this way). */
    PAYMENT,

    /** 429 whose body says the account's quota is used up, not that this minute is busy. */
    QUOTA,

    /** 429 that is a plain rate limit. */
    RATE_LIMIT,

    /** 404 — the model id is unknown or retired. */
    MODEL_MISSING,

    /** 400 — the request shape was refused: often a toggle the model does not support. */
    BAD_REQUEST,

    /** 5xx — the provider's own side is unhealthy. */
    SERVER,

    /** The request ran out of time before a response. */
    TIMEOUT,

    /** No connection could be established at all. */
    CONNECT_FAILED,

    /** Anything else: still a sentence and an action, still no code. */
    OTHER,
}

object ProviderFailureClassifier {

    /**
     * Bodies that mean "out of quota" rather than "slow down".
     *
     * Checked in this order on purpose: a body can contain both `rate limit` and `insufficient_quota`
     * (OpenAI's 429 does), and the quota reading is the one that changes the advice.
     */
    private val quotaMarkers = listOf(
        "insufficient_quota",
        "insufficient balance",
        "insufficient_balance",
        "exceeded your current quota",
        "quota exceeded",
        "quota_exceeded",
        "billing",
        "余额不足",
        "额度用尽",
        "额度已用完",
        "配额",
    )

    fun classify(statusCode: Int, message: String?): ProviderFailureKind = when {
        statusCode == 400 -> ProviderFailureKind.BAD_REQUEST
        // A 401/403 whose body talks about balance is a billing failure wearing an auth code; the
        // advice that follows from it is "top up", not "check the key".
        statusCode == 401 ->
            if (isQuotaExhausted(message)) ProviderFailureKind.PAYMENT else ProviderFailureKind.AUTH
        statusCode == 403 ->
            if (isQuotaExhausted(message)) ProviderFailureKind.PAYMENT else ProviderFailureKind.FORBIDDEN
        statusCode == 402 -> ProviderFailureKind.PAYMENT
        statusCode == 404 -> ProviderFailureKind.MODEL_MISSING
        statusCode == 408 -> ProviderFailureKind.TIMEOUT
        statusCode == 429 ->
            if (isQuotaExhausted(message)) ProviderFailureKind.QUOTA else ProviderFailureKind.RATE_LIMIT
        statusCode in 500..599 -> ProviderFailureKind.SERVER
        statusCode > 0 -> ProviderFailureKind.OTHER
        // No status at all: the transport never got that far.
        isTimeoutMessage(message) -> ProviderFailureKind.TIMEOUT
        else -> ProviderFailureKind.CONNECT_FAILED
    }

    fun isQuotaExhausted(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase()
        return quotaMarkers.any { lower.contains(it) }
    }

    private fun isTimeoutMessage(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        val lower = message.lowercase()
        return lower.contains("timeout") ||
            lower.contains("timed out") ||
            lower.contains("超时") ||
            lower.contains("interrupted io")
    }
}
