package uk.jnna.chat.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * Memory management: the three switches that decide whether memory exists and who may write it,
 * one entry into the unified memory-content page (profile + global, edited in place), and the
 * per-conversation board — because conversation memory is still strictly per window.
 *
 * The conversation board stays read-only besides deletion: the model writes these rows, and a
 * manual "add memory" form would need a scope picker whose failure mode (writing into the wrong
 * window) is exactly what the per-conversation design exists to prevent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMemoryPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    var showContentPage by remember { mutableStateOf(false) }
    // 记忆内容是压在本页之上的第二层：没有这个 handler 时返回键会被 SettingsScreen 的那一个
    // 一次性弹回设置首页，跨过记忆页。
    BackHandler(enabled = showContentPage) { showContentPage = false }
    // 记忆内容是压在概览之上的第二层。两件事都靠这个 host：early-return 会让切换变成瞬切，
    // 而设置页的其它二级页（供应商/提示词/开发者）走的是同一套 GuardedAnimatedContent。
    GuardedAnimatedContent(
        targetState = showContentPage,
        forward = showContentPage,
    ) { contentPage ->
        if (contentPage) {
            SettingsMemoryContentPage(viewModel, onBack = { showContentPage = false })
        } else {
            MemoryOverview(
                viewModel = viewModel,
                onBack = onBack,
                onOpenContent = { showContentPage = true },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemoryOverview(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onOpenContent: () -> Unit,
) {
    val memories by viewModel.memories.collectAsState(initial = emptyList())
    val profile by viewModel.userProfile.collectAsState(initial = emptyList())
    val members by viewModel.groupMembers.collectAsState(initial = emptyList())
    val memberNames = remember(members) { members.associate { it.id to it.name } }
    val conversations by viewModel.conversations.collectAsState()
    val memoryEnabled by viewModel.settings.memoryEnabled.collectAsState()
    val autoWrite by viewModel.settings.memoryAutoWrite.collectAsState()
    val globalWrite by viewModel.settings.memoryGlobalWrite.collectAsState()
    val scope = rememberCoroutineScope()
    var pendingClear by remember { mutableStateOf<ClearTarget?>(null) }
    var editing by remember { mutableStateOf<MemoryEdit?>(null) }

    val titles = conversations.orEmpty().associate { it.id to it.title }
    val globalCount = memories.count { MemoryScope.isGlobal(it.scope) }
    val groups = memories
        .filterNot { MemoryScope.isGlobal(it.scope) }
        .groupBy { MemoryScope.conversationIdOf(it.scope).orEmpty() }
        .toList()
        .sortedByDescending { (_, rows) -> rows.maxOf { it.updatedAt } }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_memory),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            val enabledItem: @Composable () -> Unit = {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.memory_enabled)) },
                    supportingContent = { Text(stringResource(R.string.memory_enabled_desc)) },
                    leadingContent = { Icon(Icons.Default.Psychology, contentDescription = null) },
                    trailingContent = {
                        Switch(
                            checked = memoryEnabled,
                            onCheckedChange = { viewModel.settings.setMemoryEnabled(it) },
                        )
                    },
                )
            }
            val autoWriteItem: @Composable () -> Unit = {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.memory_auto_write)) },
                    supportingContent = { Text(stringResource(R.string.memory_auto_write_desc)) },
                    trailingContent = {
                        Switch(
                            checked = autoWrite,
                            onCheckedChange = { viewModel.settings.setMemoryAutoWrite(it) },
                            enabled = memoryEnabled,
                        )
                    },
                )
            }
            val globalWriteItem: @Composable () -> Unit = {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.memory_global_write)) },
                    supportingContent = { Text(stringResource(R.string.memory_global_write_desc)) },
                    trailingContent = {
                        Switch(
                            checked = globalWrite,
                            onCheckedChange = { viewModel.settings.setMemoryGlobalWrite(it) },
                            enabled = memoryEnabled,
                        )
                    },
                )
            }
            SettingsGroup(
                title = stringResource(R.string.settings_memory),
                items = listOf(enabledItem, autoWriteItem, globalWriteItem),
            )

            // ── Unified content page: profile + global, one name-content list ────────
            val contentEntry: @Composable () -> Unit = {
                SettingsItem(
                    modifier = Modifier.clickable { onOpenContent() },
                    headlineContent = { Text(stringResource(R.string.memory_content_title)) },
                    supportingContent = {
                        Text(
                            stringResource(
                                R.string.memory_content_summary,
                                profile.size,
                                globalCount,
                            ),
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
            SettingsGroup(
                title = stringResource(R.string.memory_content_title),
                items = listOf(contentEntry),
            )

            if (groups.isEmpty() && globalCount == 0 && profile.isEmpty()) {
                val emptyItem: @Composable () -> Unit = {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.memory_empty)) },
                        supportingContent = { Text(stringResource(R.string.memory_empty_desc)) },
                    )
                }
                SettingsGroup(
                    title = stringResource(R.string.settings_memory),
                    items = listOf(emptyItem),
                )
            } else if (groups.isNotEmpty()) {
                groups.forEach { (conversationId, rows) ->
                    val title = titles[conversationId]
                        ?: stringResource(R.string.memory_unknown_conversation)
                    val items = mutableListOf<@Composable () -> Unit>()
                    rows.forEach { memory ->
                        val row: @Composable () -> Unit = {
                            MemoryRow(
                                memory = memory,
                                authorName = memoryAuthorName(memory.source, memberNames),
                                onEdit = { editing = MemoryEdit(memory, conversationId) },
                                onRestore = {
                                    scope.launch {
                                        viewModel.enableMemory(memory.id, conversationId)
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        viewModel.deleteMemory(memory.id, conversationId)
                                    }
                                },
                            )
                        }
                        items += row
                    }
                    val clearGroup: @Composable () -> Unit = {
                        SettingsItem(
                            headlineContent = {
                                TextButton(
                                    onClick = {
                                        pendingClear = ClearTarget.Conversation(conversationId)
                                    },
                                ) {
                                    Text(stringResource(R.string.memory_clear_conversation))
                                }
                            },
                        )
                    }
                    items += clearGroup
                    SettingsGroup(
                        title = title + " · " + stringResource(R.string.memory_count, rows.size),
                        items = items,
                    )
                }
                val clearAll: @Composable () -> Unit = {
                    SettingsItem(
                        headlineContent = {
                            TextButton(onClick = { pendingClear = ClearTarget.All }) {
                                Text(
                                    text = stringResource(R.string.memory_clear_all),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                    )
                }
                SettingsGroup(
                    title = stringResource(R.string.settings_memory),
                    items = listOf(clearAll),
                )
            }
        }
    }

    val edit = editing
    if (edit != null) {
        MemoryEditDialog(
            memory = edit.memory,
            onDismiss = { editing = null },
            onSave = { text ->
                scope.launch {
                    viewModel.updateMemory(edit.memory.id, edit.conversationId, text)
                }
                editing = null
            },
        )
    }

    val target = pendingClear
    if (target != null) {
        AgoraDialog(
            containerColor = Color.Transparent,
            onDismissRequest = { pendingClear = null },
            title = {
                Text(
                    stringResource(R.string.memory_clear_confirm_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = { Text(stringResource(R.string.memory_clear_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            when (target) {
                                is ClearTarget.All -> viewModel.clearAllMemories()
                                is ClearTarget.Conversation ->
                                    viewModel.clearMemoriesFor(target.conversationId)
                            }
                        }
                        pendingClear = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * One stored fact.
 *
 * [MemoryEntity.enabled] is the single source of truth for "is this still injected", and the card
 * inside a reply can turn it off. Rendering such a row as if nothing happened made the two screens
 * disagree about the same database row, so a disabled memory is greyed and struck through here too —
 * and gets an explicit way back (`继续记住`), because editing the text does not re-enable it.
 */
@Composable
private fun MemoryRow(
    memory: MemoryEntity,
    authorName: String?,
    onEdit: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val contentColor = if (memory.enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    SettingsItem(
        headlineContent = {
            Text(
                text = memory.content,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = contentColor,
                textDecoration = if (memory.enabled) null else TextDecoration.LineThrough,
            )
        },
        supportingContent = authorName?.let { name ->
            { Text(stringResource(R.string.memory_stored_by, name)) }
        },
        trailingContent = {
            Row {
                // The model writes these, but they are the user's data: every row can be rewritten
                // or dropped, so a wrong "fact" never has to be lived with.
                if (!memory.enabled) {
                    IconButton(onClick = onRestore) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.memory_restore),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.memory_edit),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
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

@Composable
private fun MemoryEditDialog(
    memory: MemoryEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(memory.id) { mutableStateOf(memory.content) }
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.memory_edit),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text) },
                enabled = text.isNotBlank() && text.trim() != memory.content,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * The role that stored a shared memory (§4), or null when the row has no group author.
 *
 * `memories.source` is the member id in a group and `model` in a 1:1 chat, so an unknown or legacy
 * value simply renders no author line instead of a confusing "model".
 */
internal fun memoryAuthorName(source: String?, memberNames: Map<String, String>): String? =
    source?.takeIf { it.isNotBlank() && it != MemoryEntity.SOURCE_MODEL }
        ?.let(memberNames::get)

private data class MemoryEdit(val memory: MemoryEntity, val conversationId: String)

private sealed interface ClearTarget {
    data object All : ClearTarget
    data class Conversation(val conversationId: String) : ClearTarget
}