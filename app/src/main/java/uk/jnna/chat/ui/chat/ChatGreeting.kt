package uk.jnna.chat.ui.chat

import androidx.annotation.StringRes
import uk.jnna.chat.R

/**
 * Greeting shown on an empty conversation.
 *
 * The screen used to print "Welcome to Jnna" regardless of the clock. A greeting that matches the
 * hour reads like the app noticed you opened it; the boundaries are deliberately coarse (three
 * daytime bands plus a late-night one) so the text never feels like it is guessing.
 */
@StringRes
internal fun greetingResForHour(hour: Int): Int = when (hour.coerceIn(0, 23)) {
    in 5..10 -> R.string.greeting_morning
    in 11..17 -> R.string.greeting_afternoon
    in 18..22 -> R.string.greeting_evening
    else -> R.string.greeting_late_night
}
