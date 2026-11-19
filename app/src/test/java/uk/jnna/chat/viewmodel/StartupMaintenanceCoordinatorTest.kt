package uk.jnna.chat.viewmodel

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The coordinator used to sequence an update check against auto-backup. This build ships without
 * any update check (upstream's endpoint tracks a repository that does not carry this fork), so the
 * only remaining contract is that startup still kicks off the backup.
 */
class StartupMaintenanceCoordinatorTest {
    @Test
    fun startRunsAutoBackup() = runTest {
        val events = mutableListOf<String>()
        val coordinator = StartupMaintenanceCoordinator(
            scope = this,
            startAutoBackup = { events += "backup" },
        )

        coordinator.start()

        assertEquals(listOf("backup"), events)
    }
}
