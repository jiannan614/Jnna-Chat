package uk.jnna.chat.api.openai

import uk.jnna.chat.api.DomesticRequestAdapter
import uk.jnna.chat.api.OpenAiChatRequest
import uk.jnna.chat.api.OpenAiThinking
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.deepSeekOfficialEffort
import uk.jnna.chat.util.Constants

/**
 * DeepSeek's OpenAI-compatible Chat Completions endpoint.
 *
 * DeepSeek toggles reasoning through its own `{"thinking": {"type": "enabled" | "disabled"}}`
 * object instead of OpenAI's `reasoning_effort`, so the shared thinking toggle is projected onto
 * that native field here. The effort level rides alongside it as DeepSeek's own `reasoning_effort`,
 * mapped through the published table rather than through nearest-effort clamping. Hosted tools such
 * as `deepseek_web_search` are declared by the request builder and executed entirely on DeepSeek's
 * side; this adapter never executes them.
 */
class DeepSeekProvider : BaseOpenAiProvider() {

    override val name: String = Constants.PROVIDER_DEEPSEEK

    override val defaultBaseUrl: String = "https://api.deepseek.com"

    override val retryableStatusCodes: Set<Int> = setOf(429, 500, 502, 503, 504)

    /**
     * DeepSeek accepts both `https://api.deepseek.com/chat/completions` and the `/v1` form, so a
     * user-supplied base URL without a version segment gets one retry with `/v1` before failing.
     */
    override val retryMissingV1BaseUrl: Boolean = true

    override fun customizeRequest(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest {
        val thinking = OpenAiThinking(type = if (config.thinkingEnabled) "enabled" else "disabled")
        // The API accepts low / high / max and maps minimal→low, medium/xhigh→high, ultra→max
        // itself; an unrecognised level sends no field at all and leaves DeepSeek's default (high)
        // in charge. This is the same function the hand-configured DeepSeek dialect uses, so the two
        // paths cannot drift apart.
        val effort = if (config.thinkingEnabled) deepSeekOfficialEffort(config.thinkingLevel) else null
        return request.copy(thinking = thinking, reasoningEffort = effort)
            .let { adapted ->
                // Thinking mode ignores temperature / presence_penalty / frequency_penalty
                // ("不会报错，但也不会生效"), and both penalties are deprecated outright. The shared
                // policy keeps this path and the dialect path identical.
                DomesticRequestAdapter.stripThinkingUnsafeSampling(
                    request = adapted,
                    flavor = VendorFlavor.DEEPSEEK,
                    modelId = config.modelId,
                    thinkingEnabled = config.thinkingEnabled,
                )
            }
    }

    /**
     * DeepSeek thinking mode rejects a request that omits the stored chain of thought on an
     * earlier assistant turn, so reasoning is replayed exactly when the caller retained it.
     */
    override fun forwardsAssistantReasoningContent(config: ProviderConfig): Boolean =
        config.includeAssistantReasoning
}
