package uk.jnna.chat.api.openai

import uk.jnna.chat.api.GenerationError
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.util.GeneratedImageStore
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.apiModelName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The image endpoint behind the ordinary provider slot.
 *
 * It exists so image generation reuses the whole existing pipeline — command mailbox, Run
 * identity, `Accumulator → Mirror → CheckpointWriter → Finalizer` — instead of opening a second
 * one. The manager swaps this in for a generation whose selected model answers with images; a text
 * model never reaches it, so the chat path is untouched.
 *
 * The prompt is the last user message and nothing else: an image endpoint takes one prompt, and
 * folding earlier turns into it would turn unrelated conversation into picture description.
 *
 * [owner] is what the persisted files are registered to. The caller releases that claim once the
 * message row owns the paths; a claim that is never released would make the files undeletable.
 */
class OpenAiImagesProvider(
    override val name: String,
    override val defaultBaseUrl: String,
    private val apiKey: String,
    private val store: GeneratedImageStore,
    private val owner: Any,
    private val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    private val count: Int = 1,
    private val size: String = OpenAiImagesRequest.DEFAULT_SIZE,
) : LlmProvider {

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): Flow<StreamEvent> = flow {
        val prompt = messages.lastOrNull { it.participant == Participant.USER }
            ?: messages.lastOrNull()
        when {
            prompt == null -> emit(configurationError("No message to turn into an image prompt."))
            // Image-to-image is out of scope for this build (§7); failing closed beats silently
            // dropping the attachment and generating a picture of nothing.
            prompt.images.isNotEmpty() || prompt.attachmentMeta != null -> emit(
                configurationError("Image-to-image is not supported in this build."),
            )
            prompt.text.isBlank() -> emit(configurationError("An image prompt is required."))
            else -> emitAll(
                OpenAiImagesClient(
                    providerName = name,
                    baseUrl = config.baseUrl ?: defaultBaseUrl,
                    apiKey = config.apiKey.ifBlank { apiKey },
                    store = store,
                    vendorFlavor = config.vendorFlavor.takeIf { it != VendorFlavor.AUTO }
                        ?: vendorFlavor,
                ).generate(
                    OpenAiImagesRequest(
                        // The endpoint takes the bare model name; "Provider:model" is our wire
                        // format and would be rejected as an unknown model.
                        modelId = ModelId.parse(config.modelId).apiModelName,
                        prompt = prompt.text.trim(),
                        count = count,
                        size = size,
                        owner = owner,
                    )
                )
            )
        }
    }

    /**
     * Model discovery stays with the chat provider this one stands in for: an image endpoint has
     * no model list of its own, and returning nothing here must never look like "no models".
     */
    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> = emptyList()

    private fun configurationError(message: String): StreamEvent =
        StreamEvent.Error(GenerationError.Configuration(message))
}
