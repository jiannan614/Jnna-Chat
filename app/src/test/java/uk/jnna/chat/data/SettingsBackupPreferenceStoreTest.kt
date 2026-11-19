package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupPreferenceStoreTest {

    @Test
    fun legacyDownloadFolderIsRewrittenToTheCurrentName() {
        assertEquals(
            "Download/Jnna/Backup",
            SettingsBackupPreferenceStore.renamedLegacyDirectory("Download/Agora/Backup"),
        )
        assertEquals(
            "/storage/emulated/0/Download/Jnna/Backup",
            SettingsBackupPreferenceStore.renamedLegacyDirectory("/storage/emulated/0/Download/Agora/Backup"),
        )
        // The intermediate name is rewritten too, so an upgrade from 0.7.x lands in the same place.
        assertEquals(
            "Download/Jnna/Backup",
            SettingsBackupPreferenceStore.renamedLegacyDirectory("Download/JnnaChat/Backup"),
        )
    }

    @Test
    fun unrelatedFoldersAreLeftAlone() {
        val custom = "/storage/emulated/0/MyBackups/Agora"
        assertEquals(custom, SettingsBackupPreferenceStore.renamedLegacyDirectory(custom))
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3ADownload",
            SettingsBackupPreferenceStore.renamedLegacyDirectory(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload",
            ),
        )
    }

    @Test
    fun backupFileNamesFromBothGenerationsAreRecognised() {
        assertTrue(
            SettingsBackupPreferenceStore.isBackupFileName(
                "${SettingsBackupPreferenceStore.BACKUP_FILE_PREFIX}2026-11-18_10-00-00.agora",
            ),
        )
        // Files written before the rename must still be found for baseline reuse and cleanup.
        assertTrue(SettingsBackupPreferenceStore.isBackupFileName("Agora_backup_2026-11-01_10-00-00.agora"))
        assertFalse(SettingsBackupPreferenceStore.isBackupFileName("JnnaChat_export_2026-11-18.agora"))
        assertFalse(SettingsBackupPreferenceStore.isBackupFileName("holiday-photo.agora"))
    }
}
