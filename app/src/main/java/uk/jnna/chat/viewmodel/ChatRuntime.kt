package uk.jnna.chat.viewmodel

import android.app.Application
import android.content.Context
import uk.jnna.chat.R
import uk.jnna.chat.automation.ConversationExecutionCoordinator
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.util.SnackbarEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Process-scoped chat runtime shared by every client of this process. It lives for the whole
 * process on the app scope, so chat work it owns keeps running when no Activity or ViewModel
 * exists.
 *
 * It owns the foreground generation core and the message commands (send, regenerate, edit,
 * delete, compact, stop) plus the conversation commands (rename, delete, fork, share). Commands
 * name their conversation and origin client explicitly. Per-client state (open conversation,
 * scroll, composer drafts, new-chat workspace) stays with each client.
 */
class ChatRuntime(
    application: Application,
    appContext: Context,
    conversations: ConversationRepository,
    settings: SettingsRepository,
    registry: ConversationStateRegistry,
    providerRegistry: ProviderRegistry,
    executionCoordinator: ConversationExecutionCoordinator,
    private val scope: CoroutineScope,
    private val memoryDao: uk.jnna.chat.data.local.MemoryDao? = null,
    private val userProfileDao: uk.jnna.chat.data.local.UserProfileDao? = null,
    private val chatDao: uk.jnna.chat.data.local.ChatDao? = null,
) {
    // replay=0: events raised while no client is collecting are dropped rather than replayed
    // stale to the next client. The 1-slot buffer keeps tryEmit lossless for slow collectors.
    private val _snackbarEvents = MutableSharedFlow<SnackbarEvent>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Clients currently attached to this runtime (see [ChatClient]). */
    internal val clients = ChatClients()

    /** Runtime-wide messages every connected client may show. */
    val snackbarEvents: SharedFlow<SnackbarEvent> = _snackbarEvents.asSharedFlow()

    /** §10 bridge; null when no DAO is available, which disables markup-driven image jobs. */
    internal val imageBridge: ImageBridgeDispatcher? by lazy {
        val dao = chatDao ?: return@lazy null
        ImageBridgeDispatcher(
            appContext = appContext,
            settings = settings,
            providerRegistry = providerRegistry,
            patchChannel = ImageMessagePatchChannel(
                chatDao = dao,
                onPatched = clients::invalidateMessagePayload,
            ),
            scope = scope,
        ).also {
            ImageBridgeHolder.dispatcher = it
            // §16: a fresh dispatcher owns no jobs, so a stale lock from a previous runtime must
            // not keep the composer's send button disabled.
            ImageBridgeHolder.setBusyConversations(emptySet())
        }
    }

    /** Design decision: one-shot check of video jobs that outlived their local pass. Never submits. */
    internal val videoJobResumer: VideoJobResumer? by lazy {
        val dao = chatDao ?: return@lazy null
        VideoJobResumer(
            appContext = appContext,
            chatDao = dao,
            settings = settings,
            providerRegistry = providerRegistry,
            patchChannel = ImageMessagePatchChannel(
                chatDao = dao,
                onPatched = clients::invalidateMessagePayload,
            ),
        )
    }

    /** Called when a conversation is opened; a no-op when there is nothing to resume. */
    fun resumeVideoJobs(conversationId: String) {
        val resumer = videoJobResumer ?: return
        scope.launch { resumer.resumeConversation(conversationId) }
    }

    internal val generationManager: GenerationManager by lazy {
        GenerationManager(
            app = application,
            conversations = conversations,
            context = appContext,
            customProviders = { settings.customProviders.value },
            memoryDao = memoryDao,
            userProfileDao = userProfileDao,
            globalWriteEnabled = { settings.memoryGlobalWrite.value },
            imageBridge = imageBridge,
        )
    }

    /** Stateless request assembly shared by every command; context previews read it too. */
    internal val requestBuilder = GenerationRequestBuilder(
        settings = settings,
        convRepo = conversations,
        providerRegistry = providerRegistry,
        appContext = appContext,
        memoryDao = memoryDao,
        userProfileDao = userProfileDao,
    )

    internal val messageGeneration: MessageGenerationController by lazy {
        MessageGenerationController(
            scope = scope,
            application = application,
            appContext = appContext,
            convRepo = conversations,
            settings = settings,
            registry = registry,
            generationManagerProvider = { generationManager },
            requestBuilder = requestBuilder,
            payloadBuilder = MessagePayloadBuilder(),
            providerRegistry = providerRegistry,
            executionCoordinator = executionCoordinator,
            clients = clients,
            onSnackbar = { message -> _snackbarEvents.tryEmit(SnackbarEvent(message)) },
            imageBridge = imageBridge,
        )
    }

    internal val generationStop: GenerationStopAdapter by lazy {
        GenerationStopAdapter(
            registry = registry,
            clients = clients,
            finalizer = GenerationFinalizer(conversations),
            failureText = { appContext.getString(R.string.failed_to_generate) },
        )
    }

    internal val conversationLifecycle = ConversationLifecycleController(
        conversations = conversations,
        scope = scope,
        clients = clients,
        // Automation loops are gone; deleting a conversation has nothing to stop besides its Run.
        stopLoop = {},
        tryWithConversationLock = { conversationId, block ->
            executionCoordinator.tryWithConversationLock(conversationId) { block() }
        },
        // §13.5: image jobs belong to the session, so removing a conversation's runtime state must
        // stop them — a late patch into a deleted row would only leave an orphan file behind.
        removeRuntime = { conversationId ->
            imageBridge?.registry?.cancelConversation(conversationId)
            registry.remove(conversationId)
        },
        stopGeneration = { conversationId, origin -> generationStop.stop(conversationId, origin) },
        deletedElsewhereText = { appContext.getString(R.string.conversation_deleted_elsewhere) },
    )

    internal val conversationForkShare = ConversationForkShareController(
        service = ConversationForkShareService(
            conversations,
            settings,
            File(application.filesDir, "fork-attachments"),
        ),
        scope = scope,
        forkFailureText = { reason -> appContext.getString(R.string.conversation_fork_failed, reason) },
        shareFailureText = { reason -> appContext.getString(R.string.conversation_share_failed, reason) },
    )

    init {
        // The runtime is the registry's single, process-lifetime callback owner.
        registry.attachUiCallbacks(this) { state ->
            state.onActive = { conversationId ->
                // Published synchronously with the slot claim so Stop and edit closure are immediate.
                clients.generationActivityChanged(conversationId, active = true)
            }
            state.onIdle = { conversationId ->
                clients.generationActivityChanged(conversationId, active = false)
            }
            state.onStreamCommit = clients::commitTerminalStreamingMessage
            state.onQueueDrainRequested = { settledState ->
                settledState.scope.launch {
                    messageGeneration.drainQueuedAfterGeneration(settledState)
                }
            }
        }
    }
}
