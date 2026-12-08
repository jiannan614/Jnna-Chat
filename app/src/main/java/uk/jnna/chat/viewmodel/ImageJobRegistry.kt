package uk.jnna.chat.viewmodel

import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/**
 * The session's cancellable image jobs (§13.5).
 *
 * `ConversationStateRegistry` only knows about Runs, and a bridged image job deliberately runs
 * *after* its Run settled — so the composer's Stop button cannot reach it and must not be
 * repurposed to. This registry is what the card's [取消] button, message deletion, conversation
 * deletion and a conversation switch all cancel through.
 *
 * A job is registered before its request goes out and removed when it settles, so a cancel can
 * never miss an in-flight request and a finished job can never be cancelled twice.
 */
internal class ImageJobRegistry {

    /** Where a cancelled job's card lives, so the caller can settle it. */
    data class JobTarget(val conversationId: String, val messageId: String)

    private data class Entry(
        val job: Job,
        val conversationId: String,
        val messageId: String,
    )

    private val jobs = ConcurrentHashMap<String, Entry>()

    /** Registers [job] under [jobId]; a previous job with the same id is cancelled first. */
    fun register(conversationId: String, messageId: String, jobId: String, job: Job) {
        jobs.put(jobId, Entry(job, conversationId, messageId))?.job?.cancel()
    }

    /** Forgets a settled job. Safe to call twice. */
    fun complete(jobId: String) {
        jobs.remove(jobId)
    }

    /**
     * Cancels one job and returns where its card is, or null when there was no live job.
     *
     * The target is returned because the cancellation itself cannot patch the card: any suspend
     * call in the cancelled coroutine throws immediately.
     */
    fun cancel(jobId: String): JobTarget? {
        val entry = jobs.remove(jobId) ?: return null
        entry.job.cancel()
        return JobTarget(entry.conversationId, entry.messageId)
    }

    /** Cancels every job of one message (the message or its branch was deleted). */
    fun cancelMessage(conversationId: String, messageId: String): Int {
        val ids = jobs.entries
            .filter { it.value.conversationId == conversationId && it.value.messageId == messageId }
            .map { it.key }
        return ids.count { cancel(it) != null }
    }

    /** Cancels every job of one conversation (conversation deleted or switched away). */
    fun cancelConversation(conversationId: String): Int {
        val ids = jobs.entries
            .filter { it.value.conversationId == conversationId }
            .map { it.key }
        return ids.count { cancel(it) != null }
    }

    /** True while the job is registered and still running. */
    fun isActive(jobId: String): Boolean = jobs[jobId]?.job?.isActive == true

    /** Conversations with at least one request still in flight (§16 send gate). */
    fun liveConversationIds(): Set<String> =
        jobs.entries.filter { it.value.job.isActive }.mapTo(mutableSetOf()) { it.value.conversationId }
}
