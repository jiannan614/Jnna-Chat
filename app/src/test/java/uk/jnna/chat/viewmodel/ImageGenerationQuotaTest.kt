package uk.jnna.chat.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenerationQuotaTest {

    @Test
    fun `a default request is allowed with one image`() {
        val verdict = ImageGenerationQuota.evaluate()

        assertTrue(verdict is ImageGenerationQuota.Verdict.Allowed)
        assertEquals(1, (verdict as ImageGenerationQuota.Verdict.Allowed).granted)
    }

    @Test
    fun `a request count above the per-request ceiling is clamped, not rejected`() {
        val verdict = ImageGenerationQuota.evaluate(requested = 99)

        assertTrue(verdict is ImageGenerationQuota.Verdict.Allowed)
        assertEquals(
            ImageGenerationQuota.MAX_IMAGES_PER_REQUEST,
            (verdict as ImageGenerationQuota.Verdict.Allowed).granted,
        )
    }

    @Test
    fun `a non-positive count becomes one instead of a free request`() {
        assertEquals(1, ImageGenerationQuota.clampRequestCount(0))
        assertEquals(1, ImageGenerationQuota.clampRequestCount(-5))
    }

    @Test
    fun `the run cap narrows what a request may take`() {
        val verdict = ImageGenerationQuota.evaluate(
            requested = 4,
            runImagesSoFar = ImageGenerationQuota.MAX_IMAGES_PER_RUN - 1,
        )

        assertTrue(verdict is ImageGenerationQuota.Verdict.Allowed)
        assertEquals(1, (verdict as ImageGenerationQuota.Verdict.Allowed).granted)
    }

    @Test
    fun `an exhausted run is rejected and reports what the day still has`() {
        val verdict = ImageGenerationQuota.evaluate(runImagesSoFar = ImageGenerationQuota.MAX_IMAGES_PER_RUN)

        assertTrue(verdict is ImageGenerationQuota.Verdict.Rejected)
        verdict as ImageGenerationQuota.Verdict.Rejected
        assertEquals(ImageGenerationQuota.Rejection.RUN_LIMIT_REACHED, verdict.reason)
        assertEquals(ImageGenerationQuota.MAX_IMAGES_PER_DAY, verdict.remainingToday)
    }

    @Test
    fun `an exhausted day wins over the run and reports zero remaining`() {
        val verdict = ImageGenerationQuota.evaluate(
            runImagesSoFar = ImageGenerationQuota.MAX_IMAGES_PER_RUN,
            dayImagesSoFar = ImageGenerationQuota.MAX_IMAGES_PER_DAY,
        )

        assertTrue(verdict is ImageGenerationQuota.Verdict.Rejected)
        verdict as ImageGenerationQuota.Verdict.Rejected
        assertEquals(ImageGenerationQuota.Rejection.DAILY_LIMIT_REACHED, verdict.reason)
        assertEquals(0, verdict.remainingToday)
    }

    @Test
    fun `the day narrows a request that the run would still allow`() {
        val verdict = ImageGenerationQuota.evaluate(
            requested = 3,
            dayImagesSoFar = ImageGenerationQuota.MAX_IMAGES_PER_DAY - 2,
        )

        assertTrue(verdict is ImageGenerationQuota.Verdict.Allowed)
        assertEquals(2, (verdict as ImageGenerationQuota.Verdict.Allowed).granted)
    }

    @Test
    fun `remaining counters never go negative`() {
        assertEquals(0, ImageGenerationQuota.remainingToday(999))
        assertEquals(0, ImageGenerationQuota.remainingInRun(999))
    }
}
