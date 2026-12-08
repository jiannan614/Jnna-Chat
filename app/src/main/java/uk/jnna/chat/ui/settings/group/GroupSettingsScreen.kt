package uk.jnna.chat.ui.settings.group

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.ui.settings.CollapsingSettingsScaffold
import uk.jnna.chat.ui.settings.GuardedAnimatedContent
import uk.jnna.chat.ui.settings.SettingsGroup
import uk.jnna.chat.ui.settings.SettingsGroupColumn
import uk.jnna.chat.ui.settings.SettingsItem
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * 群设置（**独立设置界面**，不是悬浮窗）—— Group overhaul §4.1 第一屏。
 *
 * Information architecture, top to bottom: 群信息 → 发言方式 → 成员 → 群级生成. Every rule of §4.2
 * that applies here is honoured: the group name appears exactly once (U1), nothing is edited in
 * place (U2), the listening mode is a marked choice rather than a cycle (U3), members are rows you
 * tap (U13) with a capability summary instead of a raw model id (U12), adding a member is the
 * standard add row (U14), and the per-turn image cap sits behind 高级 (U15).
 *
 * Member editing is a second screen ([GroupMemberEditorScreen]) rather than a second route, so the
 * back stack stays exactly one step deep.
 */
@Composable
fun GroupSettingsScreen(
    viewModel: ChatViewModel,
    groupId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val group by viewModel.group(groupId).collectAsState(initial = null)
    val members by viewModel.groupMembers(groupId).collectAsState(initial = emptyList())
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val modelAliases by viewModel.settings.modelAliases.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val imageModels = remember(enabledModels) {
        enabledModels.filter { ModelImageCapabilityResolver.isImageModel(it) }
    }

    var editing by remember { mutableStateOf<GroupMemberEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var pickingImageModel by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }

    val editingTarget = editing
    // 系统返回必须退回上一层：成员编辑先回群设置，群设置再回聊天。这两个层级此前都没有
    // handler，返回键会穿透到 Activity 默认行为（直接退出应用）——ChatApp 的 onNavigateBack
    // 从未被传入，聊天页那组 handler 在这里全是 disabled。
    BackHandler {
        if (editingTarget != null || creating) {
            editing = null
            creating = false
        } else {
            onBack()
        }
    }
    // 成员编辑是压在群设置之上的第二层。early-return 只有入场没有退场（退出瞬切），换成设置页
    // 统一的 GuardedAnimatedContent：进出都走 spring 滑动 + 缩放 + 淡入。
    GuardedAnimatedContent(
        targetState = editingTarget != null || creating,
        forward = editingTarget != null || creating,
    ) { editor ->
        if (editor) {
            GroupMemberEditorScreen(
                viewModel = viewModel,
                groupId = groupId,
                existing = editingTarget,
                groupImageModel = group?.imageGenModel,
                programMode = GroupEntity.normalizeListenMode(group?.listenMode) == GroupEntity.LISTEN_PROGRAM,
                onBack = {
                    editing = null
                    creating = false
                },
            )
        } else {
            val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { picked ->
        if (picked != null) {
            scope.launch {
                copyAvatarToAppStorage(context, picked)?.let { path ->
                    viewModel.updateGroup(groupId) { it.copy(avatarUri = path) }
                }
            }
        }
    }
    fun pickAvatar() = photoLauncher.launch(
        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
    )

    CollapsingSettingsScaffold(
        title = stringResource(R.string.group_settings_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            // 群信息 — U1: the name lives here and nowhere else.
            SettingsGroup(
                title = stringResource(R.string.group_info),
                items = listOf {
                    SettingsItem(
                        leadingContent = {
                            GroupAvatar(
                                avatarUri = group?.avatarUri,
                                name = group?.name.orEmpty(),
                                size = 40,
                                onClick = ::pickAvatar,
                            )
                        },
                        headlineContent = { Text(stringResource(R.string.group_name)) },
                        supportingContent = {
                            Text(
                                text = group?.name.orEmpty().ifBlank {
                                    stringResource(R.string.group_default_name)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            if (!group?.avatarUri.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            viewModel.updateGroup(groupId) { it.copy(avatarUri = null) }
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.group_member_avatar_remove))
                                }
                            }
                        },
                        modifier = Modifier.clickable { renaming = true },
                    )
                },
            )
            // 发言方式 — U3: a marked choice, never a tap-to-cycle row.
            SettingsGroup(
                title = stringResource(R.string.group_listen_mode),
                items = listOf(
                    {
                        ListenModeItem(
                            label = stringResource(R.string.group_listen_all),
                            description = stringResource(R.string.group_listen_all_desc),
                            selected = GroupEntity.normalizeListenMode(group?.listenMode) ==
                                GroupEntity.LISTEN_ALL,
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
                            selected = GroupEntity.normalizeListenMode(group?.listenMode) ==
                                GroupEntity.LISTEN_PROGRAM,
                            onClick = {
                                scope.launch {
                                    viewModel.setGroupListenMode(groupId, GroupEntity.LISTEN_PROGRAM)
                                }
                            },
                        )
                    },
                ),
            )
            // 成员 — U13: the whole row enters the editor; there is no arrow button and no delete here.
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
                            MemberRow(
                                member = member,
                                modelLabel = modelDisplayName(
                                    member.model,
                                    modelAliases,
                                    customProviders,
                                    true,
                                ),
                                showImageBadge = !group?.imageGenModel.isNullOrBlank() &&
                                    member.imageGeneration,
                                onClick = { editing = member },
                            )
                        }
                    }
                    add {
                        SettingsItem(
                            leadingContent = {
                                Icon(Icons.Default.Add, contentDescription = null)
                            },
                            headlineContent = { Text(stringResource(R.string.group_member_add)) },
                            modifier = Modifier.clickable { creating = true },
                        )
                    }
                },
            )
            // 群级生成 — §5.2: the image model is group-level, and "unset" hides the feature entirely.
            SettingsGroup(
                title = stringResource(R.string.group_group_generation),
                items = listOf(
                    {
                        SettingsItem(
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            headlineContent = { Text(stringResource(R.string.group_image_model)) },
                            supportingContent = {
                                Text(
                                    text = group?.imageGenModel?.takeIf { it.isNotBlank() }?.let {
                                        modelDisplayName(it, modelAliases, customProviders, true)
                                    } ?: stringResource(R.string.not_configured),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { pickingImageModel = true },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_image_model_desc)) },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.advanced_title)) },
                            trailingContent = {
                                Icon(
                                    imageVector = if (advancedOpen) {
                                        Icons.Default.ExpandLess
                                    } else {
                                        Icons.Default.ExpandMore
                                    },
                                    contentDescription = null,
                                )
                            },
                            modifier = Modifier.clickable { advancedOpen = !advancedOpen },
                        )
                    },
                ),
            )
            // U15: the per-turn cap is an advanced parameter and stays folded by default.
            AnimatedVisibility(visible = advancedOpen) {
                SettingsGroup(
                    title = stringResource(R.string.group_max_images_per_turn),
                    items = listOf {
                        GroupPresetSliderRow(
                            label = stringResource(R.string.group_max_images_per_turn),
                            presets = (1..MAX_IMAGES_PER_TURN).toList(),
                            value = (group?.maxImagesPerTurn ?: 1).coerceIn(1, MAX_IMAGES_PER_TURN),
                            format = { it.toString() },
                            onPick = { next ->
                                scope.launch {
                                    viewModel.updateGroup(groupId) { it.copy(maxImagesPerTurn = next) }
                                }
                            },
                            description = stringResource(R.string.group_max_images_per_turn_desc),
                        )
                    },
                )
            }
        }
    }

    if (renaming) {
        GroupTextEditDialog(
            title = stringResource(R.string.group_name),
            fields = listOf(
                GroupEditField(
                    label = stringResource(R.string.group_name),
                    initial = group?.name.orEmpty(),
                ),
            ),
            onConfirm = { values ->
                renaming = false
                val next = values.firstOrNull()?.trim().orEmpty()
                if (next.isNotEmpty()) {
                    scope.launch { viewModel.renameGroup(groupId, next) }
                }
            },
            onDismiss = { renaming = false },
        )
    }

    if (pickingImageModel) {
        GroupModelPickerDialog(
            title = stringResource(R.string.group_image_model),
            models = imageModels,
            selected = group?.imageGenModel.orEmpty(),
            modelAliases = modelAliases,
            customProviders = customProviders,
            emptyLabel = stringResource(R.string.group_image_model_empty),
            clearLabel = stringResource(R.string.group_image_model_clear),
            onClear = {
                pickingImageModel = false
                scope.launch { viewModel.updateGroup(groupId) { it.copy(imageGenModel = null) } }
            },
            onPick = { picked ->
                pickingImageModel = false
                scope.launch { viewModel.updateGroup(groupId) { it.copy(imageGenModel = picked) } }
            },
            onDismiss = { pickingImageModel = false },
        )
    }
        }
    }
}

/** §4.2 U3: the current mode is marked, and tapping a row selects it — it never cycles. */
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
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = stringResource(R.string.group_listen_selected),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/**
 * §4.3: name, role chip, and a capability summary on the second line.
 *
 * A capability the member does not have is not drawn at all — no greyed-out switch, no "unsupported"
 * caption (§4.3). The whole row is the only entry point (U13).
 */
@Composable
private fun MemberRow(
    member: GroupMemberEntity,
    modelLabel: String,
    showImageBadge: Boolean,
    onClick: () -> Unit,
) {
    SettingsItem(
        leadingContent = { GroupAvatar(member.avatarUri, member.name, size = 36) },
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
        supportingContent = {
            Text(
                text = modelLabel + " · " + thinkingLevelLabel(member.thinkingLevel),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (member.webSearch) {
                    CapabilityBadge(
                        icon = Icons.Default.Search,
                        contentDescription = stringResource(R.string.group_member_web_search),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (showImageBadge) {
                    CapabilityBadge(
                        icon = Icons.Default.Image,
                        contentDescription = stringResource(R.string.group_member_allow_images),
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** §3.3: the upper bound of the per-turn image cap; one turn can never spend more than this. */
internal const val MAX_IMAGES_PER_TURN = 5
