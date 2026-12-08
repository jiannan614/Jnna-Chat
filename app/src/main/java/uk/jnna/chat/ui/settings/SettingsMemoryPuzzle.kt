package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface

/**
 * The puzzle pieces of the memory-content page.
 *
 * Same vocabulary as the system-prompt editor: one glass card per block, a hairline between blocks,
 * and a preview card at the bottom. The editor's between-block "+" is deliberately absent — the
 * owner asked for the five categories as a fixed set, so there is nothing to insert between them.
 */
private val PuzzleShape = RoundedCornerShape(16.dp)

/** Hairline between two blocks: the seam that makes the cards read as one strip of pieces. */
@Composable
internal fun MemoryPuzzleDivider() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth().height(24.dp),
    ) {
        HorizontalDivider(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
    }
}

/**
 * One profile field as a piece: fixed category name on top, content underneath.
 *
 * Tapping the content edits it in place — the name is the protocol's whitelist label and is never
 * editable, because the model addresses these fields by key.
 */
@Composable
internal fun MemoryPuzzleBlock(
    title: String,
    content: String,
    editing: Boolean,
    onEdit: () -> Unit,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        shape = PuzzleShape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = PuzzleShape, weight = GlassWeight.PANEL, refract = true),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (editing) {
                var text by remember(title, content) { mutableStateOf(content) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.memory_content_label)) },
                    shape = PuzzleShape,
                    minLines = 2,
                    maxLines = 6,
                )
                PuzzleEditActions(
                    saveEnabled = text.trim() != content,
                    onSave = { onSave(text) },
                    onCancel = onCancel,
                )
            } else {
                Text(
                    text = content.ifEmpty { stringResource(R.string.memory_profile_empty) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (content.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.fillMaxWidth().clickable { onEdit() },
                )
            }
        }
    }
}

/** The fifth piece: every global memory that is not one of the four profile fields. */
@Composable
internal fun MemoryMoreBlock(
    rows: List<MemoryEntity>,
    editingId: String?,
    onEdit: (String) -> Unit,
    onSave: (String, String, String) -> Unit,
    onCancel: () -> Unit,
    onDelete: (String) -> Unit,
    onRestore: (String) -> Unit,
) {
    Surface(
        shape = PuzzleShape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = PuzzleShape, weight = GlassWeight.PANEL, refract = true),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.memory_type_more),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_profile_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            rows.forEachIndexed { index, row ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    )
                }
                if (editingId == row.id) {
                    var title by remember(row.id) { mutableStateOf(row.title) }
                    var text by remember(row.id) { mutableStateOf(row.content) }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.memory_name_label)) },
                        shape = PuzzleShape,
                        singleLine = true,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.memory_content_label)) },
                        shape = PuzzleShape,
                        minLines = 2,
                        maxLines = 6,
                    )
                    PuzzleEditActions(
                        saveEnabled = text.isNotBlank() &&
                            (text.trim() != row.content || title.trim() != row.title),
                        onSave = { onSave(row.id, title, text) },
                        onCancel = onCancel,
                    )
                } else {
                    MemoryMoreRow(
                        row = row,
                        onEdit = { onEdit(row.id) },
                        onDelete = { onDelete(row.id) },
                        onRestore = { onRestore(row.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryMoreRow(
    row: MemoryEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
) {
    val contentColor = if (row.enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    val name = row.title.ifBlank {
        row.content.lineSequence().firstOrNull()?.trim()?.take(24).orEmpty()
    }.ifEmpty { stringResource(R.string.memory_untitled) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // The whole strip is the tap target, not just the text column: the first build only made
        // the text clickable and the owner read that as "更多记忆 can't be edited".
        modifier = Modifier.fillMaxWidth().clickable { onEdit() },
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (row.enabled) null else TextDecoration.LineThrough,
            )
            Text(
                text = row.content,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.7f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!row.enabled) {
            IconButton(onClick = onRestore, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.memory_restore),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.Default.Edit,
                contentDescription = stringResource(R.string.memory_edit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.Default.Delete,
                contentDescription = stringResource(R.string.memory_delete),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PuzzleEditActions(
    saveEnabled: Boolean,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        TextButton(onClick = onSave, enabled = saveEnabled) {
            Text(stringResource(R.string.save))
        }
    }
}

/** The preview card: the exact text these five blocks produce, rendered like the prompt editor's. */
@Composable
internal fun MemoryPreviewCard(title: String, text: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Surface(
        shape = PuzzleShape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = PuzzleShape, weight = GlassWeight.PANEL, refract = true),
    ) {
        Text(
            text = text.ifEmpty { stringResource(R.string.memory_preview_empty) },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}
