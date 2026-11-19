package uk.jnna.chat.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.jnna.chat.R

class ChatGreetingTest {

    @Test
    fun dayIsSplitIntoFourBands() {
        listOf(5, 8, 10).forEach { assertEquals(R.string.greeting_morning, greetingResForHour(it)) }
        listOf(11, 14, 17).forEach { assertEquals(R.string.greeting_afternoon, greetingResForHour(it)) }
        listOf(18, 21, 22).forEach { assertEquals(R.string.greeting_evening, greetingResForHour(it)) }
        listOf(23, 0, 3, 4).forEach { assertEquals(R.string.greeting_late_night, greetingResForHour(it)) }
    }

    @Test
    fun outOfRangeHoursClampInsteadOfCrashing() {
        assertEquals(R.string.greeting_late_night, greetingResForHour(-3))
        assertEquals(R.string.greeting_late_night, greetingResForHour(99))
    }
}
