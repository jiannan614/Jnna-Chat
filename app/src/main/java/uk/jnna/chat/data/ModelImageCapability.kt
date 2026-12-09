package uk.jnna.chat.data

import uk.jnna.chat.model.ModelId

/** What a model can emit as its answer. A chat model is [TEXT]; an image model is [IMAGE]. */
enum class ModelOutputCapability {
    TEXT,
    IMAGE,
}

/**
 * How an image model is reached.
 *
 * The two are not interchangeable, and routing one as the other fails in a way the user cannot
 * diagnose: a standalone endpoint has no chat protocol, and a chat-integrated model answers
 * `/images/generations` with a 404.
 */
enum class ImageGenerationParadigm {
    /** A dedicated `images/generations`-shaped endpoint (OpenAI, xAI, the domestic vendors). */
    STANDALONE_ENDPOINT,

    /**
     * A chat model that answers with image parts inside its normal reply (Gemini "Nano Banana").
     * There is no separate job: the picture arrives in the stream of the turn itself.
     */
    CHAT_INLINE,
}

/** Which rule decided a model's capability — surfaced so the UI can explain an override. */
enum class ModelImageCapabilitySource {
    /** The user explicitly marked this model. */
    EXPLICIT,

    /** A curated entry in [ModelImageCapabilityResolver.PRESET_IMAGE_MODELS]. */
    PRESET,

    /** Last-resort name heuristic for an unknown id. */
    INFERRED,
}

data class ModelImageCapability(
    val output: ModelOutputCapability,
    val source: ModelImageCapabilitySource,
) {
    val isImageModel: Boolean get() = output == ModelOutputCapability.IMAGE
    val isTextModel: Boolean get() = output == ModelOutputCapability.TEXT
}

/**
 * Decides whether a selected model answers with text or with images.
 *
 * Priority is fixed and total: an explicit user choice wins, then the curated preset list, then —
 * only as a fallback for ids nobody curated — a conservative name heuristic. The heuristic can
 * only ever classify a model as [ModelOutputCapability.IMAGE] when its id names a known image
 * family; everything unrecognised stays [ModelOutputCapability.TEXT], so adding image support can
 * never reroute an existing chat model onto the image endpoint.
 */
object ModelImageCapabilityResolver {

    /**
     * Curated image-generation model ids, normalised to lowercase and without a provider prefix.
     * Kept deliberately narrow: an id that is not listed keeps text behaviour.
     */
    val PRESET_IMAGE_MODELS: Set<String> = setOf(
        // OpenAI
        "gpt-image-1",
        "gpt-image-1-mini",
        "dall-e-3",
        "dall-e-2",
        // xAI
        "grok-imagine-image",
        "grok-imagine-image-2.0",
        // Google — chat-integrated ("Nano Banana"): the picture arrives inside the chat turn.
        "imagen-3.0-generate-002",
        "imagen-4.0-generate-001",
        "gemini-2.5-flash-image",
        "gemini-3-pro-image",
        "gemini-3-pro-image-preview",
        "gemini-3.1-flash-image",
        "gemini-3.1-flash-lite-image",
        "gemini-nano-banana-2.1",
        // Volcengine Ark / Seedream
        "doubao-seedream-3-0-t2i-250415",
        "doubao-seedream-4-0-250828",
        "seedream-3.0",
        "seedream-4.0",
        // Zhipu
        "cogview-4",
        "cogview-3-flash",
        // Alibaba DashScope
        "wanx2.1-t2i-turbo",
        "wanx2.1-t2i-plus",
        "qwen-image",
        // Tencent Hunyuan
        "hunyuan-image",
        // SiliconFlow and other aggregators
        "black-forest-labs/flux.1-schnell",
        "black-forest-labs/flux.1-dev",
        "kwai-kolors/kolors",
        "stabilityai/stable-diffusion-3-5-large",
    )

    /**
     * Name fragments of known image families, used only when nothing else decided.
     *
     * Every entry names an image family outright. Generic words such as "image", "vision" or
     * "seed" are deliberately absent: a chat model id must never be pulled onto the image path by
     * a substring accident.
     */
    private val IMAGE_NAME_MARKERS = listOf(
        "dall-e",
        "gpt-image",
        "grok-imagine-image",
        "seedream",
        "cogview",
        "imagen-",
        "wanx",
        "kolors",
        "flux.1",
        "flux-1",
        "stable-diffusion",
        "sdxl",
        "qwen-image",
        "hunyuan-image",
    )

    /**
     * Chat-integrated image models: a Gemini id that names an image tier (`…-image…`) or the
     * Nano Banana line. Deliberately anchored to `gemini` / `nano-banana` so a relay id that merely
     * contains "image" stays a text model.
     */
    private val CHAT_INLINE_MARKERS = listOf("gemini", "nano-banana")

    /**
     * Resolves the output capability of [modelId], which may be bare or "Provider:model".
     *
     * @param explicit the user's own marking for this model, or null when the user did not choose.
     */
    fun resolve(
        modelId: String,
        explicit: ModelOutputCapability? = null,
    ): ModelImageCapability {
        if (explicit != null) {
            return ModelImageCapability(explicit, ModelImageCapabilitySource.EXPLICIT)
        }
        val bareName = bareModelName(modelId)
        if (bareName in PRESET_IMAGE_MODELS) {
            return ModelImageCapability(
                ModelOutputCapability.IMAGE,
                ModelImageCapabilitySource.PRESET,
            )
        }
        return ModelImageCapability(
            inferFromName(bareName),
            ModelImageCapabilitySource.INFERRED,
        )
    }

    /** Fallback heuristic. Anything it does not recognise stays a text model. */
    fun inferFromName(modelId: String): ModelOutputCapability {
        val bareName = bareModelName(modelId)
        return if (IMAGE_NAME_MARKERS.any { bareName.contains(it) } || isChatInlineImageId(bareName)) {
            ModelOutputCapability.IMAGE
        } else {
            ModelOutputCapability.TEXT
        }
    }

    /**
     * How [modelId] produces its images.
     *
     * Only the Gemini image tiers answer inside a chat turn; everything else — including the
     * `imagen-*` line, which is a separate prediction endpoint — is treated as a standalone job.
     */
    fun paradigmOf(modelId: String): ImageGenerationParadigm =
        if (isChatInlineImageId(bareModelName(modelId))) {
            ImageGenerationParadigm.CHAT_INLINE
        } else {
            ImageGenerationParadigm.STANDALONE_ENDPOINT
        }

    /** True for a model whose picture arrives in the chat stream instead of from an image endpoint. */
    fun isChatInlineImageModel(modelId: String): Boolean =
        isImageModel(modelId) && paradigmOf(modelId) == ImageGenerationParadigm.CHAT_INLINE

    /**
     * The image models a **bridged** request may use.
     *
     * A chat-integrated model is excluded on purpose: the bridge runs after the turn has settled and
     * cannot open a chat turn of its own, so offering it would only produce a guaranteed failure.
     */
    fun bridgeImageModels(modelIds: Collection<String>): List<String> =
        modelIds.filter { isImageModel(it) && !isChatInlineImageModel(it) }

    private fun isChatInlineImageId(bareName: String): Boolean =
        CHAT_INLINE_MARKERS.any { bareName.contains(it) } &&
            (bareName.contains("-image") || bareName.contains("image-") || bareName.contains("banana"))

    /** True when [modelId] answers with images under the documented priority. */
    fun isImageModel(modelId: String, explicit: ModelOutputCapability? = null): Boolean =
        resolve(modelId, explicit).isImageModel

    /**
     * Keeps only the models that may seed a text-model default list.
     *
     * A preset's starter list must never offer an image model, otherwise picking it would send a
     * chat prompt to an endpoint that cannot answer it.
     */
    fun textModelDefaults(modelIds: Collection<String>): List<String> =
        modelIds.filterNot { isImageModel(it) }

    private fun bareModelName(modelId: String): String =
        ModelId.parse(modelId.trim()).modelName.trim().lowercase()
}
