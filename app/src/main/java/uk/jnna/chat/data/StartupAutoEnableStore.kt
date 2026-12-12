package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 48: "启动时自动开启" — one boolean, and the only thing it governs is whether [uk.jnna.chat.tunnel.TunnelAutoStart]
 * brings the tunnel back on a cold start.
 *
 * It is on by default: the tunnel is something the user switched on deliberately, and finding it off
 * after Android killed the process is the bug this setting exists to fix. A user who wants a tunnel
 * only when they ask for one can turn it off, and nothing else changes.
 *
 * Kept in its own file so the two 800-line settings classes do not grow for one flag; it reads and
 * writes the same `settings` DataStore, so a settings reset and a settings archive still see it.
 */
class StartupAutoEnableStore(private val context: Context) {

    val enabled: Flow<Boolean> = context.dataStore.data.map { it[STARTUP_AUTO_ENABLE] ?: true }

    suspend fun enabledNow(): Boolean = enabled.first()

    suspend fun set(enabled: Boolean) {
        context.dataStore.edit { it[STARTUP_AUTO_ENABLE] = enabled }
    }
}
