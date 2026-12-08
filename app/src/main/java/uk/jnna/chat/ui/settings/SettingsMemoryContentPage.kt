package uk.jnna.chat.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.viewmodel.MemoryPromptSection
import uk.jnna.chat.viewmodel.clearGlobalMemories
import uk.jnna.chat.viewmodel.deleteGlobalMemory
import uk.jnna.chat.viewmodel.exportMemoryArchive
import uk.jnna.chat.viewmodel.importMemoryArchive
import uk.jnna.chat.viewmodel.setGlobalMemoryEnabled
import uk.jnna.chat.viewmodel.updateGlobalMemoryTitleAndContent
import uk.jnna.chat.viewmodel.updateProfileField

/**
 * The unified memory-content page, laid out as five puzzle pieces plus data tools and a preview.
 *
 * The owner asked for exactly this shape: the five categories are a fixed set (four profile fields
 * and "更多记忆" for everything else), each one a card with its content underneath, and a preview at
 * the bottom that reads like the system-prompt editor's. Editing stays in place — tap a piece's
 * content, rewrite it, save.
 */
@Composable
fun SettingsMemoryContentPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by viewModel.userProfile.collectAsState(initial = emptyList())
    val memories by viewModel.memories.collectAsState(initial = emptyList())
    val profileByKey = profile.associateBy { it.key }
    val globalRows = remember(memories) { memories.filter { MemoryScope.isGlobal(it.scope) } }
    val previewText = remember(profile, globalRows) {
        MemoryPromptSection.buildPreview(profile, globalRows).orEmpty()
    }

    var editing by remember { mutableStateOf<ContentEdit?>(null) }
    var pendingClearGlobal by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    // 默认追加：冲突保留两版并由助手询问，绝不静默覆盖现有画像。
    var memoryImportAppend by remember { mutableStateOf(true) }
    var ioBusy by remember { mutableStateOf(false) }
    var ioMessage by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                ioBusy = true
                val result = runCatching { viewModel.exportMemoryArchive(context, uri) }
                ioBusy = false
                ioMessage = result.fold(
                    onSuccess = {
                        context.getString(
                            R.string.memory_export_success,
                            it.profileCount,
                            it.memoryCount,
                        )
                    },
                    onFailure = {
                        context.getString(R.string.memory_io_failed, it.message.orEmpty())
                    },
                )
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) pendingImportUri = uri
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.memory_content_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            Column {
                UserProfileKeys.ORDERED.forEach { key ->
                    MemoryPuzzleBlock(
                        title = stringResource(profileFieldLabel(key)),
                        content = profileByKey[key]?.content.orEmpty(),
                        editing = editing == ContentEdit.Profile(key),
                        onEdit = { editing = ContentEdit.Profile(key) },
                        onSave = { text ->
                            scope.launch { viewModel.updateProfileField(key, text) }
                            editing = null
                        },
                        onCancel = { editing = null },
                    )
                    MemoryPuzzleDivider()
                }
                MemoryMoreBlock(
                    rows = globalRows,
                    editingId = (editing as? ContentEdit.Global)?.memoryId,
                    onEdit = { editing = ContentEdit.Global(it) },
                    onSave = { id, title, text ->
                        scope.launch { viewModel.updateGlobalMemoryTitleAndContent(id, title, text) }
                        editing = null
                    },
                    onCancel = { editing = null },
                    onDelete = { id -> scope.launch { viewModel.deleteGlobalMemory(id) } },
                    onRestore = { id -> scope.launch { viewModel.setGlobalMemoryEnabled(id, true) } },
                )
            }

            val dataItems = mutableListOf<@Composable () -> Unit>()
            dataItems += {
                SettingsItem(
                    modifier = Modifier.clickable {
                        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                        exportLauncher.launch("Jnna_memory_$date.json")
                    },
                    headlineContent = { Text(stringResource(R.string.memory_export)) },
                    supportingContent = { Text(stringResource(R.string.memory_export_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.Upload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
            dataItems += {
                SettingsItem(
                    modifier = Modifier.clickable {
                        importLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    headlineContent = { Text(stringResource(R.string.memory_import)) },
                    supportingContent = { Text(stringResource(R.string.memory_import_desc)) },
                    leadingContent = {
                        Icon(
                            Icons.Default.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
            if (globalRows.isNotEmpty()) {
                dataItems += {
                    SettingsItem(
                        headlineContent = {
                            TextButton(onClick = { pendingClearGlobal = true }) {
                                Text(
                                    text = stringResource(R.string.memory_clear_global),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                    )
                }
            }
            SettingsGroup(
                title = stringResource(R.string.memory_data_group),
                items = dataItems,
            )

            MemoryPreviewCard(
                title = stringResource(R.string.memory_preview_title),
                text = previewText,
            )
        }
    }

    if (ioBusy) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { },
            title = { Text(stringResource(R.string.loading_label), fontWeight = FontWeight.Bold) },
            text = { CircularProgressIndicator() },
            confirmButton = { },
        )
    }

    val message = ioMessage
    if (message != null) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { ioMessage = null },
            title = {
                Text(stringResource(R.string.memory_data_group), fontWeight = FontWeight.Bold)
            },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { ioMessage = null }) {
                    Text(stringResource(R.string.provider_close))
                }
            },
        )
    }

    val importUri = pendingImportUri
    if (importUri != null) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { pendingImportUri = null },
            title = {
                Text(
                    stringResource(R.string.memory_import_confirm_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column {
                    Text(stringResource(R.string.memory_import_confirm_message))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.import_memory_mode),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    PillTabSwitcher(
                        tabs = listOf(
                            stringResource(R.string.import_memory_append),
                            stringResource(R.string.import_memory_overwrite),
                        ),
                        selectedIndex = if (memoryImportAppend) 0 else 1,
                        onSelect = { memoryImportAppend = it == 0 },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(
                            if (memoryImportAppend) R.string.import_memory_append_hint
                            else R.string.import_memory_overwrite_hint
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImportUri = null
                    val append = memoryImportAppend
                    scope.launch {
                        ioBusy = true
                        val result = runCatching { viewModel.importMemoryArchive(context, importUri, append) }
                        ioBusy = false
                        ioMessage = result.fold(
                            onSuccess = {
                                context.getString(
                                    R.string.memory_import_success,
                                    it.profileRestored,
                                    it.globalRestored,
                                    it.conversationRestored,
                                    it.skipped,
                                ) + if (it.conflicts > 0) {
                                    "\n" + context.getString(R.string.import_memory_append_hint)
                                } else {
                                    ""
                                }
                            },
                            onFailure = {
                                context.getString(R.string.memory_io_failed, it.message.orEmpty())
                            },
                        )
                    }
                }) {
                    Text(stringResource(R.string.memory_import))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (pendingClearGlobal) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { pendingClearGlobal = false },
            title = {
                Text(
                    stringResource(R.string.memory_clear_confirm_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = { Text(stringResource(R.string.memory_clear_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { viewModel.clearGlobalMemories() }
                    pendingClearGlobal = false
                }) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClearGlobal = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

internal fun profileFieldLabel(key: String): Int = when (key) {
    UserProfileKeys.IDENTITY -> R.string.memory_profile_identity
    UserProfileKeys.PREFERENCES -> R.string.memory_profile_preferences
    UserProfileKeys.TECH_STACK -> R.string.memory_profile_tech_stack
    else -> R.string.memory_profile_ongoing
}

private sealed interface ContentEdit {
    data class Profile(val key: String) : ContentEdit
    data class Global(val memoryId: String) : ContentEdit
}