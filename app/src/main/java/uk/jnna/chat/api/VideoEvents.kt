package uk.jnna.chat.api

/**
 * Video events for the async job model (design decision).
 *
 * They live next to [StreamEvent] but in their own file: the sealed hierarchy allows subclasses in
 * the same package, and the 800-line budget of `LlmProvider.kt` is not spent on a second media
 * family.
 *
 * A video job is submit → poll → download, so a video event is only emitted once the bytes are
 * durable on disk and ownership-registered — exactly like an image event.
 */
data class VideoGenerated(
    val streamKey: String,
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Vendor-reported duration when it sends one; null is honest, zero would not be. */
    val durationSeconds: Double? = null,
    val index: Int = 0,
) : StreamEvent()

/** Heartbeat of a job that is still polling; the UI shows elapsed time, never a fake percentage. */
data class VideoProgress(
    val streamKey: String,
    val elapsedMs: Long,
    /** Vendor status word (`queued` / `in_progress` / …) when the poll response carries one. */
    val status: String? = null,
) : StreamEvent()

/**
 * A job that outlived the local poll ceiling (design decision, 2026-12-09).
 *
 * This is deliberately **not** an error. A long clip legitimately takes longer than any ceiling a
 * phone can afford to hold open, and the vendor is still working on it — calling that a failure
 * tells the user their money is gone and invites them to resubmit, which bills them twice. The
 * job id and poll URL travel with the event so the card can keep the job and a later pass can
 * check on it once. Only a vendor-reported error is a failure.
 */
data class VideoJobUnsettled(
    val streamKey: String,
    val jobId: String,
    /** [uk.jnna.chat.api.video.VideoVendor] name; a string so the event stays package-independent. */
    val vendor: String,
    val pollUrl: String,
    val modelId: String,
    val elapsedMs: Long,
    val status: String? = null,
) : StreamEvent()

