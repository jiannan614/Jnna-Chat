package uk.jnna.chat.viewmodel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uk.jnna.chat.data.ModelVideoCapabilityResolver

/**
 * Design decision: video is always confirmed first — there is no "allow without asking" switch for it.
 *
 * The gate runs before anything is frozen or sent, so declining leaves the composer exactly as it
 * was and nothing is spent. Confirming re-submits the **exact** request the user already typed
 * (same text, same attachments), and the bypass is armed for that one call only — a second video in
 * the same conversation is confirmed again.
 *
 * A clip is a multi-minute job billed on the user's own key and usually costs many times a picture,
 * which is why this gate cannot be turned off the way the image bridge's "allow" mode can.
 */
internal class VideoSendConfirmationGate {

    private val _pending = MutableStateFlow<VideoSendConfirmation?>(null)
    val pending: StateFlow<VideoSendConfirmation?> = _pending.asStateFlow()

    private var armed = false

    /** Returns true when the submission may proceed. */
    fun gate(
        target: ForegroundSendTarget,
        text: String,
        attachmentIds: List<String>,
    ): Boolean {
        if (armed) {
            armed = false
            return true
        }
        if (!ModelVideoCapabilityResolver.isVideoModel(target.modelId)) return true
        _pending.value = VideoSendConfirmation(
            ownerId = target.ownerId,
            text = text,
            attachmentIds = attachmentIds,
            modelId = target.modelId,
        )
        return false
    }

    /**
     * The user pressed "generate": hands the stored request back so the caller can submit it, with
     * the bypass armed for exactly one submission.
     */
    fun confirm(): VideoSendConfirmation? {
        val request = _pending.value ?: return null
        _pending.value = null
        armed = true
        return request
    }

    /** The user declined: nothing is sent and nothing is spent. */
    fun dismiss() {
        _pending.value = null
    }
}
