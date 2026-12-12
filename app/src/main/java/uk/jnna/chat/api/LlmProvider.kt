package uk.jnna.chat.api

import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.CitationRecord
import uk.jnna.chat.model.ContextBudget
import uk.jnna.chat.model.TokenUsage
import uk.jnna.chat.api.util.prepareMessages
import uk.jnna.chat.api.util.tokens.ContextCostModels
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

sealed class StreamEvent {
    data class TextChunk(val text: String) : StreamEvent()
    data class CitationUpdate(val citation: CitationRecord) : StreamEvent()
    data class ThoughtChunk(val thought: String, val title: String? = null, val signature: String? = null) : StreamEvent()
    data class UsageUpdate(val usage: TokenUsage) : StreamEvent() {
        constructor(tokenCount: Int, thoughtsTokenCount: Int = 0) : this(
            TokenUsage(
                totalTokenCount = tokenCount.coerceAtLeast(0),
                reasoningTokenCount = thoughtsTokenCount
                    .takeIf { it > 0 },
            )
        )

        val tokenCount: Int
            get() = usage.totalTokenCount

        val thoughtsTokenCount: Int
            get() = usage.reasoningTokenCount ?: 0
    }
    data class Error(val error: GenerationError) : StreamEvent() {
        val message: String get() = error.userMessage()
    }
    /**
     * Full accumulated snapshot of a tool call while the model is still writing it.
     *
     * [streamKey] is stable even when a compatible provider sends the protocol [id] in a later
     * delta. UI code keys the live segment by [streamKey], then replaces its protocol id when the
     * matching [ToolCallRequest] completes.
     */
    data class ToolCallUpdate(
        val streamKey: String,
        val id: String?,
        val name: String,
        val arguments: String,
        val signature: String? = null,
    ) : StreamEvent()

    /**
     * Display-only progress for a tool executed inside the provider transport.
     *
     * Unlike [ToolCallRequest], this event never authorizes local execution or a continuation
     * round. A non-null [result] closes the provider-hosted call into a terminal UI segment.
     */
    data class HostedToolCallUpdate(
        val streamKey: String,
        val name: String,
        val arguments: String,
        val result: String? = null,
        val isError: Boolean = false,
    ) : StreamEvent()

    data class ToolCallRequest(
        val id: String,
        val name: String,
        val arguments: String,
        val signature: String? = null,
        val streamKey: String = id,
        /** Raw Responses output items that must precede this call during local-tool continuation. */
        val responseOutputItems: List<JsonObject> = emptyList(),
    ) : StreamEvent()
    data class ToolCallsRequest(val calls: List<ToolCallRequest>) : StreamEvent()
    /** Emitted before one provider retry. [attempt] is the 1-based retry number, while
     *  [maxAttempts] is the retry budget and excludes the initial request. */
    data class Retrying(val attempt: Int, val maxAttempts: Int) : StreamEvent()

    /** One generated image, fully decoded and already persisted to app-private storage. */
    data class ImageGenerated(
        val streamKey: String,
        val path: String,
        val mimeType: String,
        val sizeBytes: Long,
        val width: Int?,
        val height: Int?,
        val sha256: String,
        val revisedPrompt: String? = null,
        val index: Int = 0,
    ) : StreamEvent()

    /** Long-running image job heartbeat; UI shows elapsed progress, never a fake percentage. */
    data class ImageProgress(
        val streamKey: String,
        val elapsedMs: Long,
    ) : StreamEvent()
}

data class ProviderRequestInput(
    val messages: List<ChatMessage>,
    val systemPrompt: String?,
)

fun interface ProviderRequestResolver {
    suspend fun resolve(
        messages: List<ChatMessage>,
        config: ProviderConfig,
    ): ProviderRequestInput
}

suspend fun ProviderConfig.resolveRequest(messages: List<ChatMessage>): ProviderRequestInput =
    requestResolver?.resolve(messages, this)
        ?: ProviderRequestInput(
            messages = prepareMessages(
                messages,
                maxContextWindow,
                includeAssistantReasoning = includeAssistantReasoning,
                // Trimming must price context the same way the indicator does, so the fallback
                // resolver counts with this model's own cost model too.
                costs = ContextCostModels.forModel(modelId),
            ),
            systemPrompt = systemPrompt,
        )

data class ProviderConfig(
    val apiKey: String,
    val modelId: String,
    val systemPrompt: String? = null,
    /** Estimated provider-visible conversation token budget. */
    val maxContextWindow: Int = ContextBudget.DEFAULT_TOKENS,
    val codeExecutionEnabled: Boolean = false,
    val googleSearchEnabled: Boolean = false,
    val thinkingEnabled: Boolean = true,
    val thinkingLevel: String = "medium",
    val thinkingBudgetEnabled: Boolean = false,
    val thinkingBudgetTokens: Int = 4096,
    val openAiServiceTier: String? = null,
    val responsesApiEnabled: Boolean = false,
    val anthropicCacheEnabled: Boolean = true,
    val anthropicCacheTtl: String = "1h",
    val openAiWebSearchEnabled: Boolean = false,
    /**
     * Declares DeepSeek's hosted `deepseek_web_search` tool. The search runs on DeepSeek's side;
     * the client never executes a tool round for it.
     */
    val deepseekWebSearchEnabled: Boolean = false,
    /**
     * Reasoning wire form for an OpenAI-compatible endpoint. [AUTO] lets the provider infer it
     * from [baseUrl] and [modelId]; see `ThinkingDialectResolver`.
     */
    val thinkingDialect: ThinkingDialect = ThinkingDialect.AUTO,
    val baseUrl: String? = null,
    /** Explicit vendor dialect for the domestic presets; [VendorFlavor.AUTO] infers from the URL. */
    val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    val tools: List<ToolDefinition>? = null,
    val userPrepend: String? = null,
    val userPostpend: String? = null,
    val includeImages: Boolean = true,
    /** Counts and retains ordinary assistant thought segments that this request serializes. */
    val includeAssistantReasoning: Boolean = false,
    val temperature: Float? = null,
    val maxTokens: Int? = null,
    val topP: Float? = null,
    val frequencyPenalty: Float? = null,
    val presencePenalty: Float? = null,
    /** Stable cache partition key. Set only for the official OpenAI provider. */
    val promptCacheKey: String? = null,
    /** Stable per-conversation session id. Sent as the `x-opencode-session` header. */
    val sessionId: String? = null,
    /** Resolves ordinary-generation prompt variables and rollout immediately before dispatch. */
    val requestResolver: ProviderRequestResolver? = null,
    /**
     * Where a chat-integrated image model (Gemini "Nano Banana") writes the pictures that arrive
     * inside its own reply. Null for every text request, and for the standalone image endpoints,
     * which own their store already.
     */
    val inlineImageStore: uk.jnna.chat.api.util.GeneratedImageStore? = null,
    /** Ownership token for [inlineImageStore]; released by the caller when the Run ends. */
    val inlineImageOwner: Any? = null,
)

@Serializable(with = ToolDefinitionSerializer::class)
data class ToolDefinition(
    /**
     * `"function"` for a client-executed callable, or a provider-hosted tool name such as
     * `deepseek_web_search`. A hosted tool carries no [function] body: the wire form is the bare
     * `{"type":"<name>"}` object and the provider executes it server-side.
     */
    val type: String = "function",
    val function: ToolFunction? = null,
    /**
     * Vendor-hosted tools that carry a nested config object (GLM / Spark web_search) serialize
     * these entries inline next to [type]: `{"type":"web_search","web_search":{...}}`. The map
     * keys are the exact wire field names.
     */
    val vendorConfig: JsonObject? = null,
)

/**
 * Writes `type`, then [ToolDefinition.function], then merges [ToolDefinition.vendorConfig] entries
 * verbatim — GLM and Spark expect their web-search configuration as sibling keys of `type`, which
 * a flat data class cannot express without a bespoke serializer.
 */
private object ToolDefinitionSerializer : KSerializer<ToolDefinition> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ToolDefinition") {
        element("type", String.serializer().descriptor)
    }

    override fun deserialize(decoder: Decoder): ToolDefinition {
        val json = decoder.decodeSerializableValue(JsonObject.serializer())
        val vendorConfig = JsonObject(json.minus("type").minus("function"))
        return ToolDefinition(
            type = (json["type"] as? JsonPrimitive)?.content ?: "function",
            function = json["function"]?.let {
                runCatching { Json.decodeFromJsonElement(ToolFunction.serializer(), it) }.getOrNull()
            },
            vendorConfig = vendorConfig.takeIf { it.isNotEmpty() },
        )
    }

    override fun serialize(encoder: Encoder, value: ToolDefinition) {
        val obj = buildJsonObject {
            put("type", value.type)
            value.function?.let { put("function", Json.encodeToJsonElement(ToolFunction.serializer(), it)) }
            value.vendorConfig?.forEach { (key, element) -> put(key, element) }
        }
        encoder.encodeSerializableValue(JsonObject.serializer(), obj)
    }
}

@Serializable
data class ToolFunction(
    val name: String,
    val description: String,
    val parameters: ToolParameters
)

@Serializable(with = ToolParametersSerializer::class)
data class ToolParameters(
    val type: String = "object",
    val properties: Map<String, ToolProperty>,
    val required: List<String> = emptyList(),
    /**
     * The parameter schema exactly as an external tool source (an MCP server) declared it. When set,
     * every provider sends this schema instead of one rebuilt from [properties], so nested fields,
     * maps, enums and other JSON Schema keywords survive; [properties] and [required] then only
     * summarize its top level for token estimates and validation.
     */
    val schema: JsonObject? = null,
)

@Serializable
data class ToolProperty(
    val type: String,
    val description: String,
    /** For an array: the schema of one element. */
    val items: ToolProperty? = null,
    /** For an object: the schema of each field it carries. */
    val properties: Map<String, ToolProperty>? = null,
    /** For an object: which of its own fields are mandatory. */
    val required: List<String>? = null,
)

@Serializable
data class OpenAiChatRequest(
    val model: String,
    val messages: List<OpenAiMessage>,
    val stream: Boolean = true,
    @SerialName("stream_options") val streamOptions: OpenAiStreamOptions? = null,
    val tools: List<ToolDefinition>? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("thinking") val thinking: OpenAiThinking? = null,
    @SerialName("enable_thinking") val enableThinking: Boolean? = null,
    @SerialName("thinking_budget") val thinkingBudget: Int? = null,
    val reasoning: OpenAiReasoning? = null,
    /** Groq: `false` returns no reasoning for a model that cannot turn reasoning off. */
    @SerialName("include_reasoning") val includeReasoning: Boolean? = null,
    val plugins: List<OpenAiPlugin>? = null,
    @SerialName("service_tier") val serviceTier: String? = null,
    val temperature: Float? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    /**
     * `max_completion_tokens` — the length limit that counts thinking tokens as well as the answer.
     *
     * DashScope marks `max_tokens` deprecated in favour of this field, Ark documents it as the
     * output-length control and **rejects a request carrying both**, and MiniMax recommends it for
     * new integrations. Only one of the two is ever emitted; see `VendorDialect.token`.
     */
    @SerialName("max_completion_tokens") val maxCompletionTokens: Int? = null,
    @SerialName("top_p") val topP: Float? = null,
    @SerialName("frequency_penalty") val frequencyPenalty: Float? = null,
    @SerialName("presence_penalty") val presencePenalty: Float? = null,
    @SerialName("prompt_cache_key") val promptCacheKey: String? = null,
    // ── OpenAI-compatible vendor web-search fields. Each is emitted only for the flavor that reads it;
    //    explicitNulls=false keeps them off every other vendor's wire payload. ──
    /** Hunyuan (TokenHub): `web_search_options: {"enable": true, "search_source": ...}`. */
    @SerialName("web_search_options") val webSearchOptions: JsonObject? = null,
    /** Qwen (DashScope compatible-mode): non-standard top-level `enable_search`. */
    @SerialName("enable_search") val enableSearch: Boolean? = null,
    /** Qwen (DashScope compatible-mode): `search_options: {"search_strategy": ...}`. */
    @SerialName("search_options") val searchOptions: JsonObject? = null,
    /** ERNIE (Qianfan): top-level `web_search: {"enable": true, ...}` object. */
    @SerialName("web_search") val topWebSearch: JsonObject? = null,
    /** StepFun (Messages-style endpoints): `output_config: {"effort": ...}` thinking depth. */
    @SerialName("output_config") val outputConfig: JsonObject? = null,
)

@Serializable
data class OpenAiPlugin(
    val id: String
)

/** DeepSeek thinking toggle: `{"thinking": {"type": "enabled" | "disabled"}}`. */
@Serializable
data class OpenAiThinking(
    val type: String,
)

@Serializable
data class OpenAiReasoning(
    val effort: String? = null,
    val summary: String? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val enabled: Boolean? = null
)

@Serializable
data class OpenAiStreamOptions(
    @SerialName("include_usage") val includeUsage: Boolean = true
)

@Serializable
data class OpenAiResponsesRequest(
    val model: String,
    val input: List<JsonObject>,
    val stream: Boolean = true,
    val tools: List<OpenAiResponseTool>? = null,
    val reasoning: OpenAiReasoning? = null,
    @SerialName("service_tier") val serviceTier: String? = null,
    val temperature: Float? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
    @SerialName("top_p") val topP: Float? = null,
    @SerialName("prompt_cache_key") val promptCacheKey: String? = null,
)

@Serializable
data class OpenAiResponseInputItem(
    val type: String,
    val id: String? = null,
    val role: String? = null,
    val content: List<OpenAiResponseInputContent>? = null,
    val summary: JsonElement? = null,
    @SerialName("encrypted_content") val encryptedContent: String? = null,
    @SerialName("call_id") val callId: String? = null,
    val name: String? = null,
    val arguments: String? = null,
    val output: JsonElement? = null,
)

@Serializable
data class OpenAiResponseInputContent(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    val detail: String? = null,
)

@Serializable
data class OpenAiResponseTool(
    val type: String = "function",
    val name: String? = null,
    val description: String? = null,
    val parameters: ToolParameters? = null,
)

@Serializable
data class OpenAiResponseStreamEvent(
    val type: String,
    val delta: String? = null,
    val arguments: String? = null,
    val name: String? = null,
    @SerialName("item_id") val itemId: String? = null,
    @SerialName("output_index") val outputIndex: Int? = null,
    @SerialName("content_index") val contentIndex: Int? = null,
    @SerialName("summary_index") val summaryIndex: Int? = null,
    @SerialName("sequence_number") val sequenceNumber: Int? = null,
    val item: JsonObject? = null,
    val annotation: OpenAiResponseAnnotation? = null,
    val response: OpenAiResponseEnvelope? = null,
    val error: OpenAiError? = null,
)

@Serializable
data class OpenAiResponseAnnotation(
    val type: String,
    val title: String? = null,
    val url: String? = null,
    @SerialName("start_index") val startIndex: Int? = null,
    @SerialName("end_index") val endIndex: Int? = null,
    val index: Int? = null,
    @SerialName("file_id") val fileId: String? = null,
    val filename: String? = null,
    @SerialName("container_id") val containerId: String? = null,
)

@Serializable
data class OpenAiResponseOutputItem(
    val id: String? = null,
    val type: String? = null,
    val summary: JsonElement? = null,
    @SerialName("encrypted_content") val encryptedContent: String? = null,
    @SerialName("call_id") val callId: String? = null,
    val name: String? = null,
    val arguments: String? = null,
)

@Serializable
data class OpenAiResponseEnvelope(
    val status: String? = null,
    val error: OpenAiError? = null,
    @SerialName("incomplete_details") val incompleteDetails: OpenAiResponseIncompleteDetails? = null,
    val usage: OpenAiResponseUsage? = null,
)

@Serializable
data class OpenAiResponseIncompleteDetails(val reason: String? = null)

@Serializable
data class OpenAiResponseUsage(
    @SerialName("input_tokens") val inputTokens: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null,
    @SerialName("cache_write_tokens") val cacheWriteTokens: Int? = null,
    @SerialName("input_tokens_details") val inputTokensDetails: OpenAiResponseInputTokenDetails? = null,
    @SerialName("output_tokens_details") val outputTokensDetails: OpenAiResponseOutputTokenDetails? = null,
)

@Serializable
data class OpenAiResponseInputTokenDetails(
    @SerialName("cached_tokens") val cachedTokens: Int? = null,
)

@Serializable
data class OpenAiResponseOutputTokenDetails(
    @SerialName("reasoning_tokens") val reasoningTokens: Int? = null,
)

internal fun OpenAiResponseUsage.toTokenUsage(): TokenUsage {
    val input = inputTokens?.coerceAtLeast(0)
    val cached = inputTokensDetails?.cachedTokens?.coerceAtLeast(0)
    val output = outputTokens?.coerceAtLeast(0)
    return TokenUsage(
        totalTokenCount = (totalTokens ?: listOfNotNull(input, output).sum()).coerceAtLeast(0),
        inputTokenCount = input,
        cachedInputTokenCount = cached,
        cacheWriteInputTokenCount = cacheWriteTokens?.coerceAtLeast(0),
        uncachedInputTokenCount = if (input != null && cached != null) {
            (input - cached).coerceAtLeast(0)
        } else null,
        outputTokenCount = output,
        reasoningTokenCount = outputTokensDetails?.reasoningTokens?.coerceAtLeast(0),
    )
}

@Serializable
data class OpenAiMessage(
    val role: String,
    val content: List<OpenAiContentPart>? = null,
    @SerialName("tool_calls") val toolCalls: List<OpenAiRequestToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    /** Provider-scoped raw Responses output items restored only by the Responses transport. */
    @Transient val responseOutputItems: List<JsonObject>? = null,
    @Transient val responseOutputItemProvider: String? = null,
    /** Model that produced [responseOutputItems]; another model cannot read them back. */
    @Transient val responseOutputItemModel: String? = null,
)

@Serializable
data class OpenAiRequestToolCall(
    val id: String,
    val type: String = "function",
    val function: OpenAiRequestFunction
)

@Serializable
data class OpenAiRequestFunction(
    val name: String,
    val arguments: String
)

@Serializable
data class OpenAiContentPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: OpenAiImageUrl? = null
)

@Serializable
data class OpenAiImageUrl(
    val url: String
)



@Serializable
data class OpenAiTool(
    val type: String,
    val function: OpenAiFunction? = null
)

@Serializable
data class OpenAiFunction(
    val name: String,
    val description: String? = null,
    val parameters: JsonObject? = null
)

@Serializable
data class OpenAiStreamResponse(
    val id: String? = null,
    val choices: List<OpenAiChoice>? = null,
    /** Non-standard relay outcome. Some gateways return `failed to generate` here on HTTP 200. */
    val outcome: String? = null,
    // Relays deliver a mid-stream failure as a bare {"error":{...}} chunk on an HTTP 200 response.
    // Without this field `ignoreUnknownKeys` discarded it, choices stayed null, and the generation
    // simply stopped with no diagnostic at all.
    val error: OpenAiError? = null,
    val usage: OpenAiUsage? = null
)

@Serializable
data class OpenAiChoice(
    val index: Int,
    val delta: OpenAiDelta? = null,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class OpenAiDelta(
    val role: String? = null,
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    // Bare `reasoning` string: OpenRouter and many Claude/DeepSeek-in-OpenAI relays emit this
    // instead of (or duplicated alongside) reasoning_content. Read as a fallback so a
    // non-standard endpoint's thinking is never silently dropped.
    val reasoning: String? = null,
    @SerialName("reasoning_details") val reasoningDetails: List<OpenAiReasoningDetail>? = null,
    @SerialName("tool_calls") val toolCalls: List<OpenAiToolCall>? = null,
    /**
     * Provider-hosted tool output. DeepSeek's Chat Completions stream returns citations here as
     * `{"type":"url_citation","url_citation":{...}}`; the client never executes the search itself.
     */
    val annotations: List<OpenAiChatAnnotation>? = null
)

/**
 * One entry of `delta.annotations` on an OpenAI-compatible chat stream. Only URL citations are
 * consumed today; anything else decodes to a typed-but-unused entry instead of failing the stream.
 */
@Serializable
data class OpenAiChatAnnotation(
    val type: String? = null,
    @SerialName("url_citation") val urlCitation: OpenAiUrlCitation? = null,
)

@Serializable
data class OpenAiUrlCitation(
    val url: String? = null,
    val title: String? = null,
    @SerialName("start_index") val startIndex: Int? = null,
    @SerialName("end_index") val endIndex: Int? = null,
)

@Serializable
data class OpenAiReasoningDetail(
    val type: String? = null,
    val text: String? = null
)

@Serializable
data class OpenAiToolCall(
    val index: Int? = null,
    val id: String? = null,
    val type: String? = null,
    val function: OpenAiFunctionCall? = null
)

@Serializable
data class OpenAiFunctionCall(
    val name: String? = null,
    val arguments: JsonElement? = null
)

@Serializable
data class OpenAiUsage(
    @SerialName("prompt_tokens") val promptTokens: Int? = null,
    @SerialName("completion_tokens") val completionTokens: Int? = null,
    @SerialName("total_tokens") val totalTokens: Int? = null,
    @SerialName("prompt_tokens_details") val promptTokensDetails: OpenAiPromptTokensDetails? = null,
    @SerialName("prompt_cache_hit_tokens") val promptCacheHitTokens: Int? = null,
    @SerialName("prompt_cache_miss_tokens") val promptCacheMissTokens: Int? = null,
    @SerialName("cache_write_tokens") val cacheWriteTokens: Int? = null,
    @SerialName("completion_tokens_details") val completionTokensDetails: OpenAiCompletionTokensDetails? = null
)

@Serializable
data class OpenAiPromptTokensDetails(
    @SerialName("cached_tokens") val cachedTokens: Int? = null
)

@Serializable
data class OpenAiCompletionTokensDetails(
    @SerialName("reasoning_tokens") val reasoningTokens: Int? = null
)

internal fun OpenAiUsage.toTokenUsage(): TokenUsage {
    val input = promptTokens?.coerceAtLeast(0)
    val cached = (
        promptCacheHitTokens
            ?: promptTokensDetails?.cachedTokens
        )?.coerceAtLeast(0)
    val uncached = (
        promptCacheMissTokens
            ?: if (input != null && cached != null) {
                (input - cached).coerceAtLeast(0)
            } else {
                null
            }
        )?.coerceAtLeast(0)
    val output = completionTokens?.coerceAtLeast(0)
    val reasoning = completionTokensDetails?.reasoningTokens?.coerceAtLeast(0)
    val derivedTotal = listOfNotNull(input, output).sum()
    return TokenUsage(
        totalTokenCount = (totalTokens ?: derivedTotal).coerceAtLeast(0),
        inputTokenCount = input ?: if (cached != null && uncached != null) {
            TokenUsage.addCounts(cached, uncached)
        } else {
            null
        },
        cachedInputTokenCount = cached,
        cacheWriteInputTokenCount = cacheWriteTokens?.coerceAtLeast(0),
        uncachedInputTokenCount = uncached,
        outputTokenCount = output,
        reasoningTokenCount = reasoning,
    )
}

@Serializable
data class OpenAiModelListResponse(
    val data: List<OpenAiModelInfo>,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("last_id") val lastId: String? = null
)

@Serializable
data class OpenAiModelInfo(val id: String)

@Serializable
data class OpenAiErrorResponse(val error: OpenAiError)

@Serializable
data class OpenAiError(val message: String, val type: String? = null, val code: String? = null)

class PendingToolCall(
    val streamKey: String = "call_stream_${java.util.UUID.randomUUID()}",
    var id: String = "",
    var name: String = "",
    /** Snapshot-tolerant accumulator: a relay that resends the whole value in every delta, or
     *  interleaves empty placeholder deltas, must not corrupt or erase the arguments. */
    val args: uk.jnna.chat.api.util.ToolArgumentAccumulator =
        uk.jnna.chat.api.util.ToolArgumentAccumulator()
)

interface LlmProvider {
    val name: String
    val defaultBaseUrl: String
    val nativeTextParsingAuthoritative: Boolean
        get() = false
    val baseUrlPlaceholder: String
        get() = defaultBaseUrl

    fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig
    ): Flow<StreamEvent>
    
    suspend fun fetchModels(apiKey: String, baseUrl: String? = null): List<String>
}
