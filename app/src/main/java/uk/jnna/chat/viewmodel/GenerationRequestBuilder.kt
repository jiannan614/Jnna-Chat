package uk.jnna.chat.viewmodel

import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.api.ProviderRequestInput
import uk.jnna.chat.api.ProviderRequestResolver
import uk.jnna.chat.api.util.prepareMessages
import uk.jnna.chat.api.util.tokens.ContextCostModels
import uk.jnna.chat.api.util.tokens.CostModelContextEstimator
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.ImageGenerationSettings
import uk.jnna.chat.data.PredefinedVariables
import uk.jnna.chat.data.SystemPromptEntry
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.data.isResponsesApiEnabledForProvider
import uk.jnna.chat.data.isAnthropicCacheEnabledForProvider
import uk.jnna.chat.data.anthropicCacheTtlForProvider
import uk.jnna.chat.data.local.ChatEntity
import uk.jnna.chat.data.local.NewChatPersistEntity
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.ModelThinkingCapabilities
import uk.jnna.chat.model.ContextBudget
import uk.jnna.chat.model.OpenAiServiceTiers
import uk.jnna.chat.model.apiModelName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun buildPromptRuntimeValues(
    now: java.util.Date,
    modelId: String,
    skillCatalog: String,
): Map<String, String> {
    val timeFormat = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
    val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    val sentDateFormat = java.text.SimpleDateFormat(
        PredefinedVariables.SENT_DATE_PATTERN,
        java.util.Locale.US,
    )
    return mapOf(
        PredefinedVariables.TIME to timeFormat.format(now),
        PredefinedVariables.DATE to dateFormat.format(now),
        PredefinedVariables.SENT_TIME to timeFormat.format(now),
        PredefinedVariables.SENT_DATE to sentDateFormat.format(now),
        PredefinedVariables.CURRENT_MODEL_ID to modelId,
        PredefinedVariables.MESSAGE_MODEL_ID to "",
        PredefinedVariables.MODEL_ID to modelId,
        PredefinedVariables.SKILL_CATALOG to skillCatalog,
    )
}

/**
 * Stateless builder for the LLM generation request. Extracted from ChatViewModel.
 * Reads configuration singletons only; holds NO mutable UI state.
 */
class GenerationRequestBuilder(
    private val settings: SettingsRepository,
    private val convRepo: ConversationRepository,
    private val providerRegistry: ProviderRegistry,
    private val appContext: Context,
    private val memoryDao: uk.jnna.chat.data.local.MemoryDao? = null,
    private val userProfileDao: uk.jnna.chat.data.local.UserProfileDao? = null,
) {
    data class ProviderKey(val providerName: String, val apiKey: String)

    /** Resolves the active provider+key for [modelId] and verifies configuration.
     *  Reports the problem through [report] and returns null when the provider is not configured. */
    internal fun resolveProviderKey(modelId: String, report: (String) -> Unit): ProviderKey? {
        val providerName = providerRegistry.providerForModel(modelId)
        val activeKey = settings.resolveActiveKey(providerName) ?: ""
        if (!providerRegistry.isConfigured(providerName, activeKey)) {
            val displayProviderName = providerDisplayName(
                providerName,
                settings.customProviders.value,
            )
            report(
                appContext.getString(
                    R.string.no_api_key_for_provider,
                    displayProviderName,
                )
            )
            return null
        }
        return ProviderKey(providerName, activeKey)
    }

    internal suspend fun prepareForegroundSend(
        target: ForegroundSendTarget,
        composer: ConversationComposerSnapshot,
        validationContext: Context,
        report: (String) -> Unit,
    ): ForegroundSendAdmission? {
        val startedNs = System.nanoTime()
        fun markStage(name: String) {
            uk.jnna.chat.util.DebugLog.sendStage(
                runId = target.runId,
                component = "prepare",
                stage = name,
                elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L,
            )
        }
        markStage("await-settings")
        settings.awaitInitialLoad()
        if (target.modelId.isBlank()) {
            report(validationContext.getString(R.string.no_model_selected))
            return null
        }
        markStage("await-provider")
        val selectedProvider = awaitProviderKey(target.modelId, report) ?: return null
        markStage("validate-provider")
        markStage("await-workspace")
        val workspace = target.newChatWorkspace?.awaitCaptured()
        markStage(if (target.wasNewChat) "new-conversation-snapshot" else "read-conversation")
        val conversationSnapshot = if (target.wasNewChat) {
            ChatEntity(
                id = target.conversationId,
                title = initialConversationTitle(
                    prompt = composer.text,
                    fallback = appContext.getString(R.string.new_chat),
                ),
                modelId = target.modelId,
                systemPromptId = workspace?.systemPromptId,
            )
        } else {
            convRepo.getConversation(target.conversationId) ?: return null
        }
        val settingsOverride = if (target.wasNewChat) {
            workspace?.conversationSettings
        } else {
            settings.conversationSettings.value[target.ownerId]
        }
        markStage("capture-generation-snapshot")
        val generationSnapshot = captureAdmissionSnapshot(
            conversationId = target.conversationId,
            runId = target.runId,
            modelId = target.modelId,
            conversationOverride = conversationSnapshot,
            conversationSettingsOverride = settingsOverride,
        )
        markStage("serialize-admission")
        return ForegroundSendAdmission(
            target = target,
            generationSnapshot = generationSnapshot,
            newConversation = conversationSnapshot.takeIf { target.wasNewChat },
            newConversationSettings = workspace?.conversationSettings,
            newChatPersistSnapshot = if (target.wasNewChat && workspace?.sessionLocal != true) {
                (workspace?.persisted ?: NewChatPersistEntity()).copy(
                    draftText = composer.text,
                    draftAttachments = composer.attachments
                        .takeIf(List<*>::isNotEmpty)
                        ?.let(Json::encodeToString),
                )
            } else {
                null
            },
        )
    }

    internal suspend fun awaitProviderKey(modelId: String, report: (String) -> Unit): ProviderKey? {
        providerRegistry.awaitInitialSync()
        return resolveProviderKey(modelId, report)
    }

    private fun resolveTranscriptionProviderName(model: String?): String =
        model?.let { providerRegistry.providerForModel(it) } ?: ""

    private fun resolveTranscriptionModelId(model: String?): String =
        model?.let {
            ModelId.parse(providerRegistry.canonicalModelId(it)).modelName
        } ?: ""

    private fun resolveTranscriptionApiKey(model: String?): String {
        model ?: return ""
        val providerName = providerRegistry.providerForModel(model)
        return settings.resolveActiveKey(providerName) ?: ""
    }

    private fun resolveTranscriptionBaseUrl(model: String?): String? {
        model ?: return null
        return providerRegistry.getEffectiveBaseUrl(providerRegistry.providerForModel(model))
    }

    // Image generation reuses the selected model's provider credentials (mirrors transcription).
    private fun resolveImageGenModelId(model: String?): String =
        model?.let {
            ModelId.parse(providerRegistry.canonicalModelId(it)).apiModelName
        } ?: ""

    private fun resolveImageGenApiKey(model: String?): String {
        model ?: return ""
        val providerName = providerRegistry.providerForModel(model)
        return settings.resolveActiveKey(providerName) ?: ""
    }

    private fun resolveImageGenBaseUrl(model: String?): String {
        model ?: return ""
        return providerRegistry.getEffectiveBaseUrl(providerRegistry.providerForModel(model)) ?: ""
    }

    fun buildEffectiveConversationSettings(conversationId: String): ConversationSettings {
        val overrides = settings.conversationSettings.value[conversationId]
            ?: ConversationSettings()
        return resolveEffectiveConversationSettings(overrides)
    }
    private fun resolveEffectiveConversationSettings(
        overrides: ConversationSettings,
    ): ConversationSettings {
        return ConversationSettings(
            contextWindow = ContextBudget.normalize(
                overrides.contextWindow ?: settings.maxContextWindow.value
            ),
            temperature = overrides.temperature ?: settings.defaultTemperature.value,
            maxTokens = overrides.maxTokens ?: settings.defaultMaxTokens.value,
            topP = overrides.topP ?: settings.defaultTopP.value,
            frequencyPenalty = overrides.frequencyPenalty ?: settings.defaultFrequencyPenalty.value,
            presencePenalty = overrides.presencePenalty ?: settings.defaultPresencePenalty.value,
            codeExecutionEnabled = overrides.codeExecutionEnabled ?: settings.codeExecutionEnabled.value,
            googleSearchEnabled = overrides.googleSearchEnabled ?: settings.googleSearchEnabled.value,
            openAiWebSearchEnabled = overrides.openAiWebSearchEnabled ?: true,
            // Sticky default: a conversation that never touched the hosted-search switch follows
            // the last position the user chose, so a new window does not silently reset to off.
            deepseekWebSearchEnabled =
                overrides.deepseekWebSearchEnabled ?: settings.deepseekWebSearchSticky.value,
            thinkingEnabled = overrides.thinkingEnabled ?: settings.thinkingEnabled.value,
            thinkingLevel = overrides.thinkingLevel ?: settings.thinkingLevel.value,
            thinkingBudgetEnabled = overrides.thinkingBudgetEnabled ?: settings.thinkingBudgetEnabled.value,
            thinkingBudgetTokens = overrides.thinkingBudgetTokens ?: settings.thinkingBudgetTokens.value,
            openAiServiceTierEnabled =
                overrides.openAiServiceTierEnabled ?: settings.openAiServiceTierEnabled.value,
            openAiServiceTier = OpenAiServiceTiers.normalize(
                overrides.openAiServiceTier ?: settings.openAiServiceTier.value,
            ),
            webSearchEnabled = if (settings.webSearchEnabled.value) (overrides.webSearchEnabled ?: true) else false,
            shellEnabled = if (settings.shellEnabled.value) (overrides.shellEnabled ?: true) else false,
            lowContextModeEnabled =
                overrides.lowContextModeEnabled ?: settings.localLowContextModeEnabled.value,
        )
    }

    /**
     * Captures every setting owned by one generation before its Room graph is admitted.
     *
     * The returned value contains only immutable/copy-on-capture data. Later settings edits can
     * affect the next Run, but not Compact preflight, Provider passes, or tool continuation for
     * this Run.
     */
    internal suspend fun captureAdmissionSnapshot(
        conversationId: String,
        runId: String,
        modelId: String,
        conversationOverride: ChatEntity? = null,
        resolvedPromptOverride: ResolvedPrompt? = null,
        conversationSettingsOverride: ConversationSettings? = null,
    ): GenerationAdmissionSnapshot {
        providerRegistry.awaitInitialSync()
        val selectedModelId = providerRegistry.canonicalModelId(modelId)
        val providerName = providerRegistry.providerForModel(selectedModelId)
        val effectiveSettings = if (conversationOverride != null) {
            resolveEffectiveConversationSettings(
                conversationSettingsOverride ?: ConversationSettings(),
            )
        } else {
            buildEffectiveConversationSettings(conversationId)
        }
        val frozenKey = settings.awaitActiveKey(providerName).orEmpty()
        check(providerRegistry.isConfigured(providerName, frozenKey)) {
            "Provider is no longer configured: $providerName"
        }
        val (baseConfig, context) = buildGenerationPair(
            providerName = providerName,
            modelId = selectedModelId,
            activeKey = frozenKey,
            resolvedSystemPrompt = null,
            resolvedUserPrepend = null,
            resolvedUserPostpend = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
        )
        val compactModel = settings.contextCompactModel.value
            ?.takeIf(String::isNotBlank)
            ?.let(providerRegistry::canonicalModelId)
            ?: selectedModelId
        val compactProviderName = providerRegistry.providerForModel(compactModel)
        val providerInstances = providerRegistry.generationSnapshot()
        val compactKey = if (compactProviderName == providerName) {
            frozenKey
        } else {
            settings.resolveActiveKey(compactProviderName).orEmpty()
        }
        val compactPreserveSystemPrompt = settings.contextCompactPreserveSystemPrompt.value
        val compactSystemPrompt = if (compactPreserveSystemPrompt) {
            resolveStandardSystemPromptForCompact(
                conversationId = conversationId,
                conversationOverride = conversationOverride,
                modelId = compactModel,
            )
        } else {
            settings.contextCompactPrompt.value
        }
        val (compactGenerationConfig, compactGenerationContext) = buildGenerationPair(
            providerName = compactProviderName,
            modelId = compactModel,
            activeKey = compactKey,
            resolvedSystemPrompt = compactSystemPrompt,
            resolvedUserPrepend = null,
            resolvedUserPostpend = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
        )
        val automaticCompact = AutomaticCompactConfig(
            enabled = settings.contextCompactEnabled.value,
            thresholdPercent = settings.contextCompactThresholdPercent.value,
            request = CompactRequest(
                model = compactModel,
                prompt = settings.contextCompactPrompt.value,
                retainLogicalMessages = settings.contextCompactRetainCount.value,
                preserveSystemPrompt = compactPreserveSystemPrompt,
            ),
            providerName = compactProviderName,
            apiKey = compactKey,
            baseUrl = providerRegistry.getEffectiveBaseUrl(compactProviderName),
            responsesApiEnabled = isResponsesApiEnabledForProvider(
                providerName = compactProviderName,
                builtInOpenAiEnabled = settings.openAiResponsesApiEnabled.value,
                customProviders = settings.customProviders.value,
            ),
            provider = providerInstances[compactProviderName],
            configured = providerRegistry.isConfigured(compactProviderName, compactKey),
            generationConfig = compactGenerationConfig,
            providerInstances = providerInstances,
            generationContext = compactGenerationContext.copy(
                webSearchApiKeys = context.webSearchApiKeys.toMap(),
                shellDevices = context.shellDevices.toList(),
            ),
        )
        val titleGenerationEnabled = settings.titleGenerationEnabled.value
        val ordinaryConfig = if (baseConfig.lowContextModeEnabled) {
            baseConfig.copy(
                effectiveSystemPrompt = null,
                userPrepend = null,
                userPostpend = null,
                assistantPrepend = null,
                assistantPostpend = null,
                promptTemplate = null,
                requestResolver = null,
            )
        } else resolvedPromptOverride?.let { override ->
            // Non-resolver path: the composed text is what the transport sends and what
            // GenerationApiPathBuilder prices, so memory joins it here too.
            val memory = injectionWithImageProtocol(conversationId)
            baseConfig.copy(
                effectiveSystemPrompt = MemoryPromptSection.applyTo(override.systemPrompt, memory),
                memoryInjection = memory,
                userPrepend = override.userPrepend,
                userPostpend = override.userPostpend,
                assistantPrepend = override.assistantPrepend,
                assistantPostpend = override.assistantPostpend,
            )
        } ?: run {
            val promptTemplate = capturePromptTemplate(
                currentId = conversationId,
                conversationOverride = conversationOverride,
                promptSettings = capturePromptSettings(),
            )
            val memory = injectionWithImageProtocol(conversationId)
            baseConfig.copy(
                effectiveSystemPrompt = null,
                userPrepend = null,
                userPostpend = null,
                assistantPrepend = null,
                assistantPostpend = null,
                promptTemplate = promptTemplate,
                requestResolver = createRequestResolver(promptTemplate, selectedModelId, memory),
                memoryInjection = memory,
            )
        }
        return GenerationAdmissionSnapshot(
            conversationId = conversationId,
            runId = runId,
            selectedModelId = selectedModelId,
            config = ordinaryConfig,
            context = context.copy(
                webSearchApiKeys = context.webSearchApiKeys.toMap(),
                shellDevices = context.shellDevices.toList(),
            ),
            providerInstances = providerInstances,
            automaticCompact = automaticCompact,
            titleGenerationEnabled = titleGenerationEnabled,
        )
    }

    /**
     * Captures only the system-prompt and tool-definition inputs needed by the context indicator.
     * Unlike Run admission this must work before a Provider has a usable key or endpoint.
     */
    internal suspend fun captureContextProjectionSnapshot(
        conversationId: String,
        modelId: String,
        systemPromptIdOverride: String? = null,
        // New Chat preview: the settings of the client's New Chat page, which has no saved entry.
        conversationSettingsOverride: ConversationSettings? = null,
    ): GenerationContextProjectionSnapshot {
        val selectedModelId = providerRegistry.canonicalModelId(modelId)
        val providerName = providerRegistry.providerForModel(selectedModelId)
        val effectiveSettings = conversationSettingsOverride
            ?.let(::resolveEffectiveConversationSettings)
            ?: buildEffectiveConversationSettings(conversationId)
        val (baseConfig, context) = buildGenerationPair(
            providerName = providerName,
            modelId = selectedModelId,
            activeKey = "",
            resolvedSystemPrompt = null,
            resolvedUserPrepend = null,
            resolvedUserPostpend = null,
            effectiveSettings = effectiveSettings,
            currentId = conversationId,
        )
        if (baseConfig.lowContextModeEnabled) {
            return GenerationContextProjectionSnapshot(
                config = baseConfig,
                context = context.copy(
                    webSearchApiKeys = context.webSearchApiKeys.toMap(),
                    shellDevices = context.shellDevices.toList(),
                ),
            )
        }
        val promptTemplate = capturePromptTemplate(
            currentId = conversationId,
            conversationOverride = null,
            promptSettings = capturePromptSettings(),
            systemPromptIdOverride = systemPromptIdOverride,
        )
        val resolved = resolvePromptTemplate(promptTemplate, selectedModelId)
        // The indicator prices the same text the wire will carry, memory block included.
        val memory = injectionWithImageProtocol(conversationId)
        return GenerationContextProjectionSnapshot(
            config = baseConfig.copy(
                effectiveSystemPrompt = MemoryPromptSection.applyTo(resolved.systemPrompt, memory),
                memoryInjection = memory,
                userPrepend = resolved.userPrepend,
                userPostpend = resolved.userPostpend,
                assistantPrepend = resolved.assistantPrepend,
                assistantPostpend = resolved.assistantPostpend,
                promptTemplate = promptTemplate,
            ),
            context = context.copy(
                webSearchApiKeys = context.webSearchApiKeys.toMap(),
                shellDevices = context.shellDevices.toList(),
            ),
        )
    }

    private fun buildGenerationPair(
        providerName: String,
        modelId: String,
        activeKey: String,
        resolvedSystemPrompt: String?,
        resolvedUserPrepend: String?,
        resolvedUserPostpend: String?,
        effectiveSettings: ConversationSettings,
        currentId: String,
    ): Pair<GenerationConfig, GenerationContext> {
        // 低上下文模式原本仅对本机模型生效；本机推理移除后开关保持惰性，
        // 设置管道原样保留，不再影响任何生成请求。
        val lowContextModeEnabled = false
        val imageGenModel = settings.imageGenModel.value
        val transcriptionModel = settings.imageTranscriptionModel.value
        val cacheProviders = settings.customProviders.value
        val cacheEnabled = settings.anthropicCacheEnabled.value
        val cacheTtl = settings.anthropicCacheTtl.value
        val transcriptionProviderName = resolveTranscriptionProviderName(transcriptionModel)
        val apiModelId = ModelId.parse(providerRegistry.canonicalModelId(modelId)).modelName
        // A custom endpoint may pin its own reasoning wire form; built-ins and untouched custom
        // providers stay on AUTO so the provider infers it per request.
        val thinkingDialect = settings.customProviders.value
            .firstOrNull { it.name == providerName || it.ownsIdentity(providerName) }
            ?.thinkingDialect
            ?: uk.jnna.chat.data.ThinkingDialect.AUTO
        val vendorFlavor = settings.customProviders.value
            .firstOrNull { it.name == providerName || it.ownsIdentity(providerName) }
            ?.vendorFlavor
            ?: uk.jnna.chat.data.VendorFlavor.AUTO
        // Web-search routing is a property of the endpoint's protocol, not the model name:
        // MiniMax only offers search on the Responses transport, so an active switch moves this
        // one generation to /v1/responses and back to Chat Completions when it is off.
        val webSearchRequested = effectiveSettings.deepseekWebSearchEnabled ?: false
        val responsesApiEnabled = isResponsesApiEnabledForProvider(
            providerName = providerName,
            builtInOpenAiEnabled = settings.openAiResponsesApiEnabled.value,
            customProviders = settings.customProviders.value,
        ) || (vendorFlavor == uk.jnna.chat.data.VendorFlavor.MINIMAX && webSearchRequested)
        val config = GenerationConfig(
            providerName = providerName,
            modelId = apiModelId,
            apiKey = activeKey,
            effectiveSystemPrompt = resolvedSystemPrompt,
            maxContextWindow = ContextBudget.normalize(
                effectiveSettings.contextWindow ?: settings.maxContextWindow.value
            ),
            thinkingEnabled = effectiveSettings.thinkingEnabled ?: settings.thinkingEnabled.value,
            thinkingLevel = effectiveSettings.thinkingLevel ?: settings.thinkingLevel.value,
            thinkingBudgetEnabled = effectiveSettings.thinkingBudgetEnabled ?: settings.thinkingBudgetEnabled.value,
            thinkingBudgetTokens = effectiveSettings.thinkingBudgetTokens ?: settings.thinkingBudgetTokens.value,
            deepseekWebSearchEnabled = effectiveSettings.deepseekWebSearchEnabled ?: false,
            thinkingDialect = thinkingDialect,
            vendorFlavor = vendorFlavor,
            protocol = settings.customProviders.value
                .firstOrNull { it.name == providerName || it.ownsIdentity(providerName) }
                ?.protocol
                ?: uk.jnna.chat.data.CustomEndpointProtocol.OPENAI,
            anthropicCacheEnabled = isAnthropicCacheEnabledForProvider(
                providerName,
                cacheEnabled,
                cacheProviders,
            ),
            anthropicCacheTtl = anthropicCacheTtlForProvider(providerName, cacheTtl, cacheProviders),
            baseUrl = providerRegistry.getEffectiveBaseUrl(providerName),
            userPrepend = resolvedUserPrepend,
            userPostpend = resolvedUserPostpend,
            lowContextModeEnabled = lowContextModeEnabled,
            temperature = effectiveSettings.temperature,
            maxTokens = effectiveSettings.maxTokens,
            topP = effectiveSettings.topP,
            frequencyPenalty = effectiveSettings.frequencyPenalty,
            presencePenalty = effectiveSettings.presencePenalty
        )
        val genCtx = GenerationContext(
            conversationId = currentId,
            // Keyed on THIS generation's model, not the UI's currently-selected one — a queued
            // or parallel-conversation generation must not inherit another conversation's model.
            imageTranscriptionEnabled =
                settings.imageTranscriptionEnabled.value &&
                    settings.imageTranscriptionEnabledModels.value.contains(modelId),
            imageTranscriptionModel = transcriptionModel,
            imageTranscriptionBatchSize = settings.imageTranscriptionBatchSize.value,
            imageTranscriptionPrompt = settings.imageTranscriptionPrompt.value,
            transcriptionProviderName = transcriptionProviderName,
            transcriptionModelId = resolveTranscriptionModelId(transcriptionModel),
            transcriptionApiKey = resolveTranscriptionApiKey(transcriptionModel),
            transcriptionBaseUrl = resolveTranscriptionBaseUrl(transcriptionModel)
        )
        return Pair(config, genCtx)
    }

    private data class PromptSettingsSnapshot(
        val activeSystemPromptId: String?,
        val systemPrompts: List<SystemPromptEntry>,
    )

    private fun capturePromptSettings() = PromptSettingsSnapshot(
        activeSystemPromptId = settings.activeSystemPromptId.value,
        systemPrompts = settings.systemPrompts.value.toList(),
    )

    /**
     * Preserved-Compact path: resolve the conversation's ordinary system prompt so the
     * compaction request carries exactly what a normal generation would send for the compact
     * model. Prompt variables are evaluated at admission; compaction is single-pass, so no
     * per-provider-pass re-resolution is required.
     */
    private suspend fun resolveStandardSystemPromptForCompact(
        conversationId: String,
        conversationOverride: ChatEntity?,
        modelId: String,
    ): String? {
        val promptTemplate = capturePromptTemplate(
            currentId = conversationId,
            conversationOverride = conversationOverride,
            promptSettings = capturePromptSettings(),
        )
        return resolvePromptTemplate(promptTemplate, modelId).systemPrompt
    }

    data class ResolvedPrompt(
        val systemPrompt: String?,
        val userPrepend: String?,
        val userPostpend: String?,
        val assistantPrepend: String? = null,
        val assistantPostpend: String? = null,
    )

    private suspend fun capturePromptTemplate(
        currentId: String,
        conversationOverride: ChatEntity?,
        promptSettings: PromptSettingsSnapshot,
        systemPromptIdOverride: String? = null,
    ): GenerationPromptTemplate = withContext(Dispatchers.Default) {
        val conversation = conversationOverride ?: convRepo.getConversation(currentId)
        val targetPromptId = systemPromptIdOverride
            ?: conversation?.systemPromptId
            ?: promptSettings.activeSystemPromptId
        val entry = promptSettings.systemPrompts.find { it.id == targetPromptId }
        GenerationPromptTemplate(
            systemItems = entry?.resolvedSystemItems?.toList().orEmpty(),
            userItems = entry?.resolvedUserItems?.toList()
                ?: PredefinedVariables.normalizeMessageTemplate(emptyList()),
            assistantItems = entry?.resolvedAssistantItems?.toList()
                ?: PredefinedVariables.normalizeMessageTemplate(emptyList()),
        )
    }

    /**
     * Reads the memory block for [conversationId], or null when the feature is off.
     *
     * Deliberately tolerant: a database hiccup must degrade to "no memory this turn", never to a
     * failed send — the transcript itself does not depend on it.
     */
    private suspend fun memoryInjectionFor(conversationId: String): MemoryInjection? {
        val dao = memoryDao ?: return null
        if (!settings.memoryEnabled.value) return null
        val rows = runCatching {
            dao.enabledByScope(uk.jnna.chat.data.local.MemoryScope.of(conversationId))
        }.getOrNull() ?: return null
        // The global layer is best-effort just like the conversation one: a read failure degrades
        // to "no global memory this turn", never to a failed send.
        val globalRows = runCatching {
            dao.enabledByScope(uk.jnna.chat.data.local.MemoryScope.USER)
        }.getOrNull().orEmpty()
        val profile = runCatching {
            userProfileDao?.allRows()
        }.getOrNull().orEmpty()
        return MemoryPromptSection.build(
            conversationId = conversationId,
            rows = rows,
            autoWrite = settings.memoryAutoWrite.value,
            profile = profile,
            globalRows = globalRows,
        )
    }

    /**
     * [memoryInjectionFor] plus the §10 image protocol.
     *
     * The two features share one injection object but **not** one switch: the protocol is injected
     * whenever a default image model is configured (§10.8.2), so turning memory off must not
     * silently stop the model from drawing. Memory itself stays gated by its own two switches.
     */
    private suspend fun injectionWithImageProtocol(conversationId: String): MemoryInjection? {
        val protocol = imageProtocolSection()
        val memory = memoryInjectionFor(conversationId)
        return when {
            memory != null -> if (protocol == null) memory else memory.copy(imageProtocol = protocol)
            protocol != null -> MemoryInjection.DISABLED.copy(imageProtocol = protocol)
            else -> null
        }
    }

    /**
     * The `<image_protocol>` block, or null when the bridge is not configured.
     *
     * "Configured" means a default image model is set — the same value the settings page and the
     * pending card read, so the model is never told it may draw while the UI offers no way to
     * confirm (§10.8.2). A read failure degrades to "not configured", never to a failed send.
     */
    private suspend fun imageProtocolSection(): String? =
        runCatching { ImageGenerationSettings(appContext).defaultModelNow() }.getOrNull()
            ?.let { MemoryPromptSection.IMAGE_PROTOCOL_TEXT }

    private fun createRequestResolver(
        promptTemplate: GenerationPromptTemplate,
        activeModel: String,
        memory: MemoryInjection? = null,
    ): ProviderRequestResolver = ProviderRequestResolver { messages, providerConfig ->
        val resolved = resolvePromptTemplate(promptTemplate, activeModel)
        // Memory is appended here, after the user's own prompt is resolved, so the wire text and
        // the fixed-cost estimate below are guaranteed to be the same string.
        val systemPrompt = MemoryPromptSection.applyTo(resolved.systemPrompt, memory)
        // One cost model per request: the fixed cost, the trimming and the indicator must agree.
        val costs = ContextCostModels.forModel(providerConfig.modelId)
        val fixedTokenCost = CostModelContextEstimator(costs).estimateFixed(
            systemPrompt = systemPrompt,
            tools = providerConfig.tools.orEmpty(),
            initialUserPrompt = null,
            codeExecutionEnabled = providerConfig.codeExecutionEnabled,
            googleSearchEnabled = providerConfig.googleSearchEnabled,
            openAiWebSearchEnabled = providerConfig.openAiWebSearchEnabled,
        )
        val providerTokenBudget =
            (providerConfig.maxContextWindow - fixedTokenCost).coerceAtLeast(1)
        val projectedMessages = projectGenerationInputMessages(
            messages = messages,
            includeImages = providerConfig.includeImages,
            userPrepend = resolved.userPrepend,
            userPostpend = resolved.userPostpend,
            assistantPrepend = resolved.assistantPrepend,
            assistantPostpend = resolved.assistantPostpend,
        )
        ProviderRequestInput(
            messages = prepareMessages(projectedMessages, providerTokenBudget, costs = costs),
            systemPrompt = systemPrompt,
        )
    }

    private suspend fun resolvePromptTemplate(
        promptTemplate: GenerationPromptTemplate,
        activeModel: String,
    ): ResolvedPrompt = withContext(Dispatchers.Default) {
        coroutineScope {
            val modelId = ModelId.parse(
                providerRegistry.canonicalModelId(activeModel),
            ).modelName
            val runtimeValues = buildPromptRuntimeValues(
                now = java.util.Date(),
                modelId = modelId,
                skillCatalog = "",
            )
            val perMessageValues = runtimeValues.filterKeys {
                it !in PredefinedVariables.PER_MESSAGE_VARS
            }

            fun resolveMessageTemplate(items: List<uk.jnna.chat.data.PromptTemplateItem>): Pair<String?, String?> {
                val parts = PredefinedVariables.splitMessageTemplate(items)
                val before = PredefinedVariables.compile(
                    parts.beforePrompt,
                    perMessageValues,
                    emptyMap(),
                ).takeIf(String::isNotEmpty)
                val after = PredefinedVariables.compile(
                    parts.afterPrompt,
                    perMessageValues,
                    emptyMap(),
                ).takeIf(String::isNotEmpty)
                return before to after
            }

            val userTemplate = resolveMessageTemplate(promptTemplate.userItems)
            val assistantTemplate = resolveMessageTemplate(promptTemplate.assistantItems)
            ResolvedPrompt(
                systemPrompt = PredefinedVariables.compile(
                    promptTemplate.systemItems,
                    runtimeValues,
                    emptyMap(),
                ).takeIf(String::isNotEmpty),
                userPrepend = userTemplate.first,
                userPostpend = userTemplate.second,
                assistantPrepend = assistantTemplate.first,
                assistantPostpend = assistantTemplate.second,
            )
        }
    }
}
