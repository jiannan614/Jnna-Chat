package uk.jnna.chat.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.viewmodel.clearGlobalMemories
import uk.jnna.chat.viewmodel.deleteGlobalMemory
import uk.jnna.chat.viewmodel.exportMemoryArchive
import uk.jnna.chat.viewmodel.importMemoryArchive
import uk.jnna.chat.viewmodel.setGlobalMemoryEnabled
import uk.jnna.chat.viewmodel.updateGlobalMemoryTitleAndContent
import uk.jnna.chat.viewmodel.updateProfileField

/**
 * The unified memory-content page: profile fields and global memories in one name-content list.
 *
 * The owner asked for exactly this shape — no per-field dialogs, both blocks merged, tap a row
 * and edit its name and content right inside the list with a save button. Profile names stay
 * fixed (the whitelist is the model protocol's contract); global entries carry a user-editable
 * title that is never injected. Export/import at the bottom moves every memory layer as JSON.
 */
@Composable
fun SettingsMemoryContentPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by viewModel.userProfile.collectAsState(initial = emptyList())
    val memories by viewModel.memories.collectAsState(initial = emptyList())
    val profileByKey = profile.associateBy { it.key }
    val globalRows = memories.filter { MemoryScope.isGlobal(it.scope) }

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
            val items = mutableListOf<@Composable () -> Unit>()
            UserProfileKeys.ORDERED.forEach { key ->
                val item: @Composable () -> Unit = {
                    val content = profileByKey[key]?.content.orEmpty()
                    val target = ContentEdit.Profile(key)
                    if (editing == target) {
                        ProfileEditRow(
                            fieldKey = key,
                            initial = content,
                            onSave = { text ->
                                scope.launch { viewModel.updateProfileField(key, text) }
                                editing = null
                            },
                            onCancel = { editing = null },
                        )
                    } else {
                        SettingsItem(
                            modifier = Modifier.clickable { editing = target },
                            headlineContent = { Text(stringResource(profileFieldLabel(key))) },
                            supportingContent = {
                                Text(
                                    text = content.ifEmpty {
                                        stringResource(R.string.memory_profile_empty)
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (content.isEmpty()) {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            },
                            trailingContent = {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.memory_edit),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                    }
                }
                items += item
            }
            globalRows.forEach { memory ->
                val item: @Composable () -> Unit = {
                    val target = ContentEdit.Global(memory.id)
                    if (editing == target) {
                        GlobalEditRow(
                            memory = memory,
                            onSave = { title, text ->
                                scope.launch {
                                    viewModel.updateGlobalMemoryTitleAndContent(memory.id, title, text)
                                }
                                editing = null
                            },
                            onCancel = { editing = null },
                        )
                    } else {
                        val fallback = memory.content.lineSequence().firstOrNull()
                            ?.trim()?.take(24).orEmpty()
                        val name = memory.title.ifBlank { fallback }
                            .ifEmpty { stringResource(R.string.memory_untitled) }
                        val contentColor = if (memory.enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        }
                        SettingsItem(
                            modifier = Modifier.clickable { editing = target },
                            headlineContent = {
                                Text(
                                    text = name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = contentColor,
                                    textDecoration = if (memory.enabled) {
                                        null
                                    } else {
                                        TextDecoration.LineThrough
                                    },
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = memory.content,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = contentColor.copy(alpha = 0.7f),
                                )
                            },
                            trailingContent = {
                                Row {
                                    if (!memory.enabled) {
                                        IconButton(onClick = {
                                            scope.launch {
                                                viewModel.setGlobalMemoryEnabled(memory.id, true)
                                            }
                                        }) {
                                            Icon(
                                                Icons.Default.Refresh,
                                                contentDescription = stringResource(R.string.memory_restore),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(onClick = {
                                        scope.launch { viewModel.deleteGlobalMemory(memory.id) }
                                    }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = stringResource(R.string.memory_delete),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
                items += item
            }
            SettingsGroup(
                title = stringResource(R.string.memory_content_title),
                items = items,
            )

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

/** Profile edit in place: the name is the fixed whitelist label, blank content clears the field. */
@Composable
private fun ProfileEditRow(
    fieldKey: String,
    initial: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var text by remember(fieldKey) { mutableStateOf(initial) }
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            text = stringResource(profileFieldLabel(fieldKey)),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.memory_content_label)) },
            minLines = 2,
            maxLines = 6,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            TextButton(
                onClick = { onSave(text) },
                enabled = text.trim() != initial,
            ) {
                Text(stringResource(R.string.save))
            }
        }
    }
}

/** Global edit in place: both the name and the content are the user's to rewrite. */
@Composable
private fun GlobalEditRow(
    memory: MemoryEntity,
    onSave: (String, String) -> Unit,
    onCancel: () -> Unit,
) {
    var title by remember(memory.id) { mutableStateOf(memory.title) }
    var text by remember(memory.id) { mutableStateOf(memory.content) }
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.memory_name_label)) },
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.memory_content_label)) },
            minLines = 2,
            maxLines = 6,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            TextButton(
                onClick = { onSave(title, text) },
                enabled = text.isNotBlank() &&
                    (text.trim() != memory.content || title.trim() != memory.title),
            ) {
                Text(stringResource(R.string.save))
            }
        }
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