package uk.jnna.chat.ui.settings.group

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.jnna.chat.R
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.ui.settings.SettingsItem
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.ui.theme.ChatType
import java.io.File
import java.util.UUID

/**
 * Group overhaul §4: the pieces both group screens share.
 *
 * Everything here exists to satisfy one of the UI rules: no inline inputs (U2), one avatar entry
 * (U7), no separate colour picker (U6), the app's own sheet instead of a hand-drawn dialog (U10),
 * friendly model names (U12).
 */

/** The palette a nameless member colour is drawn from; the stored value stays stable per name. */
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

/**
 * U6: the colour is derived, never chosen. Same name → same colour, so a member keeps its identity
 * across renames of *other* members and no picker has to exist.
 */
internal fun autoMemberColor(name: String): Int {
    val key = name.trim().ifEmpty { "?" }
    val hash = key.fold(0) { acc, ch -> acc * 31 + ch.code }
    return MEMBER_COLORS[((hash % MEMBER_COLORS.size) + MEMBER_COLORS.size) % MEMBER_COLORS.size]
}

/**
 * U6/U7: an avatar when there is one, otherwise the name's first character on its derived colour.
 * The whole circle is the only entry point — there is no separate "choose photo" button below it.
 */
@Composable
internal fun GroupAvatar(
    avatarUri: String?,
    name: String,
    size: Int,
    onClick: (() -> Unit)? = null,
) {
    val uri = avatarUri?.takeIf { it.isNotBlank() }
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(autoMemberColor(name).let { Color(it) })
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (uri != null) {
            coil.compose.AsyncImage(
                model = uri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size.dp),
            )
        } else {
            Text(
                text = name.trim().take(1).ifEmpty { "?" },
                color = Color.White,
                style = if (size >= 40) ChatType.conversationTitle else ChatType.metaNormal,
            )
        }
    }
}

/** A small capability badge; a capability the model does not have is never rendered at all (§4.3). */
@Composable
internal fun CapabilityBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
    )
}

/**
 * U3: the stored enum value never reaches the screen. Unknown values fall back to the default label
 * instead of showing a raw `off/low/medium/high` string (§4.4).
 */
@Composable
internal fun thinkingLevelLabel(level: String): String = when (level.trim().lowercase()) {
    "off", "none", "" -> stringResource(R.string.thinking_control_off)
    "minimal" -> stringResource(R.string.gen_thinking_level_minimal)
    "low" -> stringResource(R.string.gen_thinking_level_low)
    "medium" -> stringResource(R.string.gen_thinking_level_medium)
    "high" -> stringResource(R.string.gen_thinking_level_high)
    "xhigh" -> stringResource(R.string.gen_thinking_level_xhigh)
    "max" -> stringResource(R.string.gen_thinking_level_max)
    else -> stringResource(R.string.gen_thinking_level_medium)
}

/** One editable text field of [GroupTextEditDialog]. */
internal data class GroupEditField(
    val label: String,
    val initial: String,
    val singleLine: Boolean = true,
)

/**
 * A continuous parameter row, laid out like 设置 → 生成 (`GenParamSlider`).
 *
 * The slider is full width **under** the label, never in `SettingsItem.trailingContent`: the
 * trailing slot is measured first and a slider claims all remaining width, which squeezed the label
 * into a one-character column. The value sits on the label line in the accent colour, so the row
 * reads as "name … value" and the track never has to carry a number.
 */
@Composable
internal fun GroupSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
    description: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (description != null) {
            Text(
                text = description,
                style = ChatType.metaNormal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

/**
 * The discrete variant: a slider over **preset stops**, exactly like max-output in 设置 → 生成.
 *
 * The track is not a ruler — each stop is one real value, so the thumb can only land on a number the
 * user would have typed. A stored value that is not one of the stops shows the nearest stop without
 * writing anything until the thumb actually moves.
 */
@Composable
internal fun GroupPresetSliderRow(
    label: String,
    presets: List<Int>,
    value: Int,
    format: (Int) -> String,
    onPick: (Int) -> Unit,
    description: String? = null,
) {
    if (presets.isEmpty()) return
    val index = presets.indices.minByOrNull { kotlin.math.abs(presets[it] - value) } ?: 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = format(presets[index]),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (description != null) {
            Text(
                text = description,
                style = ChatType.metaNormal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Slider(
            value = index.toFloat(),
            onValueChange = { raw ->
                val next = raw.roundToInt().coerceIn(0, presets.lastIndex)
                if (presets[next] != value) onPick(presets[next])
            },
            valueRange = 0f..presets.lastIndex.toFloat(),
            steps = (presets.size - 2).coerceAtLeast(0),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

/**
 * A flat option picker for values that do not fit a segmented control.
 *
 * U3 asks for a segmented control, but a row of seven pills truncates every label to an ellipsis —
 * which is worse than no control at all. Four options or fewer use the pills; anything wider opens
 * this dialog, so every level stays readable and the current one is marked.
 */
@Composable
internal fun GroupOptionPickerDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AgoraDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, style = ChatType.sheetTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                options.forEach { (label, value) ->
                    PickerRow(
                        label = label,
                        selected = value == selected,
                        onClick = { onPick(value) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * U2/U8/U9: editing happens in a dialog, never inside the settings row. Confirm writes, cancel
 * writes nothing, and there is no floating save button anywhere on the screen (U11).
 */
@Composable
internal fun GroupTextEditDialog(
    title: String,
    fields: List<GroupEditField>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var values by remember { mutableStateOf(fields.map { it.initial }) }
    AgoraDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                fields.forEachIndexed { index, field ->
                    OutlinedTextField(
                        value = values[index],
                        onValueChange = { next ->
                            values = values.toMutableList().also { it[index] = next }
                        },
                        label = { Text(field.label) },
                        singleLine = field.singleLine,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(values) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * U10/U12: the app's own dialog, grouped by vendor, with the current choice marked.
 *
 * [clearLabel] adds a first row that selects nothing — the group image model needs it, because
 * "no image model" is a real, supported state there (§10.5).
 */
@Composable
internal fun GroupModelPickerDialog(
    title: String,
    models: List<String>,
    selected: String,
    modelAliases: Map<String, String>,
    customProviders: List<CustomProviderConfig>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    emptyLabel: String,
    clearLabel: String? = null,
    onClear: (() -> Unit)? = null,
) {
    val grouped = remember(models, customProviders) {
        models.groupBy { ModelId.parse(it).providerName }
            .toSortedMap()
    }
    AgoraDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, style = ChatType.sheetTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (models.isEmpty()) {
                    Text(
                        text = emptyLabel,
                        style = ChatType.body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                if (clearLabel != null && onClear != null) {
                    PickerRow(
                        label = clearLabel,
                        selected = selected.isBlank(),
                        onClick = onClear,
                    )
                }
                grouped.forEach { (provider, providerModels) ->
                    Text(
                        text = providerDisplayName(provider, customProviders),
                        style = ChatType.thoughtTitle,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                    )
                    providerModels.forEach { candidate ->
                        PickerRow(
                            label = modelDisplayName(
                                candidate,
                                modelAliases,
                                customProviders,
                                false,
                            ),
                            selected = candidate == selected,
                            onClick = { onPick(candidate) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** One selectable row of a picker dialog: body-size text, a check when it is the current value. */
@Composable
private fun PickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = label,
            style = ChatType.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Copies a picked picture into app-private storage before returning its path.
 *
 * A gallery `content://` grant does not survive a reboot, so keeping the URI would leave a broken
 * avatar later; a file under `filesDir/group_avatars` is valid until the app is uninstalled.
 */
internal suspend fun copyAvatarToAppStorage(context: Context, uri: Uri): String? =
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
