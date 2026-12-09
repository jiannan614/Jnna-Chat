package uk.jnna.chat.data

/**
 * What a model is for, as far as a picker is concerned (design decision, 2026-12-09).
 *
 * The three are not interchangeable and the difference is not cosmetic: a chat model answers with
 * text, a standalone image model answers with pixels from a job endpoint, and a pure video model
 * answers with a clip from an async job. Offering a media model in the conversation picker gives the
 * user a turn with no text reply at all, which reads as a broken chat rather than as a media
 * feature.
 */
enum class ModelMediaKind {
    /** Text models, plus the chat-integrated image models whose picture arrives inside the reply. */
    CHAT,

    /** Standalone image endpoints (`images/generations`-shaped). Image config slot only. */
    IMAGE,

    /** Pure video job models. Video config slot only. */
    VIDEO,
}

/**
 * Classifies a model id into one [ModelMediaKind].
 *
 * Precedence is fixed: video beats image beats chat. Nothing here can classify an unknown id as
 * media — an unrecognised id stays [ModelMediaKind.CHAT], so adding a media family can never
 * silently remove a chat model from a picker.
 */
object ModelMediaKindResolver {

    fun kindOf(modelId: String): ModelMediaKind = when {
        ModelVideoCapabilityResolver.isVideoModel(modelId) -> ModelMediaKind.VIDEO
        ModelImageCapabilityResolver.isImageModel(modelId) &&
            !ModelImageCapabilityResolver.isChatInlineImageModel(modelId) -> ModelMediaKind.IMAGE
        else -> ModelMediaKind.CHAT
    }

    /**
     * The models the conversation picker may offer.
     *
     * A chat-integrated image model stays in: its picture arrives in the ordinary reply, so a turn
     * with it is still a conversation. Standalone image and pure video models are excluded — they
     * are reachable from their own config slots (the drawer's image / video cells).
     */
    fun chatSelectable(modelIds: Collection<String>): List<String> =
        modelIds.filter { kindOf(it) == ModelMediaKind.CHAT }

    /** The models the video config slot may offer. */
    fun videoSelectable(modelIds: Collection<String>): List<String> =
        modelIds.filter { kindOf(it) == ModelMediaKind.VIDEO }

    /** The models the image config slot may offer (standalone endpoints only). */
    fun imageSelectable(modelIds: Collection<String>): List<String> =
        modelIds.filter { kindOf(it) == ModelMediaKind.IMAGE }
}
