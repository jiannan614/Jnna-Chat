package uk.jnna.chat.viewmodel

/**
 * One video submission waiting for the user's yes (design decision).
 *
 * The exact request is carried, not a flag: confirming must send the same text and attachments the
 * user already typed, never "whatever is in the composer by the time they answer".
 */
data class VideoSendConfirmation(
    val ownerId: String,
    val text: String,
    val attachmentIds: List<String>,
    val modelId: String,
)
