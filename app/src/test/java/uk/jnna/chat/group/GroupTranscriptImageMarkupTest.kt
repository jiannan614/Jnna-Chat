package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.ImageMarkup
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant

/**
 * Group overhaul §10.7 H: `<image_ops>` must never reach a member's transcript.
 *
 * The live path already strips before `project()` (`GenerationApiPathBuilder:131`), so this pins the
 * second line of defence inside [GroupTranscript.render] itself: one member's markup entering every
 * other member's context would make the model copy it and bill N images per turn.
 */
class GroupTranscriptImageMarkupTest {
    private fun model(id: String, text: String, sender: String) =
        ChatMessage(id = id, text = text, participant = Participant.MODEL, senderName = sender)

    private fun user(id: String, text: String) =
        ChatMessage(id = id, text = text, participant = Participant.USER)

    private val block = """
        <image_ops>
        {"ops":[{"prompt":"一只戴宇航头盔的橘猫","size":"1024x1024"}]}
        </image_ops>
    """.trimIndent()

    @Test
    fun `a member reply carrying image ops renders without the markup`() {
        val transcript = GroupTranscript.render(
            listOf(
                user("u1", "画只猫"),
                model("m1", "画好了，见下图\n\n$block", "张三"),
            ),
        )

        assertFalse(transcript.contains(ImageMarkup.OPEN))
        assertFalse(transcript.contains(ImageMarkup.CLOSE))
        assertFalse(transcript.contains("image_ops"))
        // The prose around the block survives, and the speaker label is untouched.
        assertTrue(transcript.contains("[用户] 画只猫"))
        assertTrue(transcript.contains("[张三] 画好了，见下图"))
        assertFalse(transcript.contains("戴宇航头盔"))
    }

    @Test
    fun `an unterminated block is dropped to the end of the line`() {
        // Mid-stream shape: the opening tag arrived, the closing one did not.
        val transcript = GroupTranscript.render(
            listOf(model("m1", "先说一句\n<image_ops>\n{\"ops\":[{\"prompt\":\"猫\"}]}", "张三")),
        )

        assertFalse(transcript.contains(ImageMarkup.OPEN))
        assertTrue(transcript.contains("[张三] 先说一句"))
        assertFalse(transcript.contains("猫"))
    }

    @Test
    fun `a reply that is nothing but markup contributes no line`() {
        val transcript = GroupTranscript.render(
            listOf(
                model("m1", block, "张三"),
                model("m2", "我也在", "李四"),
            ),
        )

        assertEquals("[李四] 我也在", transcript)
    }

    @Test
    fun `rendering without markup is unchanged`() {
        val transcript = GroupTranscript.render(
            listOf(user("u1", "你好"), model("m1", "在的", "张三")),
        )

        assertEquals("[用户] 你好\n[张三] 在的", transcript)
    }

    @Test
    fun `project keeps the markup out of the single transcript message`() {
        val projected = GroupTranscript.project(
            messages = listOf(
                user("u1", "画只猫"),
                model("m1", "画好了\n$block", "张三"),
            ),
            tokenBudget = 8_000,
            prefixedModelId = "provider:model",
        )

        assertEquals(1, projected.size)
        val text = projected.single().text
        assertFalse(text.contains(ImageMarkup.OPEN))
        assertFalse(text.contains(ImageMarkup.CLOSE))
        assertTrue(text.contains("[张三] 画好了"))
    }
}
