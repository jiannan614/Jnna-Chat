package uk.jnna.chat.api.openai

import uk.jnna.chat.api.VendorRequestAdapter
import uk.jnna.chat.api.OpenAiChatRequest
import uk.jnna.chat.api.OpenAiThinking
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.util.resolvedThinking
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.ThinkingDialectResolver
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.model.ThinkingProviderFamily

class CustomOpenAiProvider(
    override val name: String,
    override val defaultBaseUrl: String
) : BaseOpenAiProvider() {

    override val retryableStatusCodes: Set<Int> = setOf(429, 502, 503, 504)

    override val retryMissingV1BaseUrl: Boolean = true

    /**
     * Projects the user's thinking toggle and web-search switch onto whichever wire dialect this
     * endpoint speaks.
     *
     * OpenAI-compatible vendors with an explicit flavor go through [VendorRequestAdapter], which encodes
     * each vendor's documented request fields exactly (thinking switch shape, effort enum
     * clamping, top-level web-search switches). Everyone else keeps the pre-flavor behaviour: the
     * `ThinkingDialectResolver` picks a wire form from the endpoint host and model id, so an
     * unrecognised relay is never sent fields it never asked for.
     */
    override fun customizeRequest(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest {
        val flavor = VendorFlavorResolver.resolve(
            explicit = config.vendorFlavor,
            baseUrl = config.baseUrl,
            modelId = config.modelId,
        )
        VendorRequestAdapter.apply(request, config, flavor)?.let { return it }

        // Compatibility mode: a provider the user added by hand (or the Ollama preset) sends a
        // plain OpenAI body. No host- or model-name guessing happens here — that is the whole
        // point of the flavor — so an unknown relay can never receive a vendor-private field.
        if (flavor == VendorFlavor.GENERIC) {
            return VendorRequestAdapter.applyCompatibilityMode(request, config)
        }

        val dialect = ThinkingDialectResolver.resolve(
            explicit = config.thinkingDialect,
            baseUrl = config.baseUrl,
            modelId = config.modelId,
        )
        // The dialect also picks the capability table: a DashScope endpoint caps thinking_budget
        // the way Qwen documents it, while a `thinking.type` endpoint has no budget at all. Using
        // one permissive table for both would send parameters half of them reject.
        val family = when (dialect) {
            ThinkingDialect.ENABLE_THINKING -> ThinkingProviderFamily.QWEN
            ThinkingDialect.THINKING_OBJECT -> ThinkingProviderFamily.DEEPSEEK
            else -> ThinkingProviderFamily.OPENAI_COMPATIBLE
        }
        val resolved = config.resolvedThinking(family)
        return when (dialect) {
            // The endpoint does not document a reasoning field; send nothing rather than a 400.
            ThinkingDialect.NONE -> request

            ThinkingDialect.THINKING_OBJECT -> request.copy(
                thinking = OpenAiThinking(type = if (resolved.disabled) "disabled" else "enabled"),
            )

            ThinkingDialect.ENABLE_THINKING -> request.copy(
                enableThinking = !resolved.disabled,
                thinkingBudget = resolved.budgetTokens,
            )

            // AUTO cannot reach here (resolve() infers it away); listing it keeps the branch total.
            ThinkingDialect.REASONING_EFFORT, ThinkingDialect.AUTO -> {
                val effort = if (resolved.disabled) {
                    "none".takeIf { resolved.capability.supportsEffort }
                } else {
                    resolved.effort
                }
                request.copy(
                    reasoningEffort = effort,
                    thinkingBudget = resolved.budgetTokens,
                )
            }
        }
    }

    /** Same rule as the built-in provider: a relayed DeepSeek model replays chain of thought. */
    override fun forwardsAssistantReasoningContent(config: ProviderConfig): Boolean =
        config.includeAssistantReasoning
}
