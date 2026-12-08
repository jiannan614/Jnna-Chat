package uk.jnna.chat.viewmodel

/**
 * Cost gates for image generation (§3.4, §13.6 C1).
 *
 * Pure policy: no IO and no Android types, so the numbers are unit-testable and both entry points
 * — the direct image-model path and the §10 markup bridge — evaluate the same rules.
 *
 * Three independent limits, because a BYOK image call is billed per image:
 * - one request may ask for at most [MAX_IMAGES_PER_REQUEST] images (default
 *   [DEFAULT_IMAGES_PER_REQUEST]);
 * - one Run may accumulate at most [MAX_IMAGES_PER_RUN] images;
 * - one local day may accumulate at most [MAX_IMAGES_PER_DAY] images.
 *
 * A rejection always means "do not issue the request": the caller must not spend.
 */
object ImageGenerationQuota {

    /** What a single request asks for unless the caller says otherwise. */
    const val DEFAULT_IMAGES_PER_REQUEST = 1

    /** Hard ceiling for one request, whatever the caller asks for. */
    const val MAX_IMAGES_PER_REQUEST = 4

    /** Hard ceiling for one Run (a Run may issue more than one image request). */
    const val MAX_IMAGES_PER_RUN = 4

    /** Hard ceiling for one local day. Survives a process restart through [uk.jnna.chat.data.ImageGenerationUsage]. */
    const val MAX_IMAGES_PER_DAY = 20

    /** Why a request was refused. */
    enum class Rejection {
        RUN_LIMIT_REACHED,
        DAILY_LIMIT_REACHED,
    }

    /** Outcome of evaluating a request against the three limits. */
    sealed interface Verdict {
        /**
         * [granted] is what the caller may request. It is never above [MAX_IMAGES_PER_REQUEST],
         * and it is narrowed further by what the Run and the day still have left.
         */
        data class Allowed(val granted: Int) : Verdict

        /** Nothing may be requested. [remainingToday] is what the day still has left (0 when the day is spent). */
        data class Rejected(val reason: Rejection, val remainingToday: Int) : Verdict
    }

    /** Clamps a requested count into `1..`[MAX_IMAGES_PER_REQUEST]; 0 or negative becomes 1. */
    fun clampRequestCount(requested: Int): Int =
        requested.coerceIn(1, MAX_IMAGES_PER_REQUEST)

    /** Images the day still allows after [dayImagesSoFar]; never negative. */
    fun remainingToday(dayImagesSoFar: Int): Int =
        (MAX_IMAGES_PER_DAY - dayImagesSoFar).coerceAtLeast(0)

    /** Images the Run still allows after [runImagesSoFar]; never negative. */
    fun remainingInRun(runImagesSoFar: Int): Int =
        (MAX_IMAGES_PER_RUN - runImagesSoFar).coerceAtLeast(0)

    /**
     * Evaluates [requested] against the Run and day ledgers without changing either.
     *
     * The day wins over the Run: when both are exhausted the reason is
     * [Rejection.DAILY_LIMIT_REACHED], because that is the message the user can act on.
     */
    fun evaluate(
        requested: Int = DEFAULT_IMAGES_PER_REQUEST,
        runImagesSoFar: Int = 0,
        dayImagesSoFar: Int = 0,
    ): Verdict {
        val remainingDay = remainingToday(dayImagesSoFar)
        val remainingRun = remainingInRun(runImagesSoFar)
        return when {
            remainingDay <= 0 -> Verdict.Rejected(Rejection.DAILY_LIMIT_REACHED, 0)
            remainingRun <= 0 -> Verdict.Rejected(Rejection.RUN_LIMIT_REACHED, remainingDay)
            else -> Verdict.Allowed(
                granted = minOf(clampRequestCount(requested), remainingRun, remainingDay),
            )
        }
    }
}
