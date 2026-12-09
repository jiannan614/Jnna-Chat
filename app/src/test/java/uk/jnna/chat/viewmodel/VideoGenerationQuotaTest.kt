package uk.jnna.chat.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design decision: the video gate, its resume arguments and its mandatory confirmation.
 *
 * These are pure units on purpose — the parts that decide whether the user's money moves must be
 * testable without a socket, a clock or a DataStore.
 */
class VideoGenerationQuotaTest {

    @Test
    fun `the day is refused before anything is submitted`() {
        val verdict = VideoGenerationQuota.evaluate(dayVideosSoFar = 20, dailyCap = 20)
        assertTrue(verdict is VideoGenerationQuota.Verdict.Rejected)
        assertEquals(
            VideoGenerationQuota.Rejection.DAILY_LIMIT_REACHED,
            (verdict as VideoGenerationQuota.Verdict.Rejected).reason,
        )
    }

    @Test
    fun `one run may start one clip`() {
        assertTrue(VideoGenerationQuota.evaluate(runVideosSoFar = 0) is VideoGenerationQuota.Verdict.Allowed)
        val second = VideoGenerationQuota.evaluate(runVideosSoFar = 1)
        assertTrue(second is VideoGenerationQuota.Verdict.Rejected)
        assertEquals(
            VideoGenerationQuota.Rejection.RUN_LIMIT_REACHED,
            (second as VideoGenerationQuota.Verdict.Rejected).reason,
        )
    }

    @Test
    fun `the day wins over the run when both are spent`() {
        val verdict = VideoGenerationQuota.evaluate(runVideosSoFar = 1, dayVideosSoFar = 20, dailyCap = 20)
        assertEquals(
            VideoGenerationQuota.Rejection.DAILY_LIMIT_REACHED,
            (verdict as VideoGenerationQuota.Verdict.Rejected).reason,
        )
    }

    @Test
    fun `the user's own cap is honoured and clamped`() {
        assertEquals(3, VideoGenerationQuota.clampDailyCap(3))
        assertEquals(
            VideoGenerationQuota.MIN_VIDEOS_PER_DAY,
            VideoGenerationQuota.clampDailyCap(0),
        )
        assertEquals(
            VideoGenerationQuota.MAX_CONFIGURABLE_VIDEOS_PER_DAY,
            VideoGenerationQuota.clampDailyCap(10_000),
        )
        // A user who raised the cap is not silently held to the default.
        assertTrue(
            VideoGenerationQuota.evaluate(dayVideosSoFar = 25, dailyCap = 50)
                is VideoGenerationQuota.Verdict.Allowed,
        )
    }

    @Test
    fun `remaining never goes negative`() {
        assertEquals(0, VideoGenerationQuota.remainingToday(dayVideosSoFar = 99, dailyCap = 20))
    }
}

class VideoResumeArgsTest {

    @Test
    fun `a round trip keeps everything a resume needs`() {
        val encoded = VideoResumeArgs.encode(
            vendor = uk.jnna.chat.api.video.VideoVendor.GOOGLE,
            pollUrl = "https://example.invalid/operations/abc",
            modelId = "Google:veo-3.1-generate-001",
        )
        val decoded = requireNotNull(VideoResumeArgs.decode(encoded))
        assertEquals(uk.jnna.chat.api.video.VideoVendor.GOOGLE, decoded.vendor)
        assertEquals("https://example.invalid/operations/abc", decoded.pollUrl)
        assertEquals("Google:veo-3.1-generate-001", decoded.modelId)
    }

    @Test
    fun `an unreadable card is left alone rather than guessed at`() {
        assertNull(VideoResumeArgs.decode(null))
        assertNull(VideoResumeArgs.decode(""))
        assertNull(VideoResumeArgs.decode("not json"))
        assertNull(VideoResumeArgs.decode("""{"vendor":"NOT_A_VENDOR","pollUrl":"x","modelId":"y"}"""))
        assertNull(VideoResumeArgs.decode("""{"vendor":"OPENAI","pollUrl":"","modelId":"y"}"""))
        assertNull(VideoResumeArgs.decode("""{"vendor":"OPENAI","pollUrl":"x"}"""))
    }
}

class VideoSendConfirmationGateTest {

    private fun target(modelId: String) = ForegroundSendTarget(
        // The invariants: a non-new-chat owner id *is* the conversation id.
        ownerId = "conversation",
        conversationId = "conversation",
        runId = "run",
        wasNewChat = false,
        newChatEntryId = null,
        modelId = modelId,
    )

    @Test
    fun `a video send is held until the user says yes`() {
        val gate = VideoSendConfirmationGate()
        assertFalse(gate.gate(target("OpenAI:sora-2"), "a red bicycle", listOf("a1")))
        val pending = requireNotNull(gate.pending.value)
        assertEquals("a red bicycle", pending.text)
        assertEquals(listOf("a1"), pending.attachmentIds)
    }

    @Test
    fun `a chat send is never held`() {
        val gate = VideoSendConfirmationGate()
        assertTrue(gate.gate(target("OpenAI:gpt-6.2-astra"), "hello", emptyList()))
        assertNull(gate.pending.value)
    }

    @Test
    fun `confirming lets exactly one submission through`() {
        val gate = VideoSendConfirmationGate()
        assertFalse(gate.gate(target("OpenAI:sora-2"), "clip", emptyList()))
        assertEquals("clip", requireNotNull(gate.confirm()).text)
        assertNull("the dialog must be gone once confirmed", gate.pending.value)
        assertTrue("the confirmed submission proceeds", gate.gate(target("OpenAI:sora-2"), "clip", emptyList()))
        // The bypass is one-shot: a second video is confirmed again.
        assertFalse(gate.gate(target("OpenAI:sora-2"), "clip 2", emptyList()))
    }

    @Test
    fun `declining spends nothing and keeps the composer`() {
        val gate = VideoSendConfirmationGate()
        assertFalse(gate.gate(target("OpenAI:sora-2"), "clip", emptyList()))
        gate.dismiss()
        assertNull(gate.pending.value)
        // Nothing was armed, so the next attempt is confirmed again.
        assertFalse(gate.gate(target("OpenAI:sora-2"), "clip", emptyList()))
    }
}
