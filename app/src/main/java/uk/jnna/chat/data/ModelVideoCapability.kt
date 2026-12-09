package uk.jnna.chat.data

import uk.jnna.chat.model.ModelId

/**
 * Decides whether a selected model answers with a video.
 *
 * Deliberately a separate resolver from [ModelImageCapabilityResolver]: the two families share no
 * endpoint, and a model that is wrongly routed to a video endpoint fails with a 404 that the user
 * cannot diagnose. Nothing here can ever classify a model as a video model by accident — every
 * marker names a video family outright.
 */
object ModelVideoCapabilityResolver {

    /**
     * Curated ids, normalised to lowercase and without a provider prefix. The snapshot comes from
     * the batch document (§3 生视频行); the live `/models` list wins at runtime.
     */
    val PRESET_VIDEO_MODELS: Set<String> = setOf(
        // OpenAI
        "sora-2",
        "sora-2-pro",
        // xAI
        "grok-imagine-video-1.5",
        "grok-imagine-video",
        // Google Veo
        "veo-3.1-generate-001",
        "veo-3.1-fast-generate-001",
        "veo-3.0-generate-001",
        "veo-3.0-fast-generate-001",
        "veo-2.0-generate-001",
    )

    /** Name fragments of known video families, used only when nothing curated matched. */
    private val VIDEO_NAME_MARKERS = listOf(
        "sora-2",
        "sora-1",
        "grok-imagine-video",
        "veo-",
    )

    /** True when [modelId] answers with a video under the documented priority. */
    fun isVideoModel(modelId: String): Boolean {
        val bareName = bareModelName(modelId)
        return bareName in PRESET_VIDEO_MODELS || VIDEO_NAME_MARKERS.any { bareName.contains(it) }
    }

    /**
     * Keeps only the models that may seed a text-model default list.
     *
     * A preset's starter list must never offer a video model, otherwise picking it would send a chat
     * prompt to a job endpoint that cannot answer it.
     */
    fun textModelDefaults(modelIds: Collection<String>): List<String> =
        modelIds.filterNot { isVideoModel(it) }

    private fun bareModelName(modelId: String): String =
        ModelId.parse(modelId.trim()).modelName.trim().lowercase()
}
