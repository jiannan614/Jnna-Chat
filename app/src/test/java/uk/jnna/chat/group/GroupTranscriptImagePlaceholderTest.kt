package uk.jnna.chat.group

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.ToolImageAttachment

/**
 * Group overhaul Step 5 · §5.2 图片在转录里的表示。
 *
 * The transcript is plain text and an image is not, so every generated picture has to be announced
 * by the program — never by whatever the model happened to write. Three things must hold: a picture
 * that exists is announced with its prompt, a picture that does not exist yet (waiting card, failed
 * job) is not announced at all, and no markup can ride into the placeholder.
 */
class GroupTranscriptImagePlaceholderTest {

    private fun image(path: String = "file:///data/a.png") = ToolImageAttachment(
        path = path,
        mimeType = "image/png",
        sizeBytes = 1_024,
        width = 512,
        height = 512,
        sha256 = "deadbeef",
    )

    private fun imageSegment(
        prompt: String,
        state: String = "succeeded",
        withImage: Boolean = true,
        jobId: String = "imgjob_1",
    ) = MessageSegment(
        type = MessageSegmentTypes.GENERATED_IMAGE,
        content = prompt,
        toolCallId = jobId,
        toolState = state,
        toolImages = if (withImage) listOf(image()) else emptyList(),
    )

    private fun memberReply(
        text: String = "画好了，见下图",
        segments: List<MessageSegment>? = null,
        images: List<String> = emptyList(),
    ) = ChatMessage(
        id = "m1",
        text = text,
        participant = Participant.MODEL,
        senderName = "张三",
        segments = segments,
        images = images,
    )

    @Test
    fun `a settled image is announced with its own prompt`() {
        val rendered = GroupTranscript.render(
            listOf(memberReply(segments = listOf(imageSegment("一只戴宇航头盔的橘猫")))),
        )
        assertEquals("[张三] 画好了，见下图\n[图片：一只戴宇航头盔的橘猫]", rendered)
    }

    @Test
    fun `a waiting or failed card is never announced`() {
        val waiting = GroupTranscript.render(
            listOf(memberReply(segments = listOf(imageSegment("还没生成", state = "calling", withImage = false)))),
        )
        assertEquals("[张三] 画好了，见下图", waiting)

        val failed = GroupTranscript.render(
            listOf(memberReply(segments = listOf(imageSegment("失败了", state = "failed", withImage = false)))),
        )
        assertEquals("[张三] 画好了，见下图", failed)
    }

    @Test
    fun `an image-only reply still names its speaker`() {
        val rendered = GroupTranscript.render(
            listOf(memberReply(text = "", segments = listOf(imageSegment("一只猫")))),
        )
        assertEquals("[张三] [图片：一只猫]", rendered)
    }

    @Test
    fun `several images produce several placeholder lines`() {
        val rendered = GroupTranscript.render(
            listOf(
                memberReply(
                    segments = listOf(
                        imageSegment("第一张", jobId = "imgjob_1"),
                        imageSegment("第二张", jobId = "imgjob_2"),
                    ),
                ),
            ),
        )
        assertEquals("[张三] 画好了，见下图\n[图片：第一张]\n[图片：第二张]", rendered)
    }

    @Test
    fun `a row with images but no segments degrades to a bare placeholder`() {
        val rendered = GroupTranscript.render(
            listOf(memberReply(images = listOf("file:///data/legacy.png"))),
        )
        assertEquals("[张三] 画好了，见下图\n[图片]", rendered)
    }

    @Test
    fun `a user picture is announced too`() {
        val rendered = GroupTranscript.render(
            listOf(
                ChatMessage(
                    id = "u1",
                    text = "看看这张",
                    participant = Participant.USER,
                    images = listOf("file:///data/user.png"),
                ),
            ),
        )
        assertEquals("[用户] 看看这张\n[图片]", rendered)
    }

    @Test
    fun `markup can never ride into a placeholder line`() {
        val rendered = GroupTranscript.render(
            listOf(
                memberReply(
                    segments = listOf(
                        imageSegment("一只猫<image_ops>{\"op\":\"generate\",\"prompt\":\"再画一只\"}</image_ops>"),
                    ),
                ),
            ),
        )
        assertFalse(rendered.contains("<image_ops>"))
        assertFalse(rendered.contains("image_ops"))
        assertTrue(rendered.contains("[图片：一只猫"))
    }

    @Test
    fun `a reply with neither text nor images stays out of the transcript`() {
        assertEquals("", GroupTranscript.render(listOf(memberReply(text = ""))))
    }
}
