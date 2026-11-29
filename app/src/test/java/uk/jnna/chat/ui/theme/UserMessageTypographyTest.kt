package uk.jnna.chat.ui.theme

import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class UserMessageTypographyTest {
    @Test
    fun `user message body matches the assistant body`() {
        // Owner's v3 call (2026-11-27, supersedes the 18/27 split of the same day): the two
        // voices are separated by alignment and bubble, not by size. Both are 16/24 — if this
        // test starts failing, someone has re-introduced a size difference on one side only.
        assertEquals(16.sp, ChatType.userBody.fontSize)
        assertEquals(24.sp, ChatType.userBody.lineHeight)
        assertEquals(16.sp, ChatType.body.fontSize)
        assertEquals(24.sp, ChatType.body.lineHeight)
    }
}
