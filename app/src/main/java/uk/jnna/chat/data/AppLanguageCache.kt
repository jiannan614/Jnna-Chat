package uk.jnna.chat.data

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Synchronous mirror of the app-language setting.
 *
 * The language has to be known in [android.content.Context.attachBaseContext], before any
 * suspending code may run, and reading it from DataStore there meant blocking the main thread on a
 * file read every single time an activity was created. A one-key SharedPreferences file answers the
 * same question in microseconds. DataStore stays the source of truth; this is only its cache.
 */
internal object AppLanguageCache {

    const val SYSTEM = "system"

    private const val PREFS = "app_language"
    private const val KEY_CODE = "code"

    /** Upper bound on the one-off migration read, so a damaged store cannot hang startup. */
    private const val MIGRATION_TIMEOUT_MILLIS = 1_500L

    fun read(context: Context): String = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CODE, SYSTEM)
    }.getOrNull().orEmpty().ifBlank { SYSTEM }

    /** True while the cache has never been written, i.e. the DataStore value must be migrated. */
    fun isEmpty(context: Context): Boolean = runCatching {
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_CODE)
    }.getOrDefault(true)

    fun write(context: Context, code: String) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CODE, code.ifBlank { SYSTEM })
                .apply()
        }
    }

    /**
     * The language to apply, consulting DataStore at most once per install.
     *
     * The blocking read only happens when the cache is empty *and* a DataStore file exists — that
     * is, on the first launch after this cache was introduced. A fresh install has no such file, so
     * it never blocks at all.
     */
    fun resolveOrMigrate(context: Context): String {
        val cached = read(context)
        if (!isEmpty(context)) return cached
        val storeFile = File(context.filesDir, "datastore/settings.preferences_pb")
        if (!storeFile.exists()) return cached
        val migrated = runCatching {
            runBlocking {
                withTimeoutOrNull(MIGRATION_TIMEOUT_MILLIS) {
                    // The application context keeps the process-wide DataStore from being created
                    // against an activity that is about to be replaced.
                    SettingsManager(context.applicationContext).appLanguage.first()
                }
            }
        }.getOrNull().orEmpty().ifBlank { SYSTEM }
        write(context, migrated)
        return migrated
    }
}
