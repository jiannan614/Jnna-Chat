package uk.jnna.chat.viewmodel

import android.content.Context
import android.net.Uri
import java.util.UUID
import uk.jnna.chat.data.MemoryArchive
import uk.jnna.chat.data.MemoryExportResult
import uk.jnna.chat.data.MemoryImportResult
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys

/**
 * Global-layer memory commands for the settings page and the in-reply card.
 *
 * Split out of [ChatViewModel] to respect the 800-line source policy; these are plain extensions
 * over the same database handle, so call sites read exactly like member functions.
 */

/** Manual edit from settings; blank content clears the field. Whitelist keys only. */
suspend fun ChatViewModel.updateProfileField(key: String, content: String) {
    if (!UserProfileKeys.isWhitelisted(key)) return
    val trimmed = content.trim().take(MemoryPromptSection.MAX_PROFILE_CHARS)
    if (trimmed.isEmpty()) {
        memoryDatabase.userProfileDao().clear(key)
    } else {
        memoryDatabase.userProfileDao().upsert(
            UserProfileEntity(
                key = key,
                content = trimmed,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }
}

suspend fun ChatViewModel.clearProfileField(key: String) {
    if (!UserProfileKeys.isWhitelisted(key)) return
    memoryDatabase.userProfileDao().clear(key)
}

/**
 * The card's "promote to global": copy one conversation memory into the shared bucket.
 *
 * A copy, not a move — the conversation row stays, so "one window one memory" is untouched.
 * This is an explicit user action, so it does not require the model-write switch.
 */
suspend fun ChatViewModel.promoteMemoryToGlobal(memoryId: String, conversationId: String): Boolean {
    val dao = memoryDatabase.memoryDao()
    val content = dao.contentById(memoryId, MemoryScope.of(conversationId))?.trim().orEmpty()
    if (content.isEmpty()) return false
    val timestamp = System.currentTimeMillis()
    dao.insert(
        MemoryEntity(
            id = UUID.randomUUID().toString(),
            scope = MemoryScope.USER,
            content = content.take(MemoryPromptSection.MAX_CONTENT_CHARS),
            source = MemoryEntity.SOURCE_MANUAL,
            createdAt = timestamp,
            updatedAt = timestamp,
        ),
    )
    return true
}

suspend fun ChatViewModel.updateGlobalMemory(memoryId: String, content: String) {
    memoryDatabase.memoryDao().updateContent(
        id = memoryId,
        scope = MemoryScope.USER,
        content = content.trim(),
        updatedAt = System.currentTimeMillis(),
    )
}

/** Memory-content page save: user-edited name and text in one write, global bucket only. */
suspend fun ChatViewModel.updateGlobalMemoryTitleAndContent(
    memoryId: String,
    title: String,
    content: String,
) {
    memoryDatabase.memoryDao().updateTitleAndContent(
        id = memoryId,
        scope = MemoryScope.USER,
        title = title.trim().take(MemoryArchive.MAX_TITLE_CHARS),
        content = content.trim(),
        updatedAt = System.currentTimeMillis(),
    )
}

/** Writes every memory layer to the user-picked JSON file; returns what went out. */
internal suspend fun ChatViewModel.exportMemoryArchive(context: Context, uri: Uri): MemoryExportResult {
    val profile = memoryDatabase.userProfileDao().allRows()
    val rows = memoryDatabase.memoryDao().allRows()
    val text = MemoryArchive.encode(profile, rows)
    val output = context.contentResolver.openOutputStream(uri)
        ?: error("Cannot open the export destination")
    output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    return MemoryExportResult(profile.size, rows.size)
}

/**
 * Merge-imports a memory archive. Conversation rows are only restored when their conversation
 * exists on this device, so an import never leaves orphan memories behind.
 */
internal suspend fun ChatViewModel.importMemoryArchive(
    context: Context,
    uri: Uri,
    append: Boolean = false,
): MemoryImportResult {
    val input = context.contentResolver.openInputStream(uri)
        ?: error("Cannot open the selected file")
    val text = input.use { MemoryArchive.readBounded(it) }
    val document = MemoryArchive.decode(text)
    return MemoryArchive.apply(
        document = document,
        memoryDao = memoryDatabase.memoryDao(),
        profileDao = memoryDatabase.userProfileDao(),
        conversationExists = { conversationId ->
            memoryDatabase.chatDao().getConversation(conversationId) != null
        },
        append = append,
    )
}

suspend fun ChatViewModel.deleteGlobalMemory(memoryId: String) {
    memoryDatabase.memoryDao().delete(memoryId, MemoryScope.USER)
}

suspend fun ChatViewModel.setGlobalMemoryEnabled(memoryId: String, enabled: Boolean): Boolean =
    memoryDatabase.memoryDao().setEnabled(
        id = memoryId,
        scope = MemoryScope.USER,
        enabled = enabled,
    ) > 0

/** Clears only the global bucket; conversation memories and the profile are untouched. */
suspend fun ChatViewModel.clearGlobalMemories() {
    memoryDatabase.memoryDao().deleteByScope(MemoryScope.USER)
}

/**
 * Layer-aware soft delete for the card: a global-event record targets the shared bucket,
 * everything else stays inside its conversation.
 */
suspend fun ChatViewModel.disableMemoryByLayer(
    memoryId: String,
    conversationId: String,
    layer: String,
): Boolean {
    val scope = if (layer == MemoryOpRecordEntity.LAYER_GLOBAL_EVENT) {
        MemoryScope.USER
    } else {
        MemoryScope.of(conversationId)
    }
    return memoryDatabase.memoryDao().setEnabled(memoryId, scope, enabled = false) > 0
}