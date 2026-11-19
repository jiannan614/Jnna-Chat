package uk.jnna.chat.viewmodel

import kotlinx.coroutines.CoroutineScope

/**
 * Launches one-shot maintenance after the conversation list is visible.
 *
 * Upstream also polled GitHub for a newer Agora release here. That check is gone: it queried the
 * original author's repository, whose releases never track this fork, so it could only produce a
 * wrong answer or offer the wrong package. Auto-backup is the remaining job.
 */
internal class StartupMaintenanceCoordinator(
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
    private val startAutoBackup: () -> Unit,
) {
    fun start() {
        startAutoBackup()
    }
}
