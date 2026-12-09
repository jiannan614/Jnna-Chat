package uk.jnna.chat.viewmodel

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import uk.jnna.chat.data.local.ChatDao
import uk.jnna.chat.data.local.MessageConverters
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.MessageSegmentTypes

/**
 * The one place a settled message receives a late image patch (§13.3 / §13.4).
 *
 * An image job outlives its Run: the text already settled, so nothing may reopen a Run, and the
 * conversation command mailbox is deliberately not involved (a patch adds no node, changes no
 * branch and touches no Run). What is left to serialise is the read-modify-write of two columns,
 * and that is what this channel owns:
 *
 * - **per-conversation [Mutex]**, never held across network IO (invariant 9);
 * - **append, never SET**: several jobs may target one message, and a late job must not erase an
 *   earlier one's image;
 * - **jobId idempotency**: the job id lives in the `type = "image"` segment's `toolCallId`, so a
 *   replayed result rewrites its own segment instead of stacking a second card. The resume change widened the
 *   same rule to `type = "video"` segments, so a video job that outlived its local pass is
 *   resumable through this channel by its vendor job id;
 * - **0 rows = gone**: the message was deleted meanwhile, so the patch is dropped and the caller
 *   deletes the file it just wrote — no resurrection, no leak (invariants 4 and 8).
 */
internal class ImageMessagePatchChannel(
    private val chatDao: ChatDao,
    /**
     * §16: called after a patch actually changed the row, so an open conversation drops the row's
     * committed in-memory payload and renders the patched one from Room immediately.
     */
    private val onPatched: (conversationId: String, messageId: String) -> Unit = { _, _ -> },
) {

    /** What the channel did with one patch request. */
    enum class Outcome {
        /** The row was rewritten. */
        APPLIED,

        /** The message already carries exactly this job state; nothing was written. */
        UNCHANGED,

        /** The message no longer exists; the caller must clean up its file. */
        MESSAGE_GONE,
    }

    private val conversationLocks = mutableMapOf<String, Mutex>()
    private val lockGuard = Any()

    private fun lockFor(conversationId: String): Mutex =
        synchronized(lockGuard) { conversationLocks.getOrPut(conversationId) { Mutex() } }

    /**
     * §19: true while the row is still there, without writing anything.
     *
     * The permission ask no longer patches the row (it is a dialog published from memory), so this
     * is what keeps a request whose message was deleted meanwhile from reaching the user.
     */
    suspend fun messageExists(conversationId: String, messageId: String): Boolean =
        lockFor(conversationId).withLock {
            val entity = chatDao.getMessagesByIds(listOf(messageId)).firstOrNull()
            entity != null && entity.conversationId == conversationId
        }

    /**
     * Writes [segment] as the message's card for [jobId], creating it or replacing the existing
     * one in place so the card order never moves.
     *
     * @param imagePath appended to the message's `images` column when it is not already there.
     */
    suspend fun upsertJobSegment(
        conversationId: String,
        messageId: String,
        jobId: String,
        segment: MessageSegment,
        imagePath: String? = null,
    ): Outcome = lockFor(conversationId).withLock {
        val entity = chatDao.getMessagesByIds(listOf(messageId)).firstOrNull()
            ?: return@withLock Outcome.MESSAGE_GONE
        if (entity.conversationId != conversationId) return@withLock Outcome.MESSAGE_GONE

        val segments = decode(entity.toolCallJson)
        val existingIndex = segments.indexOfFirst { it.isJobSegment(jobId) }
        val nextSegments = if (existingIndex >= 0) {
            if (segments[existingIndex] == segment) return@withLock Outcome.UNCHANGED
            segments.toMutableList().also { it[existingIndex] = segment }
        } else {
            segments + segment
        }
        val nextImages = entity.images + listOfNotNull(imagePath).filterNot { it in entity.images }
        val rows = chatDao.patchMessageImages(
            id = messageId,
            images = converters.fromStringList(nextImages),
            toolCallJson = Json.encodeToString(nextSegments),
        )
        if (rows == 0) {
            Outcome.MESSAGE_GONE
        } else {
            onPatched(conversationId, messageId)
            Outcome.APPLIED
        }
    }

    /**
     * Rewrites only the state of an existing job's card, leaving prompt, images and text alone.
     *
     * Cancellation needs this: the cancelling coroutine is already dead, so it cannot carry the
     * segment it would have to write. A job that no longer has a card is reported as unchanged.
     */
    suspend fun setJobState(
        conversationId: String,
        messageId: String,
        jobId: String,
        state: String,
    ): Outcome = lockFor(conversationId).withLock {
        val entity = chatDao.getMessagesByIds(listOf(messageId)).firstOrNull()
            ?: return@withLock Outcome.MESSAGE_GONE
        if (entity.conversationId != conversationId) return@withLock Outcome.MESSAGE_GONE
        val segments = decode(entity.toolCallJson)
        val index = segments.indexOfFirst { it.isJobSegment(jobId) }
        if (index < 0) return@withLock Outcome.UNCHANGED
        val updated = segments.toMutableList()
        updated[index] = updated[index].copy(toolState = state)
        val rows = chatDao.patchMessageImages(
            id = messageId,
            images = converters.fromStringList(entity.images),
            toolCallJson = Json.encodeToString(updated),
        )
        if (rows == 0) {
            Outcome.MESSAGE_GONE
        } else {
            onPatched(conversationId, messageId)
            Outcome.APPLIED
        }
    }

    /** Removes a job's card (an ignored or cancelled job leaves no trace, §10.7). */    suspend fun removeJobSegment(
        conversationId: String,
        messageId: String,
        jobId: String,
    ): Outcome = lockFor(conversationId).withLock {
        val entity = chatDao.getMessagesByIds(listOf(messageId)).firstOrNull()
            ?: return@withLock Outcome.MESSAGE_GONE
        val segments = decode(entity.toolCallJson)
        if (segments.none { it.isJobSegment(jobId) }) return@withLock Outcome.UNCHANGED
        val rows = chatDao.patchMessageImages(
            id = messageId,
            images = converters.fromStringList(entity.images),
            toolCallJson = Json.encodeToString(segments.filterNot { it.isJobSegment(jobId) }),
        )
        if (rows == 0) {
            Outcome.MESSAGE_GONE
        } else {
            onPatched(conversationId, messageId)
            Outcome.APPLIED
        }
    }

    private fun MessageSegment.isJobSegment(jobId: String): Boolean =
        (type == MessageSegmentTypes.GENERATED_IMAGE ||
            type == MessageSegmentTypes.GENERATED_VIDEO) && toolCallId == jobId

    private fun decode(raw: String?): List<MessageSegment> =
        raw?.takeIf(String::isNotBlank)
            ?.let { runCatching { Json.decodeFromString<List<MessageSegment>>(it) }.getOrNull() }
            .orEmpty()

    private companion object {
        /** The very converter Room uses for the `images` column, so the text stays identical. */
        val converters = MessageConverters()
    }
}
