package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.MemoryMarkup
import uk.jnna.chat.api.ImageMarkup
import uk.jnna.chat.api.ServerToolMarkup
import uk.jnna.chat.api.ToolDefinition
import uk.jnna.chat.api.util.ContextTokenEstimator
import uk.jnna.chat.api.util.projectGenerationStatusesForApi
import uk.jnna.chat.data.local.MessageEntity
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageStatus
import uk.jnna.chat.model.Participant
import uk.jnna.chat.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put

internal data class GenerationApiPathRequest(
    val parentId: String?,
    val conversationId: String,
    val config: GenerationConfig,
    val context: GenerationContext,
    val loadedMessages: List<MessageEntity>? = null,
)

internal data class GenerationApiPath(
    val messages: List<ChatMessage>,
    val providerConfig: ProviderConfig,
)

/**
 * Builds one immutable Provider request path from durable Room state.
 *
 * This app is a chat client: it never advertises a client-side callable, so the request carries no
 * function tools. A provider-hosted tool (DeepSeek's `deepseek_web_search`) is the one exception:
 * it is declared as a bare `{"type": ...}` object and executed entirely on the provider's side, so
 * no local tool round is ever created for it.
 *
 * [loadedMessages] remains an explicit test/import seam. Production requests load only the
 * canonical selected path and never materialize off-path message payloads.
 */
internal class GenerationApiPathBuilder(
    private val conversations: ConversationRepository,
    private val generationErrorFormatter: (String) -> String,
    private val contextLoader: DurableSelectedContextLoader =
        DurableSelectedContextLoader(conversations, generationErrorFormatter),
) {
    suspend fun build(request: GenerationApiPathRequest): GenerationApiPath =
        withContext(Dispatchers.Default) {
            val config = request.config
            val tools = resolveTools(config)
            val searchFlavor = uk.jnna.chat.data.VendorFlavorResolver.resolve(
                explicit = config.vendorFlavor,
                baseUrl = config.baseUrl,
                modelId = config.modelId,
            )
            // "Search is on" must mean "this request can actually search", never "the user
            // flipped the switch". DeepSeek rejects `deepseek_web_search` on every model but
            // flash, so a v4-pro request used to carry the search notice while declaring no
            // tool at all: the model was told search was enabled, had no way to run it, and
            // answered from memory as if it had. Same for a vendor/model pair the body-switch
            // adapter refuses. Both the notice and the flag now follow real capability.
            val searchEffective = config.deepseekWebSearchEnabled &&
                (
                    tools.isNotEmpty() ||
                        // A native Anthropic request declares its own server tool from this flag, so
                        // the OpenAI-shaped capability gate must not decide the switch is inert.
                        config.protocol == uk.jnna.chat.data.CustomEndpointProtocol.ANTHROPIC ||
                        // The same holds for Gemini's googleSearch grounding tool.
                        config.protocol == uk.jnna.chat.data.CustomEndpointProtocol.GOOGLE ||
                        uk.jnna.chat.api.DomesticRequestAdapter.webSearchModelSupported(
                            flavor = searchFlavor,
                            modelId = config.modelId,
                        )
                    )
            val searchNotice = if (searchEffective) {
                uk.jnna.chat.api.webSearchPromptNotice(searchFlavor)
            } else {
                null
            }
            val fixedTokenCost = if (config.requestResolver == null) {
                ContextTokenEstimator.estimateFixed(
                    // Keep the estimate close to the wire: with search on, the provider appends
                    // the transport-specific notice to the system message before dispatch.
                    systemPrompt = if (searchNotice == null) {
                        config.effectiveSystemPrompt
                    } else {
                        config.effectiveSystemPrompt.orEmpty() + searchNotice
                    },
                    tools = tools,
                    initialUserPrompt = config.initialUserPrompt,
                )
            } else {
                0
            }
            val providerTokenBudget = if (config.requestResolver == null) {
                (config.maxContextWindow - fixedTokenCost).coerceAtLeast(1)
            } else {
                config.maxContextWindow
            }
            val currentPath = request.loadedMessages?.let { loaded ->
                projectLoadedSnapshot(
                    parentId = request.parentId,
                    loadedMessages = loaded,
                    includeStoredTranscriptions =
                        request.context.imageTranscriptionEnabled,
                )
            } ?: contextLoader.load(
                DurableSelectedContextRequest(
                    conversationId = request.conversationId,
                    anchorMessageId = request.parentId,
                    includeStoredTranscriptions =
                        request.context.imageTranscriptionEnabled,
                ),
            ).messages

            GenerationApiPath(
                // Assistant turns are replayed with any fake tool-call markup removed. The model
                // otherwise copies its own previous "call" out of context and keeps writing it as
                // text instead of letting the server run the real search.
                messages = currentPath.map { message ->
                    if (message.participant != Participant.MODEL) return@map message
                    var text = message.text
                    if (ServerToolMarkup.containsMarkup(text)) {
                        text = ServerToolMarkup.strip(text)
                    }
                    // Rows written before the terminal strip existed can still carry the memory
                    // protocol; replaying it would teach the model to copy its own markup.
                    if (MemoryMarkup.containsMarkup(text)) {
                        text = MemoryMarkup.stripForDisplay(text)
                    }
                    // Same reason for the image protocol: a replayed <image_ops> would make the
                    // model write the block again and bill another image nobody asked for.
                    if (ImageMarkup.containsMarkup(text)) {
                        text = ImageMarkup.stripForDisplay(text)
                    }
                    if (text == message.text) message else message.copy(text = text)
                }.let { replayed ->
                    // 群聊去污染 §3.1: a member request reads the history as one labeled
                    // transcript in a single USER turn — nobody else's reply occupies the
                    // assistant slot, and the member's own userPrompt rides separately as the
                    // API-only trailing turn appended by projectGenerationInputMessages.
                    if (config.senderMemberId != null) {
                        uk.jnna.chat.group.GroupTranscript.project(
                            messages = replayed,
                            tokenBudget = providerTokenBudget,
                            prefixedModelId = config.modelId,
                        )
                    } else {
                        replayed
                    }
                },
                providerConfig = ProviderConfig(
                    apiKey = config.apiKey,
                    modelId = config.modelId,
                    // Transcription-enabled models receive image descriptions instead of raw
                    // images. Sending image_url parts to a non-vision model is a hard provider 400.
                    includeImages = !request.context.imageTranscriptionEnabled,
                    // The search notice is appended by the provider, after the final system
                    // message is known — a conversation can carry its prompt as a message, in
                    // which case appending here would never reach the wire.
                    systemPrompt = config.effectiveSystemPrompt,
                    maxContextWindow = providerTokenBudget,
                    thinkingEnabled = config.thinkingEnabled,
                    thinkingLevel = config.thinkingLevel,
                    thinkingBudgetEnabled = config.thinkingBudgetEnabled,
                    thinkingBudgetTokens = config.thinkingBudgetTokens,
                    baseUrl = config.baseUrl,
                    tools = tools,
                    // Capability, not the raw switch: every downstream consumer (notice
                    // injection, body-switch fields, Responses routing) keys off this flag, and
                    // an unsupported model must look exactly like search-off to all of them.
                    deepseekWebSearchEnabled = searchEffective,
                    thinkingDialect = config.thinkingDialect,
                    vendorFlavor = config.vendorFlavor,
                    anthropicCacheEnabled = config.anthropicCacheEnabled,
                    anthropicCacheTtl = config.anthropicCacheTtl,
                    userPrepend = config.userPrepend,
                    userPostpend = config.userPostpend,
                    temperature = config.temperature,
                    maxTokens = config.maxTokens,
                    topP = config.topP,
                    frequencyPenalty = config.frequencyPenalty,
                    presencePenalty = config.presencePenalty,
                    requestResolver = config.requestResolver,
                ),
            )
        }

    /**
     * Resolves the only tools this app can advertise: provider-hosted ones.
     *
     * Web-search switches that ride inside `tools` are built here; flavors that read top-level
     * body fields (Hunyuan/Qwen/ERNIE) are injected later by [uk.jnna.chat.api.DomesticRequestAdapter].
     *
     * DeepSeek serves `deepseek_web_search` on the Flash family only — `deepseek-v4-pro` does not
     * accept it — and the declaration is a bare `{"type": ...}` object executed server-side. The
     * thinking toggle is independent: the tool grants search permission, while `thinking.enabled`
     * turns a single search into a multi-step deep search. Declaring the tool without thinking
     * yields ordinary web search; enabling thinking without the tool yields no search at all.
     *
     * GLM and Spark expect a nested config object next to `type`
     * (`{"type":"web_search","web_search":{"enable":true,...}}`); Spark additionally cannot carry
     * function tools in the same request, which this app never sends anyway.
     */
    private fun resolveTools(config: GenerationConfig): List<ToolDefinition> {
        if (!config.deepseekWebSearchEnabled) return emptyList()
        val flavor = uk.jnna.chat.data.VendorFlavorResolver.resolve(
            explicit = config.vendorFlavor,
            baseUrl = config.baseUrl,
            modelId = config.modelId,
        )
        return uk.jnna.chat.api.resolveHostedSearchTools(
            flavor = flavor,
            providerName = config.providerName,
            modelId = config.modelId,
            baseUrl = config.baseUrl,
        )
    }

    private fun projectLoadedSnapshot(
        parentId: String?,
        loadedMessages: List<MessageEntity>,
        includeStoredTranscriptions: Boolean,
    ): List<ChatMessage> {
        val messagesById = loadedMessages.associateBy(MessageEntity::id)
        val pathEntities = mutableListOf<MessageEntity>()
        val visited = mutableSetOf<String>()
        var currentId = parentId
        while (currentId != null) {
            check(visited.add(currentId)) { "Provider context ancestry contains a cycle" }
            val message = messagesById[currentId] ?: break
            pathEntities.add(0, message)
            if (
                message.id.startsWith(Constants.COMPACT_MSG_PREFIX) &&
                message.status == MessageStatus.SUCCESS
            ) break
            currentId = message.parentId
        }
        return projectProviderMessages(
            entities = ApiPathAssembler.assemble(pathEntities, loadedMessages),
            includeStoredTranscriptions = includeStoredTranscriptions,
        ).let { messages ->
            projectGenerationStatusesForApi(messages, generationErrorFormatter)
        }
    }
}
