package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** T-E5: routing rules get their own preferences file, for the same reason nodes do (决定 D). */
internal val Context.tunnelRuleDataStore by preferencesDataStore(name = "tunnel_rules")

/**
 * The read model of the rule list: the user's rules in order, then the shipped defaults with their
 * disabled state applied.
 *
 * Pure and top-level so the merge — the one piece of logic here that can be wrong in a way the user
 * would notice (a default that silently comes back, or one that never does) — is unit-testable
 * without a DataStore.
 */
internal fun mergeRules(
    user: List<TunnelRoutingRule>,
    disabledDefaults: Set<String>,
): List<TunnelRoutingRule> =
    user + TunnelConfigBuilder.defaultRules().map { default ->
        default.copy(enabled = default.id !in disabledDefaults, locked = true)
    }

/**
 * The archive an upgrade produces from rules that used to decide traffic (2026-12-11).
 *
 * [archived] keeps every user rule with its content intact but `enabled = false`; [disabledDefaults]
 * is the full set of shipped default ids, so the defaults read back as off. Pure so the upgrade path
 * is testable without a DataStore.
 */
internal data class LegacyRuleArchive(
    val archived: List<TunnelRoutingRule>,
    val disabledDefaults: Set<String>,
) {
    val archivedCount: Int get() = archived.size
}

internal fun archiveLegacyRules(
    user: List<TunnelRoutingRule>,
    disabledDefaults: Set<String>,
    defaultIds: Set<String>,
): LegacyRuleArchive = LegacyRuleArchive(
    archived = user.map { it.copy(enabled = false) },
    disabledDefaults = disabledDefaults + defaultIds,
)

/**
 * T-E5: the user's routing rules, plus the state of the ones shipped by default.
 *
 * Default rules are **not** copied into storage. They are merged in on read, and a default the user
 * switched off is remembered by id — copying them in would make "the app updated its vendor list"
 * a migration problem instead of a one-line change, and a user who deleted a default would silently
 * get it back on the next update.
 *
 * Order is the user's: rules are matched top to bottom, so [move] is the whole editing model. The
 * forced direct rules from [TunnelConfigBuilder] are not here at all — they are not the user's to
 * reorder, and putting them in the list would suggest otherwise.
 */
class TunnelRuleStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    /** User rules in order, followed by the defaults with their enabled state applied. */
    val rules: Flow<List<TunnelRoutingRule>> = context.tunnelRuleDataStore.data.map { preferences ->
        merge(decode(preferences[RULES_KEY]), decodeDisabled(preferences[DISABLED_KEY]))
    }

    suspend fun rulesNow(): List<TunnelRoutingRule> = rules.first()

    /** Appends a rule; ids are generated here so the UI never has to invent one. */
    suspend fun add(kind: RoutingMatchKind, value: String, action: RoutingAction) {
        val clean = value.trim()
        if (clean.isEmpty()) return
        context.tunnelRuleDataStore.edit { preferences ->
            val existing = decode(preferences[RULES_KEY])
            val rule = TunnelRoutingRule(
                id = "u-${System.currentTimeMillis()}-${existing.size}",
                kind = kind,
                value = clean,
                action = action,
            )
            preferences[RULES_KEY] = json.encodeToString(existing + rule)
        }
    }

    suspend fun remove(id: String) {
        // A default rule cannot be removed, only disabled: deleting it would look like it is gone
        // and then reappear on the next read.
        if (TunnelConfigBuilder.defaultRules().any { it.id == id }) return
        context.tunnelRuleDataStore.edit { preferences ->
            val existing = decode(preferences[RULES_KEY])
            val next = existing.filterNot { it.id == id }
            if (next.size == existing.size) return@edit
            preferences[RULES_KEY] = json.encodeToString(next)
        }
    }

    /** Flips a rule on or off, for both user rules and defaults. */
    suspend fun setEnabled(id: String, enabled: Boolean) {
        val isDefault = TunnelConfigBuilder.defaultRules().any { it.id == id }
        context.tunnelRuleDataStore.edit { preferences ->
            if (isDefault) {
                val disabled = decodeDisabled(preferences[DISABLED_KEY]).toMutableSet()
                if (enabled) disabled.remove(id) else disabled.add(id)
                preferences[DISABLED_KEY] = json.encodeToString(disabled.toList())
            } else {
                val existing = decode(preferences[RULES_KEY])
                val next = existing.map { if (it.id == id) it.copy(enabled = enabled) else it }
                if (next == existing) return@edit
                preferences[RULES_KEY] = json.encodeToString(next)
            }
        }
    }

    /** Moves a user rule up (`-1`) or down (`+1`); a default rule is never moved. */
    suspend fun move(id: String, delta: Int) {
        if (TunnelConfigBuilder.defaultRules().any { it.id == id }) return
        context.tunnelRuleDataStore.edit { preferences ->
            val existing = decode(preferences[RULES_KEY]).toMutableList()
            val index = existing.indexOfFirst { it.id == id }
            val target = index + delta
            if (index < 0 || target !in existing.indices) return@edit
            val moved = existing.removeAt(index)
            existing.add(target, moved)
            preferences[RULES_KEY] = json.encodeToString(existing)
        }
    }

    /** Restores the shipped defaults' enabled state; user rules are left alone. */
    suspend fun resetDefaults() {
        context.tunnelRuleDataStore.edit { preferences -> preferences.remove(DISABLED_KEY) }
    }

    /**
     * One-shot upgrade step (2026-12-11): host rules no longer decide traffic — the per-provider
     * connection switches in [ProviderRoutingStore] are the only decision source.
     *
     * An install that already had rules keeps them as an archive: the rules are copied to
     * [ARCHIVED_RULES_KEY] with `enabled = false`, the live rule list is cleared, and every shipped
     * default is marked off. The engine is then started without rules, so an upgraded install routes
     * exactly like a fresh one instead of silently keeping the old domain/port behaviour alive.
     *
     * @return how many user rules were archived (0 when there was nothing to do or it already ran).
     */
    suspend fun archiveLegacyRulesOnce(): Int {
        var archivedCount = 0
        context.tunnelRuleDataStore.edit { preferences ->
            if (preferences[ARCHIVED_FLAG_KEY] == true) return@edit
            val archive = archiveLegacyRules(
                user = decode(preferences[RULES_KEY]),
                disabledDefaults = decodeDisabled(preferences[DISABLED_KEY]),
                defaultIds = TunnelConfigBuilder.defaultRules().map { it.id }.toSet(),
            )
            if (archive.archived.isNotEmpty()) {
                preferences[ARCHIVED_RULES_KEY] = json.encodeToString(archive.archived)
                preferences.remove(RULES_KEY)
            }
            preferences[DISABLED_KEY] = json.encodeToString(archive.disabledDefaults.toList())
            preferences[ARCHIVED_FLAG_KEY] = true
            archivedCount = archive.archivedCount
        }
        return archivedCount
    }

    /** Read-only view of the rules archived by [archiveLegacyRulesOnce]; never used for routing. */
    val archivedRules: Flow<List<TunnelRoutingRule>> = context.tunnelRuleDataStore.data.map { preferences ->
        decode(preferences[ARCHIVED_RULES_KEY])
    }

    private fun merge(user: List<TunnelRoutingRule>, disabled: Set<String>): List<TunnelRoutingRule> =
        mergeRules(user, disabled)

    private fun decode(raw: String?): List<TunnelRoutingRule> =
        raw?.takeIf(String::isNotBlank)
            ?.let { runCatching { json.decodeFromString<List<TunnelRoutingRule>>(it) }.getOrNull() }
            .orEmpty()

    private fun decodeDisabled(raw: String?): Set<String> =
        raw?.takeIf(String::isNotBlank)
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            .orEmpty()
            .toSet()

    private companion object {
        val RULES_KEY = stringPreferencesKey("tunnel_rules_json")
        val DISABLED_KEY = stringPreferencesKey("tunnel_rules_disabled_defaults")
        val ARCHIVED_RULES_KEY = stringPreferencesKey("tunnel_rules_archived_json")
        val ARCHIVED_FLAG_KEY = booleanPreferencesKey("tunnel_rules_legacy_archived")
    }
}
