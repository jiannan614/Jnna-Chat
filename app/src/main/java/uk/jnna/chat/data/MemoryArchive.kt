package uk.jnna.chat.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uk.jnna.chat.data.local.MemoryDao
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileDao
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.viewmodel.MemoryPromptSection

/**
 * The standalone memory archive: one JSON file carrying every memory layer (profile fields,
 * the global bucket, per-conversation facts) so memory can move between devices on its own,
 * without dragging the whole conversation backup along.
 *
 * Import is a merge by identity: profile fields overwrite by whitelist key, memory rows overwrite
 * by id. Conversation rows whose conversation does not exist on this device are skipped rather
 * than imported as orphans — memory stays attached to a window that can actually show it.
 */
internal object MemoryArchive {
    const val FORMAT = "jnna-memory"
    const val VERSION = 1
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_ENTRIES = 20_000
    const val MAX_TITLE_CHARS = 60

    private val KNOWN_KINDS = setOf(
        MemoryEntity.KIND_EVENT,
        MemoryEntity.KIND_FACT,
        MemoryEntity.KIND_PREFERENCE,
        MemoryEntity.KIND_PROJECT,
        MemoryEntity.KIND_CORRECTION,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(
        profile: List<UserProfileEntity>,
        memories: List<MemoryEntity>,
        now: Long = System.currentTimeMillis(),
    ): String = json.encodeToString(
        MemoryArchiveDocument.serializer(),
        MemoryArchiveDocument(
            format = FORMAT,
            version = VERSION,
            exportedAt = now,
            profile = profile.map {
                MemoryArchiveProfileEntry(it.key, it.content, it.updatedAt, it.altContent, it.altUpdatedAt)
            },
            memories = memories.map {
                MemoryArchiveMemoryEntry(
                    id = it.id,
                    scope = it.scope,
                    title = it.title,
                    content = it.content,
                    enabled = it.enabled,
                    source = it.source,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                    kind = it.kind,
                    pinned = it.pinned,
                    hitCount = it.hitCount,
                    conflictOf = it.conflictOf,
                )
            },
        ),
    )

    fun decode(text: String): MemoryArchiveDocument {
        require(text.length <= MAX_BYTES) { "Memory archive is too large" }
        val document = json.decodeFromString(MemoryArchiveDocument.serializer(), text)
        require(document.format == FORMAT && document.version == VERSION) {
            "Not a Jnna memory archive"
        }
        require(document.profile.size + document.memories.size <= MAX_ENTRIES) {
            "Too many memory entries"
        }
        return document
    }

    /** Bounded read so a hostile or corrupt file cannot exhaust memory before validation. */
    fun readBounded(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_BYTES) throw IOException("Memory archive is too large")
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    /**
     * [append] = true keeps both versions on an identity conflict (new row linked by `conflictOf`,
     * profile value parked in `altContent`) so the read path can ask the user which to keep;
     * identical content is skipped, making re-import idempotent. [append] = false is the original
     * identity overwrite, additionally clearing conflict links touching each restored row.
     */
    suspend fun apply(
        document: MemoryArchiveDocument,
        memoryDao: MemoryDao,
        profileDao: UserProfileDao,
        now: Long = System.currentTimeMillis(),
        conversationExists: suspend (String) -> Boolean,
        append: Boolean = false,
    ): MemoryImportResult {
        var profileRestored = 0
        var globalRestored = 0
        var conversationRestored = 0
        var skipped = 0
        var conflicts = 0
        document.profile.forEach { entry ->
            val content = entry.content.trim().take(MemoryPromptSection.MAX_PROFILE_CHARS)
            if (!UserProfileKeys.isWhitelisted(entry.key) || content.isEmpty()) {
                skipped++
                return@forEach
            }
            val existing = profileDao.contentByKey(entry.key)
            if (append && existing != null) {
                if (existing == content) {
                    skipped++
                    return@forEach
                }
                profileDao.setAlt(entry.key, content, now)
                conflicts++
                profileRestored++
                return@forEach
            }
            profileDao.upsert(
                UserProfileEntity(
                    key = entry.key,
                    content = content,
                    updatedAt = entry.updatedAt.takeIf { it > 0 } ?: now,
                ),
            )
            profileRestored++
        }
        document.memories.forEach { entry ->
            val content = entry.content.trim().take(MemoryPromptSection.MAX_CONTENT_CHARS)
            val conversationId = MemoryScope.conversationIdOf(entry.scope)
            val scopeValid = MemoryScope.isGlobal(entry.scope) || conversationId != null
            if (entry.id.isBlank() || !scopeValid || content.isEmpty()) {
                skipped++
                return@forEach
            }
            if (conversationId != null && !conversationExists(conversationId)) {
                skipped++
                return@forEach
            }
            val createdAt = entry.createdAt.takeIf { it > 0 } ?: now
            val existing = memoryDao.rowById(entry.id)
            if (append && existing != null) {
                if (existing.scope == entry.scope && existing.content == content) {
                    skipped++
                    return@forEach
                }
                memoryDao.insert(
                    MemoryEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        scope = entry.scope,
                        content = content,
                        enabled = entry.enabled,
                        source = entry.source.ifBlank { MemoryEntity.SOURCE_MANUAL },
                        createdAt = now,
                        updatedAt = now,
                        kind = entry.kind.takeIf { it in KNOWN_KINDS } ?: MemoryEntity.KIND_FACT,
                        pinned = entry.pinned,
                        title = entry.title.trim().take(MAX_TITLE_CHARS),
                        conflictOf = existing.id,
                    ),
                )
                conflicts++
                if (conversationId == null) globalRestored++ else conversationRestored++
                return@forEach
            }
            memoryDao.insert(
                MemoryEntity(
                    id = entry.id,
                    scope = entry.scope,
                    content = content,
                    enabled = entry.enabled,
                    source = entry.source.ifBlank { MemoryEntity.SOURCE_MANUAL },
                    createdAt = createdAt,
                    updatedAt = maxOf(entry.updatedAt, createdAt),
                    kind = entry.kind.takeIf { it in KNOWN_KINDS } ?: MemoryEntity.KIND_FACT,
                    pinned = entry.pinned,
                    hitCount = entry.hitCount.coerceAtLeast(0),
                    title = entry.title.trim().take(MAX_TITLE_CHARS),
                ),
            )
            if (!append) memoryDao.clearConflictLinks(entry.id)
            if (conversationId == null) globalRestored++ else conversationRestored++
        }
        return MemoryImportResult(profileRestored, globalRestored, conversationRestored, skipped, conflicts)
    }
}

@Serializable
internal data class MemoryArchiveDocument(
    val format: String = "",
    val version: Int = 0,
    val exportedAt: Long = 0L,
    val profile: List<MemoryArchiveProfileEntry> = emptyList(),
    val memories: List<MemoryArchiveMemoryEntry> = emptyList(),
)

@Serializable
internal data class MemoryArchiveProfileEntry(
    val key: String = "",
    val content: String = "",
    val updatedAt: Long = 0L,
    val altContent: String? = null,
    val altUpdatedAt: Long? = null,
)

@Serializable
internal data class MemoryArchiveMemoryEntry(
    val id: String = "",
    val scope: String = "",
    val title: String = "",
    val content: String = "",
    val enabled: Boolean = true,
    val source: String = MemoryEntity.SOURCE_MODEL,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val kind: String = MemoryEntity.KIND_FACT,
    val pinned: Boolean = false,
    val hitCount: Int = 0,
    val conflictOf: String? = null,
)

internal data class MemoryImportResult(
    val profileRestored: Int,
    val globalRestored: Int,
    val conversationRestored: Int,
    val skipped: Int,
    /** Identity conflicts kept as two versions (append mode); the read path asks the user. */
    val conflicts: Int = 0,
)

internal data class MemoryExportResult(
    val profileCount: Int,
    val memoryCount: Int,
)