package uk.jnna.chat.data

/** Message containers either wrap each turn in a rounded box or sit transparent on the backdrop. */
internal const val MESSAGE_BUBBLE_BUBBLE = "bubble"
internal const val MESSAGE_BUBBLE_PLAIN = "plain"
/** The user's turns keep their container; the answer sits straight on the backdrop. */
internal const val MESSAGE_BUBBLE_USER_ONLY = "user_only"

enum class MessageBubbleStyle {
    BUBBLE,
    PLAIN,
    USER_ONLY;

    companion object {
        /** Unknown or missing values fall back to the boxed look, which is the default design. */
        fun fromStored(value: String?): MessageBubbleStyle = when (value) {
            MESSAGE_BUBBLE_PLAIN -> PLAIN
            MESSAGE_BUBBLE_USER_ONLY -> USER_ONLY
            else -> BUBBLE
        }
    }
}
