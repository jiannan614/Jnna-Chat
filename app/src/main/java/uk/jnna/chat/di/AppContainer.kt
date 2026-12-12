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
import uk.jnna.chat.tunnel.TunnelAutoStart
import uk.jnna.chat.tunnel.TunnelEngineController
import uk.jnna.chat.tunnel.TunnelEngineProvider
import uk.jnna.chat.viewmodel.ChatRuntime
import uk.jnna.chat.viewmodel.ChatViewModelFactory
import uk.jnna.chat.viewmodel.ConversationStateRegistry
import uk.jnna.chat.viewmodel.ProviderRegistry
import kotlinx.coroutines.flow.first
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
    val providerRoutingStore: uk.jnna.chat.data.ProviderRoutingStore by lazy {
        uk.jnna.chat.data.ProviderRoutingStore(appContext)
    }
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
        proxySettingsSynchronizer.start()
        processServicesStarted = true
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            migrateRoutingLocalProxy()
        }
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 48: bring the tunnel back if it was on when the process died. Delayed by a moment so it
            // never competes with the first frame or with the database gate.
            kotlinx.coroutines.delay(600)
            runCatching { tunnelAutoStart.runIfNeeded() }
        }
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

    /**
     * G18 / 48: the stored proxy settings → live routing bridge.
     *
     * Started at process start rather than from a screen, because a proxy the user configured
     * yesterday has to be in force for a background generation too — not only while the settings
     * page happens to be open.
     *
     * 48 removed the second half of the old design: the tunnel used to hold "the proxy slot", so a
     * settings change had to be suspended while a node ran. There is no slot any more — the tunnel
     * and the user's own proxy are two independent egresses chosen per provider — so a settings
     * change is simply applied.
     */
    private val proxySettingsSynchronizer: ProxySettingsSynchronizer by lazy {
        ProxySettingsSynchronizer(settingsRepository, appScope)
    }

    /** T-E4: the single engine controller; the tunnel outlives any screen that starts it. */
    val tunnelEngineController: TunnelEngineController by lazy {
        TunnelEngineProvider.get(appContext)
    }

    /** 48: "上次开着就自动开着" — see [TunnelAutoStart]. */
    private val tunnelAutoStart: TunnelAutoStart by lazy {
        TunnelAutoStart(
            context = appContext,
            autoEnable = uk.jnna.chat.data.StartupAutoEnableStore(appContext),
            nodes = uk.jnna.chat.data.TunnelNodeStore(appContext),
            selection = uk.jnna.chat.data.TunnelSelectionStore(appContext),
            controller = tunnelEngineController,
        )
    }

    /**
     * 48: one-time hand-over from the routing page's endpoint to the network page's settings.
     *
     * The old routing page could hold a proxy address that the network page knew nothing about. The
     * settings copy wins from now on, but only after everything the user had typed there has been
     * carried over — losing an address someone entered by hand is not an acceptable migration.
     */
    private suspend fun migrateRoutingLocalProxy() {
        runCatching {
            val legacy = providerRoutingStore.localProxyNow() ?: return@runCatching
            val moved = uk.jnna.chat.data.LocalProxyMigration.plan(
                legacy = legacy,
                currentHost = settingsManager.proxyHost.first(),
                currentPort = settingsManager.proxyPort.first(),
            )
            if (moved != null) {
                settingsManager.saveProxyType(moved.kind)
                settingsManager.saveProxyHost(moved.host)
                settingsManager.saveProxyPort(moved.port.toString())
                settingsManager.saveProxyUsername(moved.username)
                settingsManager.saveProxyPassword(moved.password)
                // It was in use through the routing page, so it stays in use.
                settingsManager.saveProxyEnabled(true)
            }
            // Either way the second copy goes: settings.proxy_* is the only one from now on.
            providerRoutingStore.clearLocalProxy()
        }.onFailure { uk.jnna.chat.util.DebugLog.e("AppContainer", "local proxy migration", it) }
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
            providerRoutingStore,
        )
    }

    /**
     * 2026-12-11: host routing rules were replaced by per-provider connection switches. The first
     * start after the upgrade archives the old rules (kept, switched off) so nothing silently keeps
     * matching domains or ports.
     */
    private fun archiveLegacyRoutingRulesOnce() {
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                uk.jnna.chat.data.TunnelRuleStore(appContext).archiveLegacyRulesOnce()
            }
        }
    }

    init {
        archiveLegacyRoutingRulesOnce()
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
