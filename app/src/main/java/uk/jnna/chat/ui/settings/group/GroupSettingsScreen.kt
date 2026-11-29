package uk.jnna.chat.ui.settings.group

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jnna.chat.R
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.data.SystemPromptEntry
import uk.jnna.chat.ui.components.SystemPromptPickerDialog
import uk.jnna.chat.ui.settings.CollapsingSettingsScaffold
import uk.jnna.chat.ui.settings.SettingsGroup
import uk.jnna.chat.ui.settings.SettingsGroupColumn
import uk.jnna.chat.ui.settings.SettingsItem
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.viewmodel.ChatViewModel
import java.io.File
import java.util.UUID

/**
 * 群设置（§6.1/§6.2/§10，主人 2026-11-28 要求：**独立设置界面**，不是悬浮窗）。
 *
 * Built from the app's own settings components (`CollapsingSettingsScaffold`, `SettingsGroup`,
 * `SettingsItem`), so the theme, the glass material, the top bar and the two-pane layout are the
 * same ones every other settings page gets — no bespoke dialog surface to drift away from the
 * design system.
 *
 * Member editing replaces the list in place (`editingMember`), which keeps the whole thing one
 * screen with a back step rather than a second navigation route.
 */
@Composable
fun GroupSettingsScreen(
    viewModel: ChatViewModel,
    groupId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val group by viewModel.group(groupId).collectAsState(initial = null)
    val members by viewModel.groupMembers(groupId).collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<GroupMemberEntity?>(null) }
    var creating by remember { mutableStateOf(false) }

    val editingTarget = editing
    if (editingTarget != null || creating) {
        GroupMemberEditorScreen(
            viewModel = viewModel,
            groupId = groupId,
            existing = editingTarget,
            onBack = {
                editing = null
                creating = false
            },
        )
        return
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.group_settings_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            Text(
                text = group?.name.orEmpty(),
                style = ChatType.conversationTitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SettingsGroup(
                title = stringResource(R.string.group_name),
                items = listOf {
                    GroupNameItem(
                        initial = group?.name.orEmpty(),
                        onCommit = { name -> scope.launch { viewModel.renameGroup(groupId, name) } },
                    )
                },
            )
            SettingsGroup(
                title = stringResource(R.string.group_listen_mode),
                items = listOf(
                    {
                        ListenModeItem(
                            label = stringResource(R.string.group_listen_all),
                            description = stringResource(R.string.group_listen_all_desc),
                            selected = GroupEntity.normalizeListenMode(group?.listenMode) == GroupEntity.LISTEN_ALL,
                            onClick = {
                                scope.launch {
                                    viewModel.setGroupListenMode(groupId, GroupEntity.LISTEN_ALL)
                                }
                            },
                        )
                    },
                    {
                        ListenModeItem(
                            label = stringResource(R.string.group_listen_program),
                            description = stringResource(R.string.group_listen_program_desc),
                            selected = GroupEntity.normalizeListenMode(group?.listenMode) == GroupEntity.LISTEN_PROGRAM,
                            onClick = {
                                scope.launch {
                                    viewModel.setGroupListenMode(groupId, GroupEntity.LISTEN_PROGRAM)
                                }
                            },
                        )
                    },
                ),
            )
            SettingsGroup(
                title = stringResource(R.string.group_members),
                items = buildList {
                    if (members.isEmpty()) {
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.group_members_empty)) },
                            )
                        }
                    }
                    members.forEach { member ->
                        add {
                            MemberItem(
                                member = member,
                                onEdit = { editing = member },
                                onDelete = {
                                    scope.launch { viewModel.deleteGroupMember(member.id, groupId) }
                                },
                            )
                        }
                    }
                    add {
                        SettingsItem(
                            headlineContent = {
                                TextButton(onClick = { creating = true }) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.group_member_add))
                                }
                            },
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun GroupNameItem(initial: String, onCommit: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    SettingsItem(
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                if (text.trim().isNotEmpty() && text.trim() != initial) {
                    TextButton(onClick = { onCommit(text) }) { Text(stringResource(R.string.save)) }
                }
            }
        },
    )
}

@Composable
private fun ListenModeItem(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(description) },
        trailingContent = {
            if (selected) {
                Text(
                    text = stringResource(R.string.group_listen_selected),
                    style = ChatType.meta,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun MemberItem(
    member: GroupMemberEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    SettingsItem(
        leadingContent = { MemberAvatar(member, size = 28) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(member.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (member.roleLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = member.roleLabel,
                        style = ChatType.meta,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                CircleShape,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        },
        supportingContent = { Text(member.model) },
        trailingContent = {
            Row {
                IconButton(onClick = onEdit) {
                    Icon(
                        Icons.Default.ArrowForward,
                        contentDescription = stringResource(R.string.group_member_edit),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.group_member_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onEdit),
    )
}

/** §11: an avatar when the member has one; otherwise a colour dot, never a generated picture. */
@Composable
private fun MemberAvatar(member: GroupMemberEntity, size: Int) {
    val uri = member.avatarUri
    if (!uri.isNullOrBlank()) {
        coil.compose.AsyncImage(
            model = uri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size.dp)
                .clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size.dp)
                .background(Color(member.color), CircleShape),
        )
    }
}

/**
 * 成员编辑（§6.2 修订版，主人 2026-11-28）：
 *  - 模型从「设置 → 模型」里勾选的聊天模型里选；
 *  - 角色提示词与用户提示词**合并成一个选择器**，直接套用「设置 → 系统提示词」的模板；
 *  - 头像用系统相册选择，图片复制进应用私有目录（卸载前一直有效）。
 */
@Composable
private fun GroupMemberEditorScreen(
    viewModel: ChatViewModel,
    groupId: String,
    existing: GroupMemberEntity?,
    onBack: () -> Unit,
) {
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val systemPrompts by viewModel.settings.systemPrompts.collectAsState()
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var roleLabel by remember { mutableStateOf(existing?.roleLabel.orEmpty()) }
    var model by remember { mutableStateOf(existing?.model.orEmpty()) }
    var rolePrompt by remember { mutableStateOf(existing?.rolePrompt.orEmpty()) }
    var temperature by remember { mutableStateOf(existing?.temperature?.toString() ?: "0.7") }
    var maxOutput by remember { mutableStateOf(existing?.maxOutput?.toString() ?: "2048") }
    var thinkingLevel by remember { mutableStateOf(existing?.thinkingLevel ?: "medium") }
    var webSearch by remember { mutableStateOf(existing?.webSearch ?: false) }
    var avatarUri by remember { mutableStateOf(existing?.avatarUri.orEmpty()) }
    var triggers by remember { mutableStateOf(existing?.triggers?.joinToString("，").orEmpty()) }
    var color by remember { mutableStateOf(existing?.color ?: MEMBER_COLORS[0]) }
    var pickingModel by remember { mutableStateOf(false) }
    var pickingPrompt by remember { mutableStateOf(false) }

    val photoLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { picked ->
        if (picked != null) {
            scope.launch {
                copyAvatarToAppStorage(context, picked)?.let { avatarUri = it }
            }
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(
            if (existing == null) R.string.group_member_add else R.string.group_member_edit,
        ),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.group_member_name),
                items = listOf {
                    SettingsItem(
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        photoLauncher.launch(
                                            androidx.activity.result.PickVisualMediaRequest(
                                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                                            ),
                                        )
                                    },
                            ) {
                                val uri = avatarUri
                                if (uri.isNotBlank()) {
                                    coil.compose.AsyncImage(
                                        model = uri,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color(color), CircleShape),
                                    )
                                }
                            }
                        },
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.group_member_name)) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        },
                        supportingContent = {
                            Row {
                                TextButton(onClick = { photoLauncher.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                    Text(stringResource(R.string.group_member_avatar_pick))
                                }
                                if (avatarUri.isNotBlank()) {
                                    TextButton(onClick = { avatarUri = "" }) {
                                        Text(stringResource(R.string.group_member_avatar_remove))
                                    }
                                }
                            }
                        },
                    )
                },
            )
            SettingsGroup(
                title = stringResource(R.string.group_member_role),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_role_label)) },
                            trailingContent = {
                                OutlinedTextField(
                                    value = roleLabel,
                                    onValueChange = { roleLabel = it },
                                    singleLine = true,
                                    modifier = Modifier.width(160.dp),
                                )
                            },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_model)) },
                            supportingContent = { Text(model.ifBlank { stringResource(R.string.group_member_model_empty) }) },
                            modifier = Modifier.clickable { pickingModel = true },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_prompt)) },
                            supportingContent = {
                                Text(
                                    systemPrompts.firstOrNull { it.title.isNotBlank() && promptText(it) == rolePrompt }?.title
                                        ?: if (rolePrompt.isBlank()) {
                                            stringResource(R.string.group_member_prompt_empty)
                                        } else {
                                            rolePrompt.take(60)
                                        },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { pickingPrompt = true },
                        )
                    },
                ),
            )
            SettingsGroup(
                title = stringResource(R.string.group_generation),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_temperature)) },
                            trailingContent = {
                                OutlinedTextField(
                                    value = temperature,
                                    onValueChange = { temperature = it },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(96.dp),
                                )
                            },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_max_output)) },
                            trailingContent = {
                                OutlinedTextField(
                                    value = maxOutput,
                                    onValueChange = { maxOutput = it },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(96.dp),
                                )
                            },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_thinking_level)) },
                            supportingContent = { Text(thinkingLevel) },
                            modifier = Modifier.clickable {
                                val index = THINKING_LEVELS.indexOf(thinkingLevel)
                                thinkingLevel = THINKING_LEVELS[(index + 1) % THINKING_LEVELS.size]
                            },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_web_search)) },
                            trailingContent = {
                                Switch(checked = webSearch, onCheckedChange = { webSearch = it })
                            },
                        )
                    },
                ),
            )
            SettingsGroup(
                title = stringResource(R.string.group_member_triggers),
                items = listOf(
                    {
                        SettingsItem(
                            supportingContent = { Text(stringResource(R.string.group_member_triggers_desc)) },
                            headlineContent = {
                                OutlinedTextField(
                                    value = triggers,
                                    onValueChange = { triggers = it },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                        )
                    },
                ),
            )
            SettingsGroup(
                title = stringResource(R.string.group_member_color),
                items = listOf {
                    SettingsItem(
                        headlineContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MEMBER_COLORS.forEach { candidate ->
                                    Box(
                                        modifier = Modifier
                                            .size(if (candidate == color) 28.dp else 22.dp)
                                            .background(Color(candidate), CircleShape)
                                            .clickable { color = candidate },
                                    )
                                }
                            }
                        },
                    )
                },
            )
            TextButton(
                onClick = {
                    scope.launch {
                        viewModel.saveGroupMember(
                            GroupMemberEntity(
                                id = existing?.id ?: UUID.randomUUID().toString(),
                                groupId = groupId,
                                name = name.trim(),
                                rolePrompt = rolePrompt,
                                // D8 修订：只留一个提示词选择，用户提示词不再单独配置。
                                userPrompt = "",
                                model = model.trim(),
                                temperature = temperature.toFloatOrNull()?.coerceIn(0f, 2f) ?: 0.7f,
                                maxOutput = maxOutput.toIntOrNull()?.takeIf { it > 0 } ?: 2048,
                                thinkingLevel = thinkingLevel,
                                webSearch = webSearch,
                                avatarUri = avatarUri.trim().takeIf { it.isNotEmpty() },
                                roleLabel = roleLabel.trim(),
                                color = color,
                                triggers = triggers
                                    .split('，', ',')
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() },
                            ),
                        )
                        onBack()
                    }
                },
                enabled = name.trim().isNotEmpty() && model.trim().isNotEmpty(),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(vertical = 8.dp),
            ) {
                Text(stringResource(R.string.save))
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (pickingModel) {
        ModelPicker(
            models = enabledModels.sorted(),
            onDismiss = { pickingModel = false },
            onPick = { picked ->
                model = picked
                pickingModel = false
            },
        )
    }
    if (pickingPrompt) {
        SystemPromptPickerDialog(
            settings = viewModel.settings,
            initialSelectedId = null,
            selectionKey = rolePrompt,
            onSave = { id ->
                rolePrompt = systemPrompts.firstOrNull { it.id == id }?.let(::promptText).orEmpty()
                pickingPrompt = false
            },
            onDismiss = { pickingPrompt = false },
        )
    }
}

/** The template's own text, placeholders kept: the request resolver expands them later. */
private fun promptText(entry: SystemPromptEntry): String =
    entry.resolvedSystemItems
        .mapNotNull { it.value.takeIf(String::isNotBlank) }
        .joinToString("\n\n")

@Composable
private fun ModelPicker(
    models: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.group_member_model),
                    style = ChatType.conversationTitle,
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (models.isEmpty()) {
                    Text(
                        text = stringResource(R.string.group_member_model_empty),
                        style = ChatType.metaNormal,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.height(280.dp).fillMaxWidth()) {
                    androidx.compose.foundation.lazy.LazyColumn {
                        items(models) { candidate ->
                            Text(
                                text = candidate,
                                style = ChatType.metaNormal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(candidate) }
                                    .padding(vertical = 10.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}

/**
 * Copies a picked picture into app-private storage before returning its path.
 *
 * A gallery `content://` grant does not survive a reboot, so keeping the URI would leave a broken
 * avatar later; a file under `filesDir/group_avatars` is valid until the app is uninstalled.
 */
private suspend fun copyAvatarToAppStorage(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "group_avatars").apply { mkdirs() }
            val target = File(dir, "${UUID.randomUUID()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            target.absolutePath
        }.getOrNull()
    }

/** §6.2 修订：思考可以关闭（"off"），其余三档沿用既有枚举。 */
private val THINKING_LEVELS = listOf("off", "low", "medium", "high")

private val MEMBER_COLORS = listOf(
    0xFF3366CC.toInt(),
    0xFFCC5C33.toInt(),
    0xFF2E8B57.toInt(),
    0xFF8B5CF6.toInt(),
    0xFFD97706.toInt(),
    0xFF0E7490.toInt(),
    0xFFBE185D.toInt(),
    0xFF4B5563.toInt(),
)
