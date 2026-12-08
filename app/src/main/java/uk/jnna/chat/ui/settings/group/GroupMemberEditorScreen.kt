package uk.jnna.chat.ui.settings.group

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.api.DomesticRequestAdapter
import uk.jnna.chat.data.SystemPromptEntry
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.data.thinkingCapabilityForSelectedModel
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.ModelThinkingCapability
import uk.jnna.chat.ui.components.SystemPromptPickerDialog
import uk.jnna.chat.ui.settings.CollapsingSettingsScaffold
import uk.jnna.chat.ui.settings.PillTabSwitcher
import uk.jnna.chat.ui.settings.SettingsGroup
import uk.jnna.chat.ui.settings.SettingsGroupColumn
import uk.jnna.chat.ui.settings.SettingsItem
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.viewmodel.ChatViewModel
import java.util.UUID

/**
 * 成员编辑 —— Group overhaul §4.1 第二屏。
 *
 * 身份 → 角色 → 生成 → 触发, with the §4.2 rules applied: nothing is edited in place (U2), the
 * thinking level is a segmented control over exactly the levels the model accepts (§3.2 + U3),
 * sampling is a slider with its value shown (U4), the colour picker is gone because the colour is
 * derived from the name (U6), the avatar has a single entry (U7), triggers are a titled row that
 * opens an editor (U8), name and role label share one editor (U9), the model comes from the app's
 * own bottom sheet (U10), every change is written immediately so there is no save button (U11),
 * and the advanced parameters stay folded (U15).
 *
 * A member that does not exist yet is written on the first change that makes it valid (name **and**
 * model present); before that nothing reaches the database, so backing out leaves no half member.
 */
@Composable
internal fun GroupMemberEditorScreen(
    viewModel: ChatViewModel,
    groupId: String,
    existing: GroupMemberEntity?,
    groupImageModel: String?,
    programMode: Boolean,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val systemPrompts by viewModel.settings.systemPrompts.collectAsState()
    val modelAliases by viewModel.settings.modelAliases.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()

    var draft by remember {
        mutableStateOf(
            existing ?: GroupMemberEntity(
                id = UUID.randomUUID().toString(),
                groupId = groupId,
                name = "",
                model = "",
                temperature = 0.7f,
                maxOutput = 2048,
                thinkingLevel = "medium",
                color = autoMemberColor(""),
            ),
        )
    }
    var editingIdentity by remember { mutableStateOf(false) }
    var editingTriggers by remember { mutableStateOf(false) }
    var pickingModel by remember { mutableStateOf(false) }
    var pickingPrompt by remember { mutableStateOf(false) }
    var pickingThinking by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val capability = remember(draft.model, customProviders) {
        if (draft.model.isBlank()) {
            ModelThinkingCapability.Permissive
        } else {
            thinkingCapabilityForSelectedModel(draft.model, customProviders)
        }
    }
    // §3.2: only levels this model actually accepts are offered; a model without an effort selector
    // shows nothing rather than a dead control (§4.3).
    val thinkingOptions = remember(capability) {
        buildList {
            if (capability.canDisableThinking) add("off")
            addAll(capability.supportedEfforts.filterNot { it == "none" })
        }
    }
    val searchSupported = remember(draft.model, customProviders) {
        if (draft.model.isBlank()) {
            false
        } else {
            val parsed = ModelId.parse(draft.model)
            val custom = customProviders.firstOrNull {
                it.name == parsed.providerName || it.ownsIdentity(parsed.providerName)
            }
            DomesticRequestAdapter.webSearchModelSupported(
                explicit = custom?.vendorFlavor ?: VendorFlavor.AUTO,
                baseUrl = null,
                modelId = parsed.modelName,
            )
        }
    }

    fun commit(next: GroupMemberEntity) {
        // §3.2: a level the new model does not accept is clamped here, not silently sent.
        val clamped = next.copy(thinkingLevel = clampThinkingLevel(next.thinkingLevel, capability))
        draft = clamped
        if (clamped.name.isNotBlank() && clamped.model.isNotBlank()) {
            scope.launch { viewModel.saveGroupMember(clamped) }
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { picked ->
        if (picked != null) {
            scope.launch {
                copyAvatarToAppStorage(context, picked)?.let { path ->
                    commit(draft.copy(avatarUri = path))
                }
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
            // 身份 — U7 + U9: one avatar entry, one editor for name and role label.
            SettingsGroup(
                title = stringResource(R.string.group_member_name),
                items = listOf {
                    SettingsItem(
                        leadingContent = {
                            GroupAvatar(
                                avatarUri = draft.avatarUri,
                                name = draft.name,
                                size = 44,
                                onClick = {
                                    photoLauncher.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                                        ),
                                    )
                                },
                            )
                        },
                        headlineContent = {
                            Text(
                                text = draft.name.ifBlank { stringResource(R.string.group_member_name) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = draft.roleLabel.ifBlank {
                                    stringResource(R.string.group_member_role_label)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            if (!draft.avatarUri.isNullOrBlank()) {
                                TextButton(onClick = { commit(draft.copy(avatarUri = null)) }) {
                                    Text(stringResource(R.string.group_member_avatar_remove))
                                }
                            }
                        },
                        modifier = Modifier.clickable { editingIdentity = true },
                    )
                },
            )
            // 角色
            SettingsGroup(
                title = stringResource(R.string.group_member_role),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_model)) },
                            supportingContent = {
                                Text(
                                    text = draft.model.takeIf { it.isNotBlank() }?.let {
                                        modelDisplayName(it, modelAliases, customProviders, true)
                                    } ?: stringResource(R.string.group_member_model_empty),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { pickingModel = true },
                        )
                    },
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_prompt)) },
                            supportingContent = {
                                Text(
                                    text = systemPrompts
                                        .firstOrNull { it.title.isNotBlank() && promptText(it) == draft.rolePrompt }
                                        ?.title
                                        ?: draft.rolePrompt.takeIf { it.isNotBlank() }?.take(60)
                                        ?: stringResource(R.string.group_member_prompt_empty),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { pickingPrompt = true },
                        )
                    },
                ),
            )
            // 生成
            SettingsGroup(
                title = stringResource(R.string.group_generation),
                items = buildList {
                    if (thinkingOptions.isNotEmpty()) {
                        add {
                            if (thinkingOptions.size <= MAX_PILL_OPTIONS) {
                                SettingsItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.group_member_thinking_level))
                                    },
                                    supportingContent = {
                                        PillTabSwitcher(
                                            tabs = thinkingOptions.map { thinkingLevelLabel(it) },
                                            selectedIndex = thinkingOptions
                                                .indexOf(draft.thinkingLevel)
                                                .coerceAtLeast(0),
                                            onSelect = { index ->
                                                commit(
                                                    draft.copy(thinkingLevel = thinkingOptions[index]),
                                                )
                                            },
                                        )
                                    },
                                )
                            } else {
                                // Seven pills truncate every label to an ellipsis; a sheet keeps
                                // every level readable and still marks the current one (U3 fallback).
                                SettingsItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.group_member_thinking_level))
                                    },
                                    supportingContent = {
                                        Text(thinkingLevelLabel(draft.thinkingLevel))
                                    },
                                    modifier = Modifier.clickable { pickingThinking = true },
                                )
                            }
                        }
                    }
                    if (searchSupported) {
                        add {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.group_member_web_search))
                                },
                                trailingContent = {
                                    Switch(
                                        checked = draft.webSearch,
                                        onCheckedChange = { commit(draft.copy(webSearch = it)) },
                                    )
                                },
                            )
                        }
                    }
                    // §5.2: the switch only exists while the group has an image model — otherwise the
                    // feature is invisible rather than disabled (the same condition gates the prompt).
                    if (!groupImageModel.isNullOrBlank()) {
                        add {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.group_member_allow_images))
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.group_member_allow_images_desc))
                                },
                                trailingContent = {
                                    Switch(
                                        checked = draft.imageGeneration,
                                        onCheckedChange = {
                                            commit(draft.copy(imageGeneration = it))
                                        },
                                    )
                                },
                            )
                        }
                    }
                    add {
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
                    }
                },
            )
            // U15: sampling parameters stay folded.
            AnimatedVisibility(visible = advancedOpen) {
                SettingsGroup(
                    title = stringResource(R.string.advanced_title),
                    items = listOf(
                        {
                            GroupSliderRow(
                                label = stringResource(R.string.group_member_temperature),
                                valueLabel = formatTemperature(draft.temperature),
                                value = draft.temperature.coerceIn(0f, 2f),
                                valueRange = 0f..2f,
                                // 0.01 per stop: the temperature is the one parameter where a
                                // coarse track is wrong — 0.05 steps visibly change a reply.
                                steps = TEMPERATURE_STEPS,
                                onValueChange = { next ->
                                    val snapped = (next * 100f).roundToInt() / 100f
                                    commit(draft.copy(temperature = snapped.coerceIn(0f, 2f)))
                                },
                            )
                        },
                        {
                            GroupPresetSliderRow(
                                label = stringResource(R.string.group_member_max_output),
                                presets = MAX_OUTPUT_PRESETS,
                                value = draft.maxOutput,
                                format = ::formatTokens,
                                onPick = { next ->
                                    commit(
                                        draft.copy(
                                            maxOutput = next.coerceIn(
                                                MIN_MAX_OUTPUT,
                                                MAX_MAX_OUTPUT,
                                            ),
                                        ),
                                    )
                                },
                            )
                        },
                    ),
                )
            }
            // 触发 — only meaningful while the group listens in program mode.
            if (programMode) {
                SettingsGroup(
                    title = stringResource(R.string.group_member_triggers),
                    items = listOf {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.group_member_triggers)) },
                            supportingContent = {
                                Text(
                                    text = draft.triggers.joinToString("，")
                                        .ifBlank { stringResource(R.string.no_system_prompt) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.clickable { editingTriggers = true },
                        )
                    },
                )
            }
            // U13: deletion lives here, never on the list row, and it asks first (§3.4 F6).
            if (existing != null) {
                SettingsGroup(
                    title = stringResource(R.string.group_member_delete),
                    items = listOf {
                        SettingsItem(
                            leadingContent = {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            headlineContent = {
                                Text(
                                    text = stringResource(R.string.group_member_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            modifier = Modifier.clickable { confirmingDelete = true },
                        )
                    },
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (editingIdentity) {
        GroupTextEditDialog(
            title = stringResource(R.string.group_member_name),
            fields = listOf(
                GroupEditField(
                    label = stringResource(R.string.group_member_name),
                    initial = draft.name,
                ),
                GroupEditField(
                    label = stringResource(R.string.group_member_role_label),
                    initial = draft.roleLabel,
                ),
            ),
            onConfirm = { values ->
                editingIdentity = false
                val name = values.getOrNull(0)?.trim().orEmpty()
                val label = values.getOrNull(1)?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    // U6: the colour follows the name, so a rename recolours the fallback avatar.
                    commit(draft.copy(name = name, roleLabel = label, color = autoMemberColor(name)))
                }
            },
            onDismiss = { editingIdentity = false },
        )
    }

    if (editingTriggers) {
        GroupTextEditDialog(
            title = stringResource(R.string.group_member_triggers),
            fields = listOf(
                GroupEditField(
                    label = stringResource(R.string.group_member_triggers),
                    initial = draft.triggers.joinToString("，"),
                ),
            ),
            onConfirm = { values ->
                editingTriggers = false
                val raw = values.firstOrNull().orEmpty()
                commit(
                    draft.copy(
                        triggers = raw.split('，', ',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .take(MAX_TRIGGERS),
                    ),
                )
            },
            onDismiss = { editingTriggers = false },
        )
    }

    if (pickingThinking) {
        GroupOptionPickerDialog(
            title = stringResource(R.string.group_member_thinking_level),
            options = thinkingOptions.map { thinkingLevelLabel(it) to it },
            selected = draft.thinkingLevel,
            onPick = { picked ->
                pickingThinking = false
                commit(draft.copy(thinkingLevel = picked))
            },
            onDismiss = { pickingThinking = false },
        )
    }

    if (pickingModel) {
        GroupModelPickerDialog(
            title = stringResource(R.string.group_member_model),
            models = enabledModels.sorted(),
            selected = draft.model,
            modelAliases = modelAliases,
            customProviders = customProviders,
            emptyLabel = stringResource(R.string.group_member_model_empty),
            onPick = { picked ->
                pickingModel = false
                commit(draft.copy(model = picked))
            },
            onDismiss = { pickingModel = false },
        )
    }

    if (pickingPrompt) {
        SystemPromptPickerDialog(
            settings = viewModel.settings,
            initialSelectedId = null,
            selectionKey = draft.rolePrompt,
            onSave = { id ->
                pickingPrompt = false
                val text = systemPrompts.firstOrNull { it.id == id }?.let(::promptText).orEmpty()
                commit(draft.copy(rolePrompt = text))
            },
            onDismiss = { pickingPrompt = false },
        )
    }

    if (confirmingDelete) {
        AgoraDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.group_member_delete)) },
            text = { Text(stringResource(R.string.group_member_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        scope.launch {
                            viewModel.deleteGroupMember(draft.id, groupId)
                            onBack()
                        }
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** The template's own text, placeholders kept: the request resolver expands them later. */
private fun promptText(entry: SystemPromptEntry): String =
    entry.resolvedSystemItems
        .mapNotNull { it.value.takeIf(String::isNotBlank) }
        .joinToString("\n\n")

/**
 * §3.2: what to store for a level the model does not accept.
 *
 * "off" is kept only when the endpoint can actually disable thinking; otherwise the model's own
 * cheapest level is stored, which is the smallest request it accepts.
 */
internal fun clampThinkingLevel(level: String, capability: ModelThinkingCapability): String = when {
    level == "off" || level == "none" ->
        if (capability.canDisableThinking) "off" else capability.lowestEffort ?: "off"
    else -> capability.nearestEffort(level) ?: "off"
}

/** §3: program mode caps the trigger words per member; the router relies on it. */
private const val MAX_TRIGGERS = 5

/** A segmented control stops being readable past this many tabs (every label becomes an ellipsis). */
private const val MAX_PILL_OPTIONS = 4

private const val MIN_MAX_OUTPUT = 256
private const val MAX_MAX_OUTPUT = 16_384

/**
 * The stops the max-output slider lands on, mirroring 设置 → 生成 (`maxTokensPresets`).
 *
 * A 256-token ruler was 64 stops of noise; seven real sizes are what anyone picks, and the slider
 * over the stops keeps the row a slider instead of a wall of chips.
 */
private val MAX_OUTPUT_PRESETS = listOf(256, 512, 1024, 2048, 4096, 8192, 16_384)

/** 0..2 in 0.01 steps → 200 intervals, 199 interior stops. */
private const val TEMPERATURE_STEPS = 199

private fun formatTokens(tokens: Int): String =
    if (tokens >= 1024) "${tokens / 1024}K" else tokens.toString()

private fun formatTemperature(value: Float): String =
    String.format(java.util.Locale.US, "%.2f", value.coerceIn(0f, 2f))
