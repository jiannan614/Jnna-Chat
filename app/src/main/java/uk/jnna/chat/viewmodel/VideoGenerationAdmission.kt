package uk.jnna.chat.viewmodel

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.data.ModelVideoCapabilityResolver
import uk.jnna.chat.data.VideoGenerationSettings
import uk.jnna.chat.data.VideoGenerationUsage

/**
 * Pre-admission cost gate for video models (design decision).
 *
 * Read-only, exactly like the image admission: it refuses a send that would spend past the daily
 * cap *before* anything is submitted, while the authoritative charge happens in
 * [VideoGenerationUsage.tryConsume] where the job is actually dispatched.
 *
 * @return null when [modelId] is not a video model — nothing to gate, the send proceeds unchanged.
 */
internal suspend fun admitVideoSend(
    context: Context,
    modelId: String,
): VideoGenerationQuota.Verdict? {
    if (!ModelVideoCapabilityResolver.isVideoModel(modelId)) return null
    val cap = VideoGenerationSettings(context).dailyCapNow()
    return VideoGenerationUsage(context).peek(dailyCap = cap)
}

/** User-facing reason for a refused video request. */
internal fun videoQuotaMessage(
    context: Context,
    verdict: VideoGenerationQuota.Verdict.Rejected,
    dailyCap: Int,
): String = when (verdict.reason) {
    VideoGenerationQuota.Rejection.DAILY_LIMIT_REACHED -> context.getString(
        R.string.video_gen_quota_daily_reached,
        dailyCap,
    )

    VideoGenerationQuota.Rejection.RUN_LIMIT_REACHED -> context.getString(
        R.string.video_gen_quota_run_reached,
    )
}
