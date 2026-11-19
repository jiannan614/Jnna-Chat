package uk.jnna.chat.ui.common

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Keeps a slider gesture authoritative until its final persistence echo arrives. */
@Stable
internal class PersistedSliderFeedbackGate<Display, Persisted>(
    initialPersisted: Persisted,
    private val toDisplay: (Persisted) -> Display,
    private val equivalent: (Persisted, Persisted) -> Boolean = { left, right -> left == right },
) {
    var displayed by mutableStateOf(toDisplay(initialPersisted))
        private set

    private var interacting = false
    private var hasPendingWrite = false
    private var pendingPersisted = initialPersisted
    private var pendingSinceMillis = 0L

    fun updateFromGesture(value: Display) {
        interacting = true
        displayed = value
    }

    fun expectPersisted(value: Persisted, finalDisplay: Display = displayed) {
        interacting = false
        displayed = finalDisplay
        pendingPersisted = value
        hasPendingWrite = true
        pendingSinceMillis = java.lang.System.currentTimeMillis()
    }

    fun settleWithoutWrite(persisted: Persisted, finalDisplay: Display = toDisplay(persisted)) {
        interacting = false
        hasPendingWrite = false
        pendingPersisted = persisted
        displayed = finalDisplay
    }

    fun reconcile(persisted: Persisted): Boolean {
        if (interacting) return false
        if (hasPendingWrite) {
            val settled = equivalent(persisted, pendingPersisted)
            // A write that never comes back (dropped, coalesced with another change, or rejected
            // by the endpoint) used to latch this gate shut forever: every later value was
            // "stale" and the slider stopped responding. After the grace period the newest stored
            // value wins, so the control always recovers on its own.
            val abandoned = !settled &&
                java.lang.System.currentTimeMillis() - pendingSinceMillis > PENDING_TIMEOUT_MILLIS
            if (!settled && !abandoned) return false
            hasPendingWrite = false
        }
        pendingPersisted = persisted
        displayed = toDisplay(persisted)
        return true
    }
}

/** How long a committed value may take to come back before the gate stops waiting for it. */
private const val PENDING_TIMEOUT_MILLIS = 900L
