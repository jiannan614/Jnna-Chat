package uk.jnna.chat.di

import android.app.Application
import android.content.Context
import uk.jnna.chat.data.SettingsManager
import uk.jnna.chat.data.local.ChatDao
import uk.jnna.chat.data.local.ChatDatabase
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.ConversationSettingsTransferCoordinator
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.data.AutoBackupManager
import uk.jnna.chat.automation.ConversationExecutionCoordinator
import uk.jnna.chat.service.MaintenanceDebtWorker
import uk.jnna.chat.viewmodel.ChatRuntime
import uk.jnna.chat.viewmodel.ChatViewModelFactory
import uk.jnna.chat.viewmodel.ConversationStateRegistry
import uk.jnna.chat.viewmodel.ProviderRegistry
import kotlinx.coroutines.launch

/**
 * Centralized dependency container (manual DI).
 *
 * Replaces the ad-hoc dependency creation previously spread across MainActivity.
 * The validated database is injected by AgoraApplication's startup gate; all shared
 * dependencies are then created once and reused.
 *
 * This is a stepping stone toward a full DI framework (Hilt/Koin);
 * for a single-module project it provides sufficient decoupling and
 * testability without annotation processing overhead.
 */
class AppContainer(
    private val appContext: Context,
    val database: ChatDatabase,
) {
    private val application = appContext.applicationContext as Application

    private fun currentAppVersion(): String =
        try {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }

    /** App-lifetime scope that backs the shared settings StateFlows.
     *  The handler is the last line of defense: children launched directly on this scope
     *  (settings sync) have no other parent to report to, and an
     *  uncaught exception here would otherwise kill the whole process. */
    private val appScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
                uk.jnna.chat.util.DebugLog.e("AppContainer", "Uncaught in appScope", e)
            }
    )

    // ── Data Layer ────────────────────────────────────────────

    val settingsManager: SettingsManager by lazy { SettingsManager(appContext) }
    val chatDao: ChatDao by lazy { database.chatDao() }

    // ── Repositories ──────────────────────────────────────────

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(chatDao = chatDao, database = database)
    }

    @Volatile
    private var processServicesStarted = false

    /** Starts necessary process work after the narrow conversation list has published. */
    @Synchronized
    fun startProcessServices() {
        if (processServicesStarted) return
        providerRegistry.ensureStarted()
        processServicesStarted = true
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (database.maintenanceDebtDao().hasDebt()) MaintenanceDebtWorker.schedule()
            } catch (error: Exception) {
                uk.jnna.chat.util.DebugLog.e(
                    "AppContainer",
                    "Failed to schedule maintenance debt",
                    error,
                )
            }
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            conversationSettingsTransfers.replayPending()
        }
    }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(
            settingsManager,
            appScope,
            touchConversationData = { conversationId ->
                conversationRepository.touchConversationData(conversationId)
            },
        )
    }
    val conversationSettingsTransfers: ConversationSettingsTransferCoordinator by lazy {
        ConversationSettingsTransferCoordinator(conversationRepository, settingsRepository)
    }

    // ── Generation singletons (process-scoped) ────────────────
    // [providerRegistry] holds the live provider map the
    // generation pipeline reads and runs the long-lived credential/model sync jobs.

    val providerRegistry: ProviderRegistry by lazy {
        ProviderRegistry(
            settingsRepository,
            conversationRepository,
            appScope,
            currentAppVersion(),
        )
    }

    /** Serializes every generation touching the same conversation. */
    val conversationExecutionCoordinator: ConversationExecutionCoordinator by lazy {
        ConversationExecutionCoordinator()
    }

    /** Foreground generation slots survive Activity/ViewModel recreation within this process. */
    val conversationStateRegistry: ConversationStateRegistry by lazy {
        ConversationStateRegistry { attachments ->
            appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                conversationRepository.deleteUnreferencedDraftAttachmentFiles(attachments)
            }
        }
    }

    // ── Auto Backup ───────────────────────────────────────────

    val autoBackupManager: AutoBackupManager by lazy {
        AutoBackupManager(appContext, settingsManager)
    }

    // Process-scoped chat runtime shared by every client.
    val chatRuntime: ChatRuntime by lazy {
        ChatRuntime(
            application = application,
            appContext = appContext,
            conversations = conversationRepository,
            settings = settingsRepository,
            registry = conversationStateRegistry,
            providerRegistry = providerRegistry,
            executionCoordinator = conversationExecutionCoordinator,
            scope = appScope,
            memoryDao = database.memoryDao(),
            userProfileDao = database.userProfileDao(),
            chatDao = chatDao,
        )
    }

    // ── ViewModel Factory ─────────────────────────────────────

    fun chatViewModelFactory(): ChatViewModelFactory =
        ChatViewModelFactory(
            application, database, chatDao, settingsManager, appContext,
            autoBackupManager, conversationRepository, settingsRepository, conversationSettingsTransfers,
            ::startProcessServices, providerRegistry,
            conversationExecutionCoordinator, conversationStateRegistry,
            chatRuntime,
        )
}
