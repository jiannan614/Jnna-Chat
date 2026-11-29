package uk.jnna.chat.ui.chat.message

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase28UiSourceContractTest {
    @Test
    fun `direct dots require no LazyColumn or window coordinate owner`() {
        val list = source("uk/jnna/chat/ui/chat/MessageList.kt")
        val assistant = messageSource("AssistantMessageContent.kt") + messageSource("AssistantInlineActivity.kt")
        val retry = messageSource("RetryActivityIndicator.kt")
        val follower = File(
            mainSourceRoot(),
            "uk/jnna/chat/ui/chat/message/InlineActivityDotFollower.kt",
        )

        assertFalse(follower.exists())
        assertFalse(list.contains("dotOverlayState"))
        assertFalse(list.contains("LocalInlineActivityDotOverlayState"))
        assertFalse(list.contains("InlineActivityDotFollower("))
        assertFalse(assistant.contains("localPositionOf(markerCoordinates"))
        assertFalse(assistant.contains("positionInWindow"))
        assertTrue(assistant.contains("GenerationActivityDot()"))
        assertTrue(assistant.contains("clip = false"))
        assertTrue(retry.contains("GenerationActivityDot("))
        assertTrue(retry.contains("clip = false"))
    }

    @Test
    fun `user bubble and Select Text share exact user-body line height`() {
        val type = source("uk/jnna/chat/ui/theme/Type.kt")
        val userBubble = messageSource("UserMessageBubble.kt")
        val detail = messageSource("SegmentDetailSheet.kt")

        // 2026-11-27 v3: user and assistant body are both 16/24 — the voices differ by alignment
        // and bubble, not by size. Both surfaces render the single ChatType.userBody declaration,
        // and Type.kt must not keep the superseded 18/27 pair anywhere.
        val userBodyBlock = type
            .substringAfter("val userBody get() = TextStyle(")
            .substringBefore(")")
        assertTrue(userBodyBlock.contains("fontSize = 16.sp"))
        assertTrue(userBodyBlock.contains("lineHeight = 24.sp"))
        // Scoped to the token: 18sp still legitimately exists in the Thai heading style.
        assertFalse(userBodyBlock.contains("18.sp"))
        assertFalse(userBodyBlock.contains("27.sp"))
        assertTrue(type.contains(
            "fontSize = 16.sp, lineHeight = 24.sp"
        ))
        assertTrue(userBubble.contains("style = ChatType.userBody"))
        assertTrue(detail.contains("style = ChatType.userBody"))
        assertFalse(userBubble.contains("lineHeight ="))
        assertFalse(detail.contains("ChatType.userBody.copy(fontSize"))
        assertFalse(detail.contains(
            "ChatType.userBody.copy(fontSize = 14.sp, lineHeight ="
        ))
    }

    private fun messageSource(name: String): String =
        source("uk/jnna/chat/ui/chat/message/$name")

    private fun source(relative: String): String =
        File(mainSourceRoot(), relative).readText()

    private fun mainSourceRoot(): File = locate("app/src/main/java")

    private fun locate(relative: String): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            File(directory, relative).takeIf(File::isDirectory)?.let { return it }
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relative")
    }
}
