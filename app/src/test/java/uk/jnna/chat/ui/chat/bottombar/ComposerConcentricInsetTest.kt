package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Composer geometry after the full-screen expand mode was removed: one panel, a 42 dp control row,
 * a third-of-the-window height cap, and the same inset for text and controls.
 */
class ComposerConcentricInsetTest {
    @Test fun controlsKeepTheirSizeAndInset() {
        assertEquals(28.dp, CHAT_BOTTOM_BAR_OUTER_RADIUS)
        assertEquals(42.dp, COMPOSER_CONTROL_HEIGHT)
        assertEquals(10.dp, COMPOSER_CONTROLS_INSET)
    }

    @Test fun textAndControlsShareTheCornerInset() {
        assertEquals(18.dp, COMPOSER_CORNER_CONTENT_INSET)
        assertEquals(18.dp, COMPOSER_TEXT_START_INSET)
        assertEquals(12.dp, COMPOSER_TEXT_TOP_INSET)
        assertEquals(16.dp, COMPOSER_TEXT_CONTROLS_GAP)

        val layout = source("ChatComposerLayout.kt")
        assertTrue(
            layout.contains(
                "padding(start = COMPOSER_HOST_SIDE_PADDING, end = COMPOSER_HOST_SIDE_PADDING, " +
                    "top = COMPOSER_HOST_TOP_PADDING, bottom = COMPOSER_CONTROLS_INSET)",
            ),
        )
        assertTrue(layout.contains("start = COMPOSER_TEXT_START_INSET - COMPOSER_HOST_SIDE_PADDING,"))
        assertTrue(layout.contains("top = COMPOSER_TEXT_TOP_INSET - COMPOSER_HOST_TOP_PADDING,"))
        assertTrue(layout.contains("bottom = COMPOSER_TEXT_CONTROLS_GAP - CONTROLS_ROW_TOP_PADDING,"))
        assertTrue(layout.contains("padding(top = CONTROLS_ROW_TOP_PADDING, start ="))
        // The draft is capped at a third of the window and scrolls inside the field past that.
        assertTrue(layout.contains("COMPOSER_MAX_SCREEN_FRACTION = 3"))
        assertTrue(layout.contains("windowHeightPx / COMPOSER_MAX_SCREEN_FRACTION"))
        assertTrue(layout.contains("TextFieldLineLimits.MultiLine(1, Int.MAX_VALUE)"))
        // The expand affordance and its state machine are gone; reintroducing either is a regression.
        assertFalse(layout.contains("EXPAND_BUTTON"))
        assertFalse(layout.contains("onExpand"))
        assertFalse(source("ChatBottomBar.kt").contains("COMPOSER_EXPAND_BUTTON_SIZE"))
        assertEquals(1, countOccurrences(layout.readText(), "TextField("))

        assertTrue(source("ComposerSendButton.kt").contains("Modifier.size(COMPOSER_CONTROL_HEIGHT)"))
        assertTrue(source("ChatBottomBarComponents.kt").contains(".height(COMPOSER_CONTROL_HEIGHT)"))
    }

    private fun source(name: String): File = listOf("src/main/java", "app/src/main/java")
        .map { File(it, "uk/jnna/chat/ui/chat/bottombar/$name") }
        .first { it.isFile }

    private fun File.contains(text: String): Boolean = readText().contains(text)

    private fun countOccurrences(text: String, needle: String): Int =
        text.windowed(needle.length).count { it == needle }
}
