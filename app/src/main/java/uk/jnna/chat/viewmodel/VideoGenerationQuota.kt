package uk.jnna.chat.viewmodel

/**
 * Cost gate for video generation (design decision, 2026-12-09).
 *
 * Pure policy, same as [ImageGenerationQuota]: no IO, no Android types, unit-testable.
 *
 * A video is not an image with more pixels — it is a multi-minute job that a vendor bills per clip,
 * and a single one costs far more than a picture. So the gate is deliberately simpler and tighter:
 *
 *  - **one clip per request**, no count parameter at all: nothing in the UI asks for several;
 *  - **one clip per Run**: a Run that already started a video may not start a second;
 *  - **a daily cap the user can change** ([MAX_VIDEOS_PER_DAY] is the default, not a law). The
 *    number is the user's money, so it belongs to them — the default only exists so that someone
 *    who never opens the setting is not exposed to a surprise bill.
 *
 * A rejection always means "do not submit": the caller must not spend.
 */
object VideoGenerationQuota {

    /** Clips a single request may ask for. One, on purpose — there is no multi-clip request. */
    const val VIDEOS_PER_REQUEST = 1

    /** Clips one Run may accumulate. */
    const val MAX_VIDEOS_PER_RUN = 1

    /** Default daily cap; the user may change it in settings (adjustable in settings). */
    const val MAX_VIDEOS_PER_DAY = 20

    /** Bounds for the user-adjustable daily cap. Zero would silently disable the feature. */
    const val MIN_VIDEOS_PER_DAY = 1
    const val MAX_CONFIGURABLE_VIDEOS_PER_DAY = 200

    /** Why a request was refused. */
    enum class Rejection {
        RUN_LIMIT_REACHED,
        DAILY_LIMIT_REACHED,
    }

    sealed interface Verdict {
        data object Allowed : Verdict

        /** Nothing may be submitted. [remainingToday] is what the day still has left. */
        data class Rejected(val reason: Rejection, val remainingToday: Int) : Verdict
    }

    /** Clamps a user-entered daily cap into the legal range. */
    fun clampDailyCap(configured: Int): Int =
        configured.coerceIn(MIN_VIDEOS_PER_DAY, MAX_CONFIGURABLE_VIDEOS_PER_DAY)

    /** Clips the day still allows after [dayVideosSoFar]; never negative. */
    fun remainingToday(dayVideosSoFar: Int, dailyCap: Int = MAX_VIDEOS_PER_DAY): Int =
        (clampDailyCap(dailyCap) - dayVideosSoFar).coerceAtLeast(0)

    /**
     * Evaluates one request against the Run and day ledgers without changing either.
     *
     * The day wins over the Run: when both are exhausted the reason is
     * [Rejection.DAILY_LIMIT_REACHED], because that is the message the user can act on.
     */
    fun evaluate(
        runVideosSoFar: Int = 0,
        dayVideosSoFar: Int = 0,
        dailyCap: Int = MAX_VIDEOS_PER_DAY,
    ): Verdict {
        val remainingDay = remainingToday(dayVideosSoFar, dailyCap)
        return when {
            remainingDay <= 0 -> Verdict.Rejected(Rejection.DAILY_LIMIT_REACHED, 0)
            runVideosSoFar >= MAX_VIDEOS_PER_RUN ->
                Verdict.Rejected(Rejection.RUN_LIMIT_REACHED, remainingDay)
            else -> Verdict.Allowed
        }
    }
}
