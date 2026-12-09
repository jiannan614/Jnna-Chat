package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Wwhich node the user last switched on, in its own file so nothing else has to change. */
internal val Context.tunnelSelectionDataStore by preferencesDataStore(name = "tunnel_selection")

/**
 * Rremembers the node the user enabled, and nothing else.
 *
 * A tunnel does not survive the process being killed — the engine is in-process native code and this
 * app deliberately does not hold a foreground service open for it — so on a cold start the stored
 * key is not "the tunnel is on", it is "the user wanted this node". The UI turns that into a
 * one-tap restore instead of silently starting a tunnel the user may no longer want, which is also
 * the only honest reading of a state we cannot verify.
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
