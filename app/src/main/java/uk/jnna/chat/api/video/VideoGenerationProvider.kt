package uk.jnna.chat.api.video

import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.util.GeneratedVideoStore
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.apiModelName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The video job endpoint behind the ordinary provider slot.
 *
 * Same reason as [uk.jnna.chat.api.openai.OpenAiImagesProvider]: a video job reuses the whole
 * existing pipeline — mailbox, Run identity, accumulator, checkpoint, finalizer — instead of opening
 * a second one. The manager swaps this in for a generation whose selected model answers with a
 * video; a text model never reaches it.
 *
 * The prompt is the last user message and nothing else, for the same reason as the image provider:
 * a job endpoint takes one prompt, and folding earlier turns into it would turn unrelated
 * conversation into a storyboard.
 *
 * [owner] is what the persisted file is registered to; the caller releases that claim once the
 * message row owns the path.
 */
class VideoGenerationProvider(
    override val name: String,
    override val defaultBaseUrl: String,
    private val apiKey: String,
    private val store: GeneratedVideoStore,
    private val owner: Any,
    private val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    private val seconds: Int = VideoGenerationClient.DEFAULT_SECONDS,
) : LlmProvider {

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): Flow<StreamEvent> = flow {
        val prompt = messages.lastOrNull { it.participant == Participant.USER }
            ?: messages.lastOrNull()
        when {
            prompt == null -> emit(configurationError("No message to turn into a video prompt."))
            // Image-to-video is out of scope for this build; failing closed beats generating a clip
            // of nothing and billing for it.
            prompt.images.isNotEmpty() || prompt.attachmentMeta != null -> emit(
                configurationError("Video generation from an attachment is not supported in this build."),
            )
            prompt.text.isBlank() -> emit(configurationError("A video prompt is required."))
            else -> emitAll(
                VideoGenerationClient(
                    providerName = name,
                    baseUrl = config.baseUrl ?: defaultBaseUrl,
                    apiKey = config.apiKey.ifBlank { apiKey },
                    store = store,
                    vendorFlavor = config.vendorFlavor.takeIf { it != VendorFlavor.AUTO }
                        ?: vendorFlavor,
                ).generate(
                    VideoGenerationRequest(
                        modelId = ModelId.parse(config.modelId).apiModelName,
                        prompt = prompt.text.trim(),
                        owner = owner,
                        streamKey = "video_${config.modelId}",
                        seconds = seconds,
                    )
                )
            )
        }
    }

    /**
     * Model discovery stays with the chat provider this one stands in for: a job endpoint has no
     * model list of its own, and returning nothing here must never look like "no models".
     */
    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> = emptyList()

    private fun configurationError(message: String): StreamEvent =
        StreamEvent.Error(GenerationError.Configuration(message))
}
