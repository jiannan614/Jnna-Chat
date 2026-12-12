package uk.jnna.chat.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import uk.jnna.chat.R
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.data.AutoBackupManager
import uk.jnna.chat.data.ConversationSettings
import uk.jnna.chat.data.DataExporter
import uk.jnna.chat.data.DataImporter
import uk.jnna.chat.data.forDisplay
import uk.jnna.chat.data.replaceCustomProviderIdsForDisplay


import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.ConversationSettingsTransferCoordinator
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.model.ChatConversation
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.service.AgoraForegroundService
import uk.jnna.chat.service.AppForegroundTracker
import uk.jnna.chat.util.SnackbarEvent
import uk.jnna.chat.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModel(
    application: Application,
    // [chatDao] and [settingsManager] are retained ONLY to pass to ImportExportManager,
    // which threads them into DataExporter/DataImporter (bulk data-layer utilities that
    // genuinely need raw DAO/DataStore). All other managers use repositories uniformly.
    private val database: uk.jnna.chat.data.local.ChatDatabase,
    private val chatDao: uk.jnna.chat.data.local.ChatDao,
    private val settingsManager: uk.jnna.chat.data.SettingsManager,
    private val appContext: Context,
    // All injected via AppContainer/ChatViewModelFactory — the single construction site.
    private val autoBackupManager: AutoBackupManager,
    conversationRepository: ConversationRepository,
    settingsRepository: SettingsRepository,
    conversationSettingsTransfers: ConversationSettingsTransferCoordinator,
    private val startProcessServices: () -> Unit,
    // Process-scoped generation singletons, shared with background task execution.
    private val providerRegistry: ProviderRegistry,
    private val conversationExecutionCoordinator: uk.jnna.chat.automation.ConversationExecutionCoordinator,
    private val generationRegistry: ConversationStateRegistry,
    // Process-scoped chat runtime shared by every client (see [ChatRuntime]).
    private val chatRuntime: ChatRuntime,
) : AndroidViewModel(application) {

    val settings: SettingsRepository = settingsRepository

    /** Memory management for the settings page: read-only list, single delete, clear. */
    val memories: kotlinx.coroutines.flow.Flow<List<uk.jnna.chat.data.local.MemoryEntity>> =
        database.memoryDao().observeAll()

    /** Every group member, so a shared memory can name the role that stored it (§4). */
    val groupMembers: kotlinx.coroutines.flow.Flow<List<uk.jnna.chat.data.local.GroupMemberEntity>> =
        database.groupDao().observeAllMembers()

    suspend fun updateMemory(memoryId: String, conversationId: String, content: String) {
        val scope = uk.jnna.chat.data.local.MemoryScope.of(conversationId)
        database.memoryDao().updateContent(
            id = memoryId,
            scope = scope,
            content = content.trim(),
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun deleteMemory(memoryId: String, conversationId: String) {
        database.memoryDao().delete(memoryId, uk.jnna.chat.data.local.MemoryScope.of(conversationId))
    }

    /**
     * The in-message card's read: this reply's memory operations, each joined to the live row.
     *
     * Reads the record table, never the message text. `MemoryMarkup` is the only parser of the
     * protocol block, and replies are stored already stripped, so re-deriving the operations from
     * the answer would be a second parser with a second set of bugs.
     */
    fun memoryOpsFor(messageId: String): kotlinx.coroutines.flow.Flow<List<uk.jnna.chat.data.local.MemoryOpRecordView>> =
        database.memoryDao().observeRecordsByMessageId(messageId)

    /**
     * Soft delete from the card: `enabled = false`.
     *
     * The row stays so the card can keep rendering what was removed, and
     * `MemoryPromptSection.build()`'s `filter { it.enabled }` stops injecting it from the next
     * request on. The settings page keeps its own hard delete ([deleteMemory]) — "删除" there means
     * remove the row, and this method is what the card's "不再记住" means instead.
     */
    suspend fun disableMemory(memoryId: String, conversationId: String): Boolean =
        setMemoryEnabled(memoryId, conversationId, enabled = false)

    /** The settings page's way back: re-enables a row the card stopped remembering. */
    suspend fun enableMemory(memoryId: String, conversationId: String): Boolean =
        setMemoryEnabled(memoryId, conversationId, enabled = true)

    private suspend fun setMemoryEnabled(
        memoryId: String,
        conversationId: String,
        enabled: Boolean,
    ): Boolean = database.memoryDao().setEnabled(
        id = memoryId,
        scope = uk.jnna.chat.data.local.MemoryScope.of(conversationId),
        enabled = enabled,
    ) > 0

    suspend fun clearMemoriesFor(conversationId: String) {
        database.memoryDao().deleteByScope(uk.jnna.chat.data.local.MemoryScope.of(conversationId))
    }

    suspend fun clearAllMemories() {
        database.memoryDao().clearAll()
    }

    // Global layer (commands in ChatViewModelGlobalMemory.kt): profile fields + shared events.
    val userProfile: kotlinx.coroutines.flow.Flow<List<uk.jnna.chat.data.local.UserProfileEntity>> = database.userProfileDao().observeAll()
    internal val memoryDatabase: uk.jnna.chat.data.local.ChatDatabase get() = database

    /**
     * Conversation/message persistence behind the repository layer. CRUD, cascade-delete,
     * branch-selection and stuck-message logic live in [ConversationRepository]; managers
     * receive the repository (not raw DAO) for a uniform boundary.
     */
    private val convRepo: ConversationRepository = conversationRepository
    private val conversationWorkspaces = ConversationWorkspaceStore(
        conversations = conversationRepository,
        settings = settingsRepository,
        transfers = conversationSettingsTransfers,
        scope = viewModelScope,
    )
    internal val messagePayloadHydration =
        ConversationMessagePayloadHydration(convRepo, appContext)
    private val composerDrafts = ComposerDraftController(
        persistence = conversationWorkspaces,
        conversations = conversationRepository,
    )
    internal val conversationComposer = ConversationComposerController(
        scope = viewModelScope,
        drafts = composerDrafts,
        processor = AttachmentImportProcessor(application),
    )
    val dataControl = DataControlController(
        conversations = conversationRepository,
        settings = settingsRepository,
        backupManager = autoBackupManager,
        backupSchedule = AndroidAutoBackupSchedulePort(application),
        scope = viewModelScope,
    )

    /**
     * Data export/import orchestration (native backup + Claude + GPT formats).
     * [chatDao] and [settingsManager] are passed through to [DataExporter]/[DataImporter]
     * which need raw DAO/DataStore for bulk cross-table operations.
     */
    val importExport = ImportExportManager(
        app = getApplication(),
        conversations = convRepo,
        database = database,
        chatDao = chatDao,
        settingsManager = settingsManager,
        conversationSettingsTransfers = conversationSettingsTransfers,
        scope = viewModelScope,
        emitSnackbar = { _snackbarMessage.emit(it) },
        onDataChanged = dataControl::refreshCounts,
    )

    internal val customModelConfiguration = CustomModelConfigurationController(
        providers = providerRegistry,
        conversations = convRepo,
        settings = settings,
        scope = viewModelScope,
        onModelReferenceReplaced = { oldModelId, newModelId ->
            selectionController.replaceActiveModelReference(oldModelId, newModelId)
        },
    )

    // [providerRegistry] is a constructor-injected, process-scoped singleton (see AppContainer)
    // so background task execution shares the same instance.

    /**
     * Startup jobs deferred until all StateFlow/property backing fields are
     * initialized — avoids the constructor this-escape where a Dispatchers.IO
     * coroutine accesses a field whose JVM backing field is still null.
     */
    private val startupMaintenance by lazy {
        StartupMaintenanceCoordinator(
            scope = viewModelScope,
            startAutoBackup = dataControl::startAutoBackup,
        )
    }

    private fun startInitJobs() {
        viewModelScope.launch {
            conversations.filterNotNull().first()
            startProcessServices()
            startupMaintenance.start()
        }
    }

    // Per-conversation generation lifecycle (IO scope, job, slot, race-free stop/persist tokens)
    // lives in [ConversationGenerationState], one per conversation via [generationRegistry].

    private val generationManager: GenerationManager get() = chatRuntime.generationManager

    override fun onCleared() {
        super.onCleared()
        // The runtime is process-scoped while this ViewModel is not; detaching the phone client
        // releases every reference the runtime holds to this ViewModel graph.
        chatRuntime.clients.detach(phoneClient)
        dataControl.destroy()
    }

    /** Nullable on purpose: the provider settings page recomposes one frame after a custom
     *  provider is deleted and must render gracefully instead of crashing. */
    fun getProviderInstanceOrNull(name: String): LlmProvider? = providerRegistry.getInstanceOrNull(name)

    internal val scrollRequests = ScrollRequestCoordinator()
    private val selectionController: ConversationSelectionController by lazy {
        ConversationSelectionController(
            scope = viewModelScope,
            conversations = convRepo,
            registry = generationRegistry,
            defaultModel = settings.selectedModel,
            validModels = settings.validChatModels(viewModelScope),
            scrollRequests = scrollRequests,
            renderStore = { renderStore },
            clearConversationGraph = { conversationUi.clearConversationGraph() },
            workspaces = conversationWorkspaces,
            abortRegeneration = { regenerationTransitions.abortCurrent() },
            onTreeMutationCommitted = { conversationId ->
                contextProjector.invalidate(conversationId)
            },
        )
    }

    /** Callback invoked when any send path (manual/queue/loop) accepts a message.
     *  ChatApp wires this to trigger a single haptics.confirm() for all three paths. */
    @Volatile var onSendAccepted: ((conversationId: String, messageId: String) -> Unit)? = null

    val currentActiveModel: StateFlow<String> get() = selectionController.currentActiveModel

    fun getProviderForModel(modelId: String): String = providerRegistry.providerForModel(modelId)

    /**
     * The exact `ProviderConfig.baseUrl` the request builder will hand this model's provider.
     *
     * The UI needs it because a vendor flavor is decided by host first: `dashscope.aliyuncs.com`
     * makes an endpoint QWEN even when the model id says `deepseek-…`. Judging from the model id
     * alone made the search switch disagree with the request that followed it.
     */
    fun effectiveBaseUrlForModel(modelId: String): String? =
        providerRegistry.getEffectiveBaseUrl(providerRegistry.providerForModel(modelId))

    // ── Auto Backup ───────────────────────────────────────────

    val conversations: StateFlow<List<ChatConversation>?> = convRepo.getAllConversations()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val currentConversationId: StateFlow<String?> get() = selectionController.currentConversationId
    val selectedConversationGenerationSnapshot: StateFlow<ConversationGenerationSnapshot>
        get() = selectionController.selectedConversationGenerationSnapshot
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val currentConversation: StateFlow<ChatConversation?> = currentConversationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else convRepo.observeConversation(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val unreadGenerationAcknowledger = UnreadGenerationAcknowledger(
        currentConversation = currentConversation,
        appForeground = AppForegroundTracker.foreground,
        chatPresented = AppForegroundTracker.chatPresented,
        conversations = convRepo,
        scope = viewModelScope,
        onConversationRead = { conversationId ->
            AgoraForegroundService.cancelTerminalNotification(appContext, conversationId)
        },
    )
    private val conversationUi = ConversationUiStateAssembler(
        conversations = convRepo,
        registry = generationRegistry,
        executionCoordinator = conversationExecutionCoordinator,
        currentConversationId = currentConversationId,
        scope = viewModelScope,
        onConversationLoadFailed = selectionController::failConversationLoad,
    )
    private val renderStore: ConversationRenderStore get() = conversationUi.renderStore

    /** This phone UI as a [ChatClient] of the process runtime; attached in init, detached in onCleared. */
    private val phoneClient: ChatClient = object : ChatClient {
        override val openConversationId: String? get() = currentConversationId.value
        override val renderStore: ConversationRenderStore get() = conversationUi.renderStore
        override fun isConversationVisible(conversationId: String): Boolean =
            AppForegroundTracker.isInForeground &&
                AppForegroundTracker.isChatPresented &&
                currentConversationId.value == conversationId
        override val branchTransitions: BranchReplacementTransitionCoordinator
            get() = regenerationTransitions
        override suspend fun awaitProjectedPath(conversationId: String, messageId: String) {
            combine(messages, currentConversationId) { path, openConversationId ->
                openConversationId != conversationId || path.any { it.id == messageId }
            }.first { projectedOrClosed -> projectedOrClosed }
        }
        override fun requestScrollToBottomAfter(
            conversationId: String,
            messageId: String,
            attachedOnly: Boolean,
        ) = scrollRequests.requestAbsoluteBottomAfter(conversationId, messageId, attachedOnly)
        override fun onSendAccepted(conversationId: String, messageId: String) {
            // Feedback belongs to the conversation on screen. A send from the new-chat page
            // qualifies because that page becomes this very conversation, but its id is only
            // published after acceptance, so it is matched via isNewChatMode rather than by id.
            val currentId = currentConversationId.value
            val targetsOpenConversation = currentId == conversationId ||
                (currentId == null && isNewChatMode.value)
            if (targetsOpenConversation) onSendAccepted?.invoke(conversationId, messageId)
        }
        override suspend fun applyCommittedNewConversationState(conversationId: String) =
            conversationWorkspaces.applyCommittedNewConversationState(conversationId)
        override suspend fun publishAcceptedNewConversation(
            conversationId: String,
            modelId: String,
            entryId: Long,
        ): Boolean = withContext(Dispatchers.Main.immediate) {
            selectionController.publishAcceptedConversationIfOriginStillOpen(
                conversationId,
                modelId,
                entryId,
            )
        }.also { selected ->
            if (selected) {
                // The send's own bottom scroll handles the first message; skip the open scroll.
                scrollRequests.suppressNextOpenScroll = true
                _firstMessageCommitted.tryEmit(conversationId)
            }
        }
        override suspend fun beginTreeMutation(conversationId: String, scrollToTarget: Boolean) =
            selectionController.beginTreeMutation(conversationId, scrollToTarget)
        override fun settleTreeMutation(requestId: Long?, targetMessageId: String?) =
            selectionController.markTreeMutationReady(requestId, targetMessageId)
        override fun failTreeMutation(requestId: Long?) = selectionController.failTreeMutation(requestId)
        override fun showSnackbar(message: String) = emitSnackbar(message)
        override fun openConversation(conversationId: String) {
            viewModelScope.launch { selectConversation(conversationId) }
        }
        override fun showShareText(text: String) {
            _conversationShareText.tryEmit(text)
        }
        override fun settleDeletedConversation(conversationId: String) =
            selectionController.settleDeletedSelectedConversation(conversationId)
        override fun isSubmissionFrozen(conversationId: String): Boolean =
            conversationComposerSubmission.isFrozen(conversationId)
        override fun onGenerationActivityChanged(conversationId: String, active: Boolean) =
            if (active) conversationUi.markActive(conversationId) else conversationUi.markIdle(conversationId)
    }
    val allMessages: StateFlow<List<ChatMessage>> = conversationUi.allMessages
    val loadedMessagesConversationId: StateFlow<String?> =
        conversationUi.loadedMessagesConversationId

    private val providerModelSync = ProviderModelSyncController(
        providers = providerRegistry,
        settings = settings,
        scope = viewModelScope,
    )
    private val providerModelSyncUi by lazy {
        // 4th arg: a refresh that failed while a node ran is a tunnel question, so the copied
        // diagnostics carry the engine's redacted log, not just the bare "general failure".
        ProviderModelSyncUiAdapter(providerModelSync, appContext.providerModelSyncUiText(), { message ->
            _snackbarMessage.emit(SnackbarEvent(message))
        }, { uk.jnna.chat.tunnel.tunnelDiagnosticsIfRunning(appContext) })
    }
    val isSyncingModels: StateFlow<Boolean> get() = providerModelSyncUi.isSyncing
    /** Copyable diagnostics of the last failed model refresh (no API key inside). */
    val modelSyncDiagnostics: StateFlow<String?> get() = providerModelSyncUi.lastFailureDiagnostics
    // replay=0: with replay=1 an Activity recreation (rotation) re-collected the flow and
    // re-showed the last snackbar. The 1-slot buffer keeps tryEmit lossless for slow collectors;
    // events emitted during the brief recreation gap are dropped rather than replayed stale.
    private val _snackbarMessage = MutableSharedFlow<SnackbarEvent>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val snackbarMessage = merge(_snackbarMessage, chatRuntime.snackbarEvents)
        .map { it.forDisplay(settings.customProviders.value) }
    fun displayText(text: String): String =
        replaceCustomProviderIdsForDisplay(text, settings.customProviders.value)

    fun emitSnackbar(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        viewModelScope.launch { _snackbarMessage.emit(SnackbarEvent(message, actionLabel, onAction)) }
    }
    private val _conversationShareText = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val conversationShareText = _conversationShareText
        .map { replaceCustomProviderIdsForDisplay(it, settings.customProviders.value) }

    private val _firstMessageCommitted = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val firstMessageCommitted = _firstMessageCommitted.asSharedFlow()

    /** PDF / text-file preview state shared by the existing UI consumers. */
    val mediaPreview = MediaPreviewState()

    val messages: StateFlow<List<ChatMessage>> = conversationUi.messages
    val isLoading: StateFlow<Boolean> = conversationUi.isLoading
    val generatingInConversationId: StateFlow<String?> =
        conversationUi.generatingInConversationId
    val generationSnapshot: StateFlow<ConversationGenerationSnapshot> =
        conversationUi.generationSnapshot

    /** Every conversation currently mutating its message tree through foreground generation or
     * headless Task/Loop execution. Drawer rows use this per-id set instead of the open
     * conversation's open UI loading mirror. */
    val generatingConversationIds: StateFlow<Set<String>> =
        generationRegistry.activeConversationIds
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val isSwitching: StateFlow<Boolean> get() = selectionController.isSwitching

    internal val regenerationTransitions = BranchReplacementTransitionCoordinator()
    val isNewChatMode: StateFlow<Boolean> get() = selectionController.isNewChatMode
    val newChatEntryId: StateFlow<Long> get() = selectionController.newChatEntryId
    val isTransitioningToNewChat: StateFlow<Boolean>
        get() = selectionController.isTransitioningToNewChat

    val pendingSystemPromptId: StateFlow<String?> =
        conversationWorkspaces.newChatSystemPromptId

    fun setPendingSystemPrompt(promptId: String?) {
        conversationWorkspaces.setSystemPrompt(NEW_CHAT_WORKSPACE_ID, promptId)
    }

    val pendingConversationSettings: StateFlow<ConversationSettings?> =
        conversationWorkspaces.newChatConversationSettings
    internal val compactUi = ConversationCompactUiCoordinator(
        currentConversationId = currentConversationId,
        registry = generationRegistry,
        scope = viewModelScope,
        configuredModel = { settings.contextCompactModel.value },
        currentModel = { currentActiveModel.value },
        configuredPrompt = { settings.contextCompactPrompt.value },
        configuredRetainCount = { settings.contextCompactRetainCount.value },
        configuredPreserveSystemPrompt = { settings.contextCompactPreserveSystemPrompt.value },
        compactManual = { request ->
            generationController.compactManual(currentConversationId.value, request)
        },
        failureMessage = { result -> compactFailureMessage(appContext, result) },
        onFailure = { message -> emitSnackbar(message) },
    )
    fun setConversationSettings(convId: String?, value: ConversationSettings?) =
        conversationWorkspaces.setConversationSettings(convId ?: NEW_CHAT_WORKSPACE_ID, value)
    internal fun updateConversationSettings(convId: String?, update: (ConversationSettings) -> ConversationSettings) =
        conversationWorkspaces.updateConversationSettings(convId ?: NEW_CHAT_WORKSPACE_ID, update)
    private val contextProjector by lazy {
        ConversationContextProjector(
            conversations = convRepo,
            requestBuilder = chatRuntime.requestBuilder,
            generationManager = { generationManager },
            generationErrorFormatter = { raw ->
                normalizePersistedGenerationErrorText(appContext, raw)
            },
            newChatSystemPromptId = { pendingSystemPromptId.value },
            newChatConversationSettings = { pendingConversationSettings.value },
        )
    }

    internal val conversationContextProjection: StateFlow<ConversationContextProjection>
        get() = contextProjector.projection

    internal fun requestConversationContext(
        conversationId: String?,
        selectedBranchesJson: String?,
        selectedModelId: String,
        tokenBudget: Int,
    ) = contextProjector.request(
        viewModelScope,
        conversationId,
        selectedBranchesJson,
        selectedModelId,
        tokenBudget,
    )

    private val generationController: MessageGenerationController
        get() = chatRuntime.messageGeneration

    /** Group fan-out (§3/§9.3): routing, per-member admissions and the serial tail. */
    private val groupTurns: ChatGroupTurnCoordinator by lazy {
        ChatGroupTurnCoordinator(
            groupDao = { database.groupDao() }, factDao = { database.groupFactCardDao() },
            providers = providerRegistry,
            settings = settings,
            turnLauncher = { generationController.groupTurnLauncher },
            toChatMessage = { it.toUiChatMessage(appContext) },
            memoryDao = { database.memoryDao() }, profileDao = { database.userProfileDao() }, chatDao = { database.chatDao() },
        )
    }
    /** 决定 S: video is always confirmed first; the gate runs before anything is frozen or sent. */
    internal val conversationComposerSubmission by lazy {
        ConversationComposerSubmissionController(
            scope = viewModelScope,
            composers = conversationComposer,
            drafts = composerDrafts,
            captureTarget = { ownerId ->
                generationController.captureForegroundSendTarget(
                    ownerId = ownerId,
                    currentId = currentConversationId.value,
                    isNewChatMode = isNewChatMode.value,
                    newChatEntryId = newChatEntryId.value,
                    modelId = currentActiveModel.value,
                    captureNewChatWorkspace = conversationWorkspaces::captureNewChatSnapshot,
                )
            },
            prepare = { target, composer ->
                generationController.prepareForegroundSend(target, composer, phoneClient)
            },
            send = { admission, text, attachments, onAccepted ->
                // A group conversation fans one message out to its members (§3/§9.3). Member 1
                // still goes through the ordinary send (its own snapshot), so Stop, queueing and
                // the primary generation keep their existing semantics; members 2..N are chained
                // by the serial driver once it settles.
                val choice = groupTurns.resolveSend(
                    admission.target.conversationId, text, admission.generationSnapshot,
                )
                val memberOne = choice?.first?.let { admission.copy(generationSnapshot = it.snapshot) }
                    ?: admission
                val acceptance = generationController.sendMessage(
                    memberOne, text, attachments, onAccepted, phoneClient,
                )
                if (choice?.plan != null && acceptance is SendAcceptance.Direct) {
                    viewModelScope.launch {
                        // §9.1: 消息落盘 → 贴标签 → decision/progress 更新 FactCard. Both writes
                        // are diagnostics-grade side effects: a failure must never lose the send.
                        runCatching {
                            val group = database.groupDao().group(acceptance.conversationId)
                            if (group != null) {
                                val members = database.groupDao().members(acceptance.conversationId)
                                val tags = uk.jnna.chat.group.GroupTagEngine.tag(
                                    text = text,
                                    memberNames = members.map { it.name },
                                    triggers = members.flatMap { it.triggers },
                                )
                                database.chatDao().updateMessageTags(
                                    acceptance.messageId,
                                    uk.jnna.chat.group.MessageTags.encode(tags),
                                )
                                uk.jnna.chat.group.GroupFactCardWriter.cardFor(
                                    groupId = acceptance.conversationId,
                                    messageId = acceptance.messageId,
                                    text = text,
                                    tags = tags,
                                    now = System.currentTimeMillis(),
                                )?.let { card ->
                                    val existing = database.groupFactCardDao()
                                        .cards(acceptance.conversationId)
                                        .firstOrNull { it.id == card.id }
                                    database.groupFactCardDao().upsert(
                                        if (existing == null) {
                                            card
                                        } else {
                                            card.copy(
                                                sourceMsgIdsJson =
                                                    uk.jnna.chat.group.GroupFactCardWriter
                                                        .mergeSourceIds(existing.sourceMsgIdsJson, acceptance.messageId),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                        try {
                            groupTurns.continueAfterFirst(
                                conversationId = acceptance.conversationId,
                                userMessageId = acceptance.messageId,
                                plan = choice.plan,
                            )
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            uk.jnna.chat.util.DebugLog.e("GroupTurn", "group tail failed", error)
                        }
                    }
                }
                acceptance
            },
            onAcceptedClearFailed = { _, retry ->
                emitSnackbar(
                    message = appContext.getString(R.string.composer_clear_failed),
                    actionLabel = appContext.getString(R.string.retry),
                    onAction = retry,
                )
            },
        )
    }

    fun updateConversationSetting(
        convId: String?,
        update: (ConversationSettings) -> ConversationSettings,
    ) = conversationWorkspaces.updateConversationSettings(convId ?: NEW_CHAT_WORKSPACE_ID, update)

    val switchingScrollRequest: StateFlow<SwitchingScrollRequest?> =
        selectionController.switchingScrollRequest

    fun completeSwitchingScroll(requestId: Long): Boolean =
        selectionController.completeSwitchingScroll(requestId)

    fun failSwitchingScroll(requestId: Long, reason: String) =
        selectionController.failSwitchingScroll(requestId, reason)

    init {
        chatRuntime.clients.attach(phoneClient)
        startInitJobs()
        unreadGenerationAcknowledger.start()
        conversationUi.start()
    }

    fun getCurrentVersion(): String {
        return try { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
    }
    suspend fun searchMessages(query: String, limit: Int = 20) = convRepo.searchMessages(query, limit)
    fun createNewChat() = selectionController.createNewChat()

    /**
     * §10: 新建群聊. The conversation row is created eagerly (unlike a plain new chat, which is
     * materialized on first send) because the group row must exist before the user can add members.
     * `groups.id == conversationId` (§4), so one write each is enough.
     */
    fun createNewGroupChat(onOpened: (String) -> Unit = {}) {
        viewModelScope.launch {
            val name = appContext.getString(R.string.group_default_name)
            val conversationId = convRepo.createConversation(title = name)
            database.groupDao().upsertGroup(
                uk.jnna.chat.data.local.GroupEntity(
                    id = conversationId,
                    name = name,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            selectionController.selectConversation(conversationId, hapticOnCompletion = false)
            onOpened(conversationId)
        }
    }

    /** Group members of one group; the settings page edits exactly these rows. */
    fun groupMembers(groupId: String): kotlinx.coroutines.flow.Flow<List<uk.jnna.chat.data.local.GroupMemberEntity>> =
        database.groupDao().observeMembers(groupId)

    fun group(conversationId: String) =
        database.groupDao().observeGroup(conversationId)

    /** §10: the group settings page is a real screen; this is the conversation it is open for. */
    private val _groupSettingsTarget = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val groupSettingsTarget: kotlinx.coroutines.flow.StateFlow<String?> = _groupSettingsTarget

    fun openGroupSettings(conversationId: String) { _groupSettingsTarget.value = conversationId }

    fun closeGroupSettings() { _groupSettingsTarget.value = null }

    /** Every group conversation id, so the drawer can mark those rows (§10). */
    val groupConversationIds: kotlinx.coroutines.flow.Flow<List<String>> =
        database.groupDao().observeGroupIds()

    /** 群聊大修: every group write goes through one writer (see [GroupSettingsWriter]). */
    private val groupSettings = GroupSettingsWriter(
        groupDao = { database.groupDao() },
        renameConversation = { id, name -> chatRuntime.conversationLifecycle.rename(id, name) },
    )

    /** §6.2: create or edit one member. */
    suspend fun saveGroupMember(member: uk.jnna.chat.data.local.GroupMemberEntity) =
        groupSettings.saveMember(member)

    suspend fun deleteGroupMember(memberId: String, groupId: String) =
        groupSettings.deleteMember(memberId, groupId)

    /** §2.4 / §5.2: avatar, image model, per-turn image cap — any group-level field. */
    suspend fun updateGroup(
        conversationId: String,
        edit: (uk.jnna.chat.data.local.GroupEntity) -> uk.jnna.chat.data.local.GroupEntity,
    ) = groupSettings.update(conversationId, edit)

    /** §6.1: rename the group. The conversation title follows so the drawer row stays truthful. */
    suspend fun renameGroup(conversationId: String, name: String) =
        groupSettings.rename(conversationId, name)

    /** §3: the group-level listening mode (全听 / 程序判断). */
    suspend fun setGroupListenMode(conversationId: String, listenMode: String) =
        groupSettings.setListenMode(conversationId, listenMode)

    internal fun restoreNewChatDestination(onFailure: (() -> Unit)? = null) =
        selectionController.restoreNewChatDestination(onFailure)

    fun selectConversation(id: String, hapticOnCompletion: Boolean = true) =
        selectionController.selectConversation(id, hapticOnCompletion).also { chatRuntime.resumeVideoJobs(id) }

    internal fun restoreConversationDestination(id: String, onFailure: (() -> Unit)? = null) =
        selectionController.restoreConversationDestination(id, onFailure)

    fun forkConversationFrom(messageId: String? = null, onResult: (Boolean) -> Unit = {}): Boolean =
        chatRuntime.conversationForkShare.fork(phoneClient, messageId, onResult)

    fun shareGeneration(assistantMessageId: String) =
        chatRuntime.conversationForkShare.shareGeneration(phoneClient, assistantMessageId)

    fun shareMessages(messageIds: Set<String>) =
        chatRuntime.conversationForkShare.shareMessages(phoneClient, messageIds)

    fun renameConversation(id: String, newTitle: String) =
        chatRuntime.conversationLifecycle.rename(id, newTitle)

    fun setConversationPinned(id: String, pinned: Boolean) = chatRuntime.conversationLifecycle.setPinned(id, pinned)
    fun setConversationArchived(id: String, archived: Boolean) = chatRuntime.conversationLifecycle.setArchived(id, archived)

    fun generateTitle(conversationId: String) =
        generationController.generateTitle(conversationId, phoneClient)

    fun setConversationSystemPrompt(id: String, promptId: String?) =
        conversationWorkspaces.setSystemPrompt(id, promptId)

    fun setActiveModel(model: String) = selectionController.setActiveModel(model)

    fun deleteConversation(
        id: String,
        expectedMessageIds: Set<String>? = null,
        onResult: (Boolean) -> Unit = {},
    ): Boolean = chatRuntime.conversationLifecycle.delete(phoneClient, id, expectedMessageIds, onResult)

    fun isConversationDeleteLocked(id: String): Boolean = chatRuntime.clients.isSubmissionFrozen(id)

    /**
     * Deletes a message and all its descendants (BFS cascade).
     * Hidden tool_/result_ children are included in the cascade.
     * Attachments, embeddings, and branch selections are cleaned up.
     * Returns the count of deleted messages (for the confirmation dialog).
     */
    fun deleteMessage(
        messageId: String,
        onResult: ((Boolean) -> Unit)? = null,
    ): Int {
        if (isSwitching.value) {
            onResult?.invoke(false)
            return 0
        }
        return generationController.deleteMessage(
            origin = phoneClient,
            conversationId = currentConversationId.value,
            messageId = messageId,
            snapshot = renderStore.allMessages,
            onResult = onResult,
        )
    }

    private val currentRuntimeFacade = CurrentConversationRuntimeFacade(
        currentConversationId = currentConversationId,
        registry = generationRegistry,
        scope = viewModelScope,
    )
    internal val queuedSends: StateFlow<List<QueuedSend>> get() = currentRuntimeFacade.queuedSends
    val isStopping: StateFlow<Boolean> get() = currentRuntimeFacade.isStopping

    fun removeQueuedSend(id: String) = currentRuntimeFacade.removeQueuedSend(id)
    fun sendQueuedNow() = currentRuntimeFacade.requestQueueDrain()

    fun stopGeneration() = chatRuntime.generationStop.stop(currentConversationId.value, phoneClient)

    fun regenerate(messageId: String): Boolean = generationController.regenerate(
        origin = phoneClient,
        conversationId = currentConversationId.value,
        messageId = messageId,
        modelId = currentActiveModel.value,
        visiblePath = messages.value.toList(),
    )

    fun switchBranch(parentId: String?, currentMessageId: String, direction: Int) =
        selectionController.switchBranch(parentId, currentMessageId, direction)

    suspend fun editMessage(messageId: String, newText: String): Boolean =
        generationController.editMessage(
            origin = phoneClient,
            conversationId = currentConversationId.value,
            messageId = messageId,
            newText = newText,
            modelId = currentActiveModel.value,
            visiblePath = messages.value.toList(),
        )

    suspend fun fetchModelsForProvider(name: String): List<String> = providerModelSyncUi.fetchModelsForProvider(name)

    fun computeProviderFingerprint(): String = providerModelSyncUi.computeFingerprint()

    fun fetchAvailableModels() = providerModelSyncUi.fetchAvailableModels()

}
