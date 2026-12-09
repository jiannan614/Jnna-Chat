package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.video.VideoGenerationClient

/**
 * Design decision: the clip length the next video request will carry.
 *
 * The length is a pass-through by design, which is only worth anything if the user can type one —
 * otherwise every clip is the default and "the vendor decides" is a claim about a value nobody can
 * change. This holder is the door: the confirmation dialog writes it, the generation path reads it.
 *
 * In-memory on purpose. The length is a per-request choice made in a dialog that is shown for every
 * video, so persisting it would only make a stale value come back as a surprise. It is written
 * before the submission is re-issued, in the same process, so there is no race to lose.
 *
 * The only validation is integer shaping ([parse]): digits and nothing else. A length outside
 * [VideoGenerationClient.MIN_SECONDS]..[VideoGenerationClient.MAX_SECONDS] is **not** refused here —
 * it goes to the vendor, whose 4xx says what that endpoint actually accepts.
 */
object VideoSecondsSelection {

    @Volatile
    var seconds: Int = VideoGenerationClient.DEFAULT_SECONDS
        private set

    /** Records the user's choice; a value that is not a positive integer leaves the last one alone. */
    fun choose(value: Int) {
        if (value < 0) return
        seconds = value
    }

    /**
     * Shapes typed text to an integer: digits only, at most four of them (nobody renders a
     * four-digit clip, and an unbounded field is a paste accident waiting to be billed).
     *
     * @return the parsed value, or null when the text is not a number — the caller keeps the
     *   previous choice rather than silently substituting a default.
     */
    fun parse(text: String): Int? {
        val digits = text.filter(Char::isDigit).take(4)
        if (digits.isEmpty()) return null
        return digits.toIntOrNull()
    }

    /** The text the dialog should start from. */
    fun currentText(): String = seconds.toString()
}
