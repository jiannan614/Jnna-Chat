package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Tthe tunnel node list lives in its own preferences file, never in the settings store. */
internal val Context.tunnelNodeDataStore by preferencesDataStore(name = "tunnel_nodes")

/**
 * Sstorage for parsed tunnel nodes (design decision).
 *
 * It is a separate DataStore file rather than more keys in `SettingsManager`, for two reasons: that
 * class is already at the source-size cap, and a node list is a different kind of data — a
 * collection the user curates, not a setting the app reads on every request. Keeping it apart also
 * means an exported settings archive (which is about configuration) never drags a list of private
 * endpoints into a file the user might share.
 *
 * Import is **additive and de-duplicated**: pasting the same node twice yields one entry, because
 * [TunnelNode.dedupeKey] treats the same endpoint plus the same secret as the same node. A node
 * whose secret changed is a different node and is kept, since the old one may still work.
 */
class TunnelNodeStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    /** The stored nodes, oldest first; a corrupt blob reads as empty rather than throwing. */
    val nodes: Flow<List<TunnelNode>> = context.tunnelNodeDataStore.data.map { preferences ->
        decode(preferences[NODES_KEY])
    }

    suspend fun nodesNow(): List<TunnelNode> = nodes.first()

    /**
     * Adds every parseable node that is not already stored.
     *
     * @return the nodes that were actually added — the UI reports "3 added, 2 already there"
     * instead of pretending everything was new.
     */
    suspend fun import(parseResults: List<TunnelParseResult>): List<TunnelNode> {
        val candidates = parseResults.filterIsInstance<TunnelParseResult.Parsed>().map { it.node }
        if (candidates.isEmpty()) return emptyList()
        var added = emptyList<TunnelNode>()
        context.tunnelNodeDataStore.edit { preferences ->
            val existing = decode(preferences[NODES_KEY])
            val seen = existing.mapTo(mutableSetOf()) { it.dedupeKey }
            val fresh = candidates.filter { seen.add(it.dedupeKey) }
            if (fresh.isEmpty()) return@edit
            preferences[NODES_KEY] = json.encodeToString(existing + fresh)
            added = fresh
        }
        return added
    }

    suspend fun remove(dedupeKey: String) {
        context.tunnelNodeDataStore.edit { preferences ->
            val existing = decode(preferences[NODES_KEY])
            val next = existing.filterNot { it.dedupeKey == dedupeKey }
            if (next.size == existing.size) return@edit
            preferences[NODES_KEY] = json.encodeToString(next)
        }
    }

    suspend fun clear() {
        context.tunnelNodeDataStore.edit { preferences -> preferences.remove(NODES_KEY) }
    }

    /** One node's URI, byte-for-byte as it was pasted (the only thing an external client can use). */
    suspend fun uriOf(dedupeKey: String): String? =
        nodesNow().firstOrNull { it.dedupeKey == dedupeKey }?.raw

    private fun decode(raw: String?): List<TunnelNode> =
        raw?.takeIf(String::isNotBlank)
            ?.let { runCatching { json.decodeFromString<List<TunnelNode>>(it) }.getOrNull() }
            .orEmpty()

    private companion object {
        val NODES_KEY = stringPreferencesKey("tunnel_nodes_json")
    }
}
