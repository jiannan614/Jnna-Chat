package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** T-E4: which node the user last switched on, in its own file so nothing else has to change. */
internal val Context.tunnelSelectionDataStore by preferencesDataStore(name = "tunnel_selection")

/**
 * T-E4: remembers the node the user enabled, and nothing else.
 *
 * A tunnel does not survive the process being killed — the engine is in-process native code and this
 * app deliberately does not hold a foreground service open for it — so the stored key is the only
 * record that the tunnel was on. It is written when a node reaches [uk.jnna.chat.tunnel.TunnelState.Running]
 * and cleared whenever the tunnel is switched off, which makes "key present" mean exactly "the user
 * had the tunnel on" rather than "a node happens to be selected".
 *
 * 48: that is what [uk.jnna.chat.tunnel.TunnelAutoStart] restores at process start, gated by the
 * "启动时自动开启" setting. A failed restore is reported with its reason, never silently skipped.
 */
class TunnelSelectionStore(private val context: Context) {

    /** The dedupe key of the node the user last enabled, or null. */
    val selectedKey: Flow<String?> = context.tunnelSelectionDataStore.data.map { preferences ->
        preferences[KEY]?.takeIf(String::isNotBlank)
    }

    suspend fun selectedKeyNow(): String? = selectedKey.first()

    suspend fun select(dedupeKey: String) {
        context.tunnelSelectionDataStore.edit { preferences -> preferences[KEY] = dedupeKey }
    }

    suspend fun clear() {
        context.tunnelSelectionDataStore.edit { preferences -> preferences.remove(KEY) }
    }

    private companion object {
        val KEY = stringPreferencesKey("selected_node_key")
    }
}
