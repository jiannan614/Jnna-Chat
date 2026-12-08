package uk.jnna.chat.viewmodel

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.data.ImageGenerationUsage
import uk.jnna.chat.data.ModelImageCapabilityResolver

/**
 * Pre-admission cost gate for image models (§3.4, §13.2 B2).
 *
 * Kept in its own file so `MessageGenerationController` only calls one function and stays under
 * the source-size cap. The check is read-only: it refuses a send whose model would spend beyond the
 * daily cap *before* the request is issued, while the authoritative charge happens in
 * [ImageGenerationUsage.tryConsume] right where the request is dispatched.
 *
 * @return null when [modelId] is a text model — nothing to gate, the send proceeds unchanged.
 */
internal suspend fun admitImageSend(
    context: Context,
    modelId: String,
    requested: Int = ImageGenerationQuota.DEFAULT_IMAGES_PER_REQUEST,
): ImageGenerationQuota.Verdict? {
    if (!ModelImageCapabilityResolver.isImageModel(modelId)) return null
    return ImageGenerationUsage(context).peek(requested)
}

/** User-facing reason for a refused image request. */
internal fun imageQuotaMessage(
    context: Context,
    verdict: ImageGenerationQuota.Verdict.Rejected,
): String = when (verdict.reason) {
    ImageGenerationQuota.Rejection.DAILY_LIMIT_REACHED -> context.getString(
        R.string.image_gen_quota_daily_reached,
        ImageGenerationQuota.MAX_IMAGES_PER_DAY,
    )
    ImageGenerationQuota.Rejection.RUN_LIMIT_REACHED -> context.getString(
        R.string.image_gen_quota_run_reached,
        ImageGenerationQuota.MAX_IMAGES_PER_RUN,
    )
}
