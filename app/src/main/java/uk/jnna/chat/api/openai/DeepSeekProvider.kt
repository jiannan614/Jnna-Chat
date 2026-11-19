package uk.jnna.chat.api.openai

import uk.jnna.chat.api.OpenAiChatRequest
import uk.jnna.chat.api.OpenAiThinking
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.util.Constants

/**
 * DeepSeek's OpenAI-compatible Chat Completions endpoint.
 *
 * DeepSeek toggles reasoning through its own `{"thinking": {"type": "enabled" | "disabled"}}`
 * object instead of OpenAI's `reasoning_effort`, so the shared thinking toggle is projected onto
 * that native field here. Hosted tools such as `deepseek_web_search` are declared by the request
 * builder and executed entirely on DeepSeek's side; this adapter never executes them.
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
    ): OpenAiChatRequest = request.copy(
        thinking = OpenAiThinking(type = if (config.thinkingEnabled) "enabled" else "disabled"),
    )

    /**
     * DeepSeek thinking mode rejects a request that omits the stored chain of thought on an
     * earlier assistant turn, so reasoning is replayed exactly when the caller retained it.
     */
    override fun forwardsAssistantReasoningContent(config: ProviderConfig): Boolean =
        config.includeAssistantReasoning
}
