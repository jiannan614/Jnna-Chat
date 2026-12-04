package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.MemoryOp
import uk.jnna.chat.model.MessageStatus

internal data class GenerationCompletionEffectsRequest(
    val terminalPersisted: Boolean,
    val status: MessageStatus,
    val text: String,
    val notificationText: String,
    val conversationId: String,
    val modelMessageId: String,
    val foregroundLeaseAcquired: Boolean,
    val isContextCompact: Boolean,
    val conversationVisible: Boolean?,
    val hasPendingContinuation: Boolean = false,
    /** Operations parsed from the raw reply; empty for compact/error replies and when disabled. */
    val memoryOps: List<MemoryOp> = emptyList(),
    /** `[n]` → row id for the request that produced this reply. */
    val memoryRefs: Map<Int, String> = emptyMap(),
    /** `[gN]` → global event row id, frozen with the same request. */
    val memoryGlobalRefs: Map<Int, String> = emptyMap(),
    /** Group member that owns this reply; becomes `memories.source` (§4). Null = 1:1 chat. */
    val memorySource: String? = null,
    val memoryDropped: Int = 0,
)

internal data class GenerationCompletionEffectsCallbacks(
    val onMessagePersisted: ((messageId: String, text: String) -> Unit)?,
    val onStreamClear: () -> Unit,
    val onLoadingChange: (Boolean) -> Unit,
    val hasQueuedSends: () -> Boolean,
)

internal fun GenerationCallbacks.completionEffectsCallbacks(
    onMessagePersisted: ((messageId: String, text: String) -> Unit)? = null,
) = GenerationCompletionEffectsCallbacks(
    onMessagePersisted = onMessagePersisted,
    onStreamClear = onStreamClear,
    onLoadingChange = onLoadingChange,
    hasQueuedSends = hasQueuedSends,
)

/** Executes post-finalization presentation/resource effects without owning Run-state authority. */
internal class GenerationCompletionEffectsExecutor(
    private val isAppInForeground: () -> Boolean,
    private val releaseForegroundLease: (modelMessageId: String) -> Unit,
    private val notify: (text: String, conversationId: String, status: MessageStatus) -> Unit,
    private val memoryRunner: MemoryEffectRunner? = null,
) {
    suspend fun execute(
        request: GenerationCompletionEffectsRequest,
        callbacks: GenerationCompletionEffectsCallbacks,
    ) {
        try {
            if (request.terminalPersisted && request.text.isNotBlank()) {
                callbacks.onMessagePersisted?.invoke(request.modelMessageId, request.text)
            }
        } catch (_: Exception) {
            // Indexing is non-authoritative and must never break terminal cleanup.
        }
        if (request.terminalPersisted) {
            callbacks.onStreamClear()
            callbacks.onLoadingChange(false)
        }
        if (request.foregroundLeaseAcquired) {
            releaseForegroundLease(request.modelMessageId)
        }
        // Memory writes sit on the same serial settlement as the persistence above, after the UI
        // has been released: they are user data, but they are never allowed to delay the bubble or
        // turn a successful reply into an error.
        if (request.terminalPersisted && request.memoryOps.isNotEmpty() && request.status == MessageStatus.SUCCESS) {
            try {
                val result = memoryRunner?.apply(
                    conversationId = request.conversationId,
                    // The card is keyed by the reply that produced the operations.
                    messageId = request.modelMessageId,
                    // §4: the shared board records which role stored the fact.
                    source = request.memorySource,
                    ops = request.memoryOps,
                    refToRowId = request.memoryRefs,
                    gRefToRowId = request.memoryGlobalRefs,
                    droppedByParser = request.memoryDropped,
                )
                if (result != null) {
                    // The audit trail for memory lives here, not in the message schema. The records
                    // themselves were committed by the DAO transaction that performed each write;
                    // inserting them here would put them outside that transaction and let the two
                    // tables diverge on a crash.
                    uk.jnna.chat.util.DebugLog.d(
                        "Memory",
                        "scope=${result.scope} saved=${result.saved} updated=${result.updated} " +
                            "deleted=${result.deleted} set=${result.set} missed=${result.missed} " +
                            "dropped=${result.dropped} records=${result.records.size}",
                    )
                }
            } catch (_: Exception) {
                // Diagnostics only: memory is a side effect of the message, not its condition.
            }
        }

        val hasPendingGuidance =
            request.hasPendingContinuation || callbacks.hasQueuedSends()
        val appInForeground = if (request.conversationVisible == null) {
            isAppInForeground()
        } else {
            false
        }
        if (
            request.terminalPersisted &&
            request.notificationText.isNotBlank() &&
            shouldPostGenerationTerminalNotification(
                messageStatus = request.status,
                hasPendingGuidance = hasPendingGuidance,
                isContextCompact = request.isContextCompact,
                appInForeground = appInForeground,
                conversationVisible = request.conversationVisible,
            )
        ) {
            notify(request.notificationText, request.conversationId, request.status)
        }
    }
}
