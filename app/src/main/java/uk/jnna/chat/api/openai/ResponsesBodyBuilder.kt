package uk.jnna.chat.api.openai

import uk.jnna.chat.api.OpenAiMessage
import uk.jnna.chat.api.OpenAiReasoning
import uk.jnna.chat.api.OpenAiResponseTool
import uk.jnna.chat.api.OpenAiResponsesRequest
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.util.resolvedThinking
import uk.jnna.chat.data.VendorFlavor

/**
 * Flavors whose own documentation covers OpenAI's `reasoning.summary` control.
 *
 * Everything else gets no `summary` at all: an undocumented field on a Responses request is either
 * ignored or a 400, and this app cannot tell which without a live key.
 */
private val SUMMARIZED_REASONING_FLAVORS = setOf(
    VendorFlavor.AUTO,
    VendorFlavor.GENERIC,
    VendorFlavor.OPENAI,
)

/**
 * Builds the Responses-transport body for one generation.
 *
 * Extracted from [BaseOpenAiProvider] because the file is capped at 800 lines and this block is
 * the part that keeps growing as vendors adopt the transport.
 *
 * Two policies live here:
 *  - **Hosted search** is a transport decision, not a model-name guess. OpenAI's own switch and
 *    MiniMax's search toggle both become `tools: [{"type":"web_search"}]`, because MiniMax only
 *    exposes search on Responses at all.
 *  - **Effort** is clamped against the vendor's documented enum. The Chat path gets this from
 *    `customizeRequest`, but the Responses body is built before that, so `minimal` would otherwise
 *    reach an endpoint that only accepts low/medium/high/xhigh/max.
 */
internal fun buildResponsesRequestBody(
    config: ProviderConfig,
    apiMessages: List<OpenAiMessage>,
    providerName: String,
): OpenAiResponsesRequest {
    // The switch defaults to on, so a vendor whose dialect declares no search transport at all
    // (MiMo: field shape unverified) must be withheld here as well as in the composer — otherwise
    // every request would carry a `web_search` tool the endpoint may reject.
    val hostedSearchRequested =
        (config.openAiWebSearchEnabled && config.vendorFlavor.supportsResponsesWebSearch) ||
            (config.deepseekWebSearchEnabled && config.vendorFlavor == VendorFlavor.MINIMAX)
    val responsesThinking = config.resolvedThinking(
        config.vendorFlavor.thinkingCapability(config.modelId),
    )
    return OpenAiResponsesRequest(
        model = config.modelId,
        input = apiMessages.toResponsesInput(
            providerName = providerName,
            targetModel = config.modelId,
        ),
        tools = buildList {
            addAll(config.tools.orEmpty().toResponsesTools())
            if (hostedSearchRequested) {
                add(OpenAiResponseTool(type = "web_search"))
            }
        }.ifEmpty { null },
        reasoning = if (responsesThinking.disabled) {
            null
        } else {
            responsesThinking.effort?.let {
                OpenAiReasoning(
                    effort = it,
                    // `summary` is OpenAI's own reasoning-summary control, and only OpenAI
                    // documents it. MiniMax, xAI and MiMo do not, and an undocumented field on a
                    // Responses request is a 400 waiting to happen — so it is withheld for every
                    // flavor whose own docs are silent. A vendor without a dialect entry (the
                    // built-in OpenAI provider, a relay) keeps the OpenAI-standard value.
                    summary = if (config.vendorFlavor in SUMMARIZED_REASONING_FLAVORS) "auto" else null,
                )
            }
        },
        serviceTier = config.openAiServiceTier,
        temperature = config.temperature,
        maxOutputTokens = config.maxTokens,
        topP = config.topP,
        promptCacheKey = config.promptCacheKey,
    )
}
