package uk.jnna.chat

import android.app.Application
import uk.jnna.chat.api.util.tokens.bpe.O200kBase
import uk.jnna.chat.data.local.ChatDatabase
import uk.jnna.chat.di.AppContainer
import uk.jnna.chat.diagnostics.DeveloperDiagnostics
import uk.jnna.chat.util.CrashReporter
import uk.jnna.chat.util.DebugLog
import uk.jnna.chat.util.StartupTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Application entry point. Installs the crash reporter before any other component runs so
 * that crashes occurring during startup are captured as well.
 *
 * Owns the process-scoped AppContainer, but publishes it only after the durable database has
 * passed compatibility checks, supported migrations, and Room schema validation.
 */
class AgoraApplication : Application() {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Home for startup work that nobody is waiting for.
     *
     * A single thread pinned to the lowest thread priority means the 3.5 MB vocabulary parse and
     * the diagnostic replay cannot take a core away from composition, which is what happened when
     * both ran on the shared default pool beside the first frame.
     */
    private val idleDispatcher by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "jnna-startup-idle").apply { priority = Thread.MIN_PRIORITY }
        }.asCoroutineDispatcher()
    }

    private val startupGate = DatabaseStartupGate(
        inspectDatabase = {
            StartupTrace.mark("dbInspectStart")
            withContext(Dispatchers.IO) {
                ChatDatabase.inspectCompatibility(this@AgoraApplication)
            }.also { StartupTrace.mark("dbInspectEnd") }
        },
        openResource = {
            withContext(Dispatchers.IO) {
                val database = ChatDatabase.build(this@AgoraApplication)
                StartupTrace.mark("dbOpenEnd")
                AppContainer(this@AgoraApplication, database)
            }
        },
        closeResource = { container -> container.database.close() },
        deleteDatabase = {
            withContext(Dispatchers.IO) {
                val databasePath = getDatabasePath(ChatDatabase.DB_NAME)
                !databasePath.exists() ||
                    this@AgoraApplication.deleteDatabase(ChatDatabase.DB_NAME)
            }
        },
        reportFailure = { error ->
            DebugLog.e(
                "AgoraApplication",
                "Database startup gate failed closed",
                error,
            )
        },
    )

    val databaseStartupState: StateFlow<DatabaseStartupState>
        get() = startupGate.state

    override fun onCreate() {
        super.onCreate()
        StartupTrace.mark("applicationCreate")
        CrashReporter.install(this)
        // The database is the only thing the first frame waits for, so it starts before anything
        // optional and is never queued behind it.
        startupScope.launch { startupGate.initialize() }
        startupScope.launch { runDeferredStartupWork() }
    }

    /**
     * Everything that improves the app but must not delay it.
     *
     * Each of these used to start before the database gate or beside the first composition: the
     * diagnostic store replayed every captured event from disk, the tokenizer parsed its whole
     * vocabulary, and first-install defaults rewrote the settings file. Together they were enough
     * to turn a splash screen into a wait. They now start only after the gate has published its
     * container, on a background-priority thread.
     */
    private suspend fun runDeferredStartupWork() {
        runCatching { startupGate.awaitState() }.onFailure { return }
        // One short beat for the first frames to land. Nothing below is needed to draw them.
        delay(DEFERRED_START_DELAY_MILLIS)
        StartupTrace.mark("deferredStart")

        idleWork {
            try {
                DeveloperDiagnostics.initialize(noBackupFilesDir, startupScope)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DebugLog.e(
                    "AgoraApplication",
                    "Diagnostic capture initialization failed closed",
                    error,
                )
            }
        }
        idleWork {
            // The context indicator counts remote models' text with a real vocabulary once it is
            // in memory; until then the offline heuristic answers, which is why this may wait.
            O200kBase.ensureLoaded(this@AgoraApplication, idleDispatcher)
        }
    }

    private suspend fun idleWork(block: suspend () -> Unit) {
        try {
            withContext(idleDispatcher) { block() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("AgoraApplication", "Deferred startup work failed", error)
        }
    }

    suspend fun awaitDatabaseStartup(): DatabaseStartupState =
        startupGate.awaitState()

    suspend fun awaitContainer(): AppContainer? =
        startupGate.awaitReadyResource()

    fun requireContainer(): AppContainer =
        startupGate.requireReadyResource()

    suspend fun clearIncompatibleDatabase(): Boolean =
        startupGate.clearBlockedDatabase()

    private companion object {
        /**
         * How long the app waits after the database is ready before starting background work:
         * long enough to clear the first frames, short enough that the vocabulary is in memory
         * before anyone reaches for the context indicator.
         */
        const val DEFERRED_START_DELAY_MILLIS = 1_200L
    }
}
