package uk.jnna.chat.ui.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Upgrade
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryOpRecordView
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.settings.profileFieldLabel
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface
import androidx.compose.runtime.compositionLocalOf

/**
 * Supplies the memory card's data and its one action without threading two more parameters through
 * every message composable.
 *
 * The card sits inside [AssistantMessageContent], which is a pure presentation seam (no ViewModel);
 * the chat screen provides this once, around the message list. Same shape as the other service
 * locals in this package (tool image attachments, streaming interaction controller).
 */
internal class MemoryOpsPresenter(
    val opsFor: (messageId: String) -> Flow<List<MemoryOpRecordView>>,
    val disable: suspend (rowId: String, conversationId: String, layer: String) -> Boolean,
    /** Copy one conversation memory into the global bucket ("提升为全局"). */
    val promote: suspend (rowId: String, conversationId: String) -> Boolean = { _, _ -> false },
)

internal val LocalMemoryOpsPresenter = compositionLocalOf<MemoryOpsPresenter?> { null }

/** Only the header needs a snapshot; the rows keep their own state. */
private val MemoryOpsCardShape = RoundedCornerShape(18.dp)

/**
 * The collapsible "what this reply remembered" card.
 *
 * Collapsed by default: the turn's answer is the content, and a memory operation is metadata. The
 * rows come from `memory_op_records`, never from the message text — `MemoryMarkup` is the only
 * parser of the `<memory_ops>` block and the stored reply is already stripped, so re-parsing here
 * would be a second parser with a second set of bugs.
 *
 * A row whose memory is no longer active (disabled from this card, hard-deleted in settings, or the
 * subject of a `delete` operation) is rendered grey with a strike-through. That is not decoration:
 * `MemoryPromptSection.build()` filters on `enabled`, so the struck line really is no longer
 * injected into the next request.
 */
@Composable
internal fun MemoryOpsCard(
    messageId: String,
    modifier: Modifier = Modifier,
) {
    val presenter = LocalMemoryOpsPresenter.current ?: return
    val recordsFlow = remember(messageId, presenter) { presenter.opsFor(messageId) }
    val records by recordsFlow.collectAsState(initial = emptyList())
    if (records.isEmpty()) return

    val haptics = LocalAgoraHaptics.current
    val scope = rememberCoroutineScope()
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    var expanded by rememberSaveable(messageId) { mutableStateOf(false) }
    val disclosureRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (allowSpatialTransitions) {
            tween(durationMillis = 400, easing = LinearOutSlowInEasing)
        } else {
            snap()
        },
        label = "memoryOpsDisclosure:$messageId",
    )
    val savedCount = records.count { it.op == MemoryOpRecordEntity.OP_SAVE }
    val title = if (savedCount == records.size) {
        stringResource(R.string.memory_ops_card_title_saved, savedCount)
    } else {
        stringResource(R.string.memory_ops_card_title_operations, records.size)
    }

    Box(modifier = modifier.padding(top = 8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(
                    shape = MemoryOpsCardShape,
                    weight = GlassWeight.PANEL,
                    fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tint = MaterialTheme.colorScheme.primary,
                ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MemoryOpsCardShape)
                    .clickable {
                        haptics.toggle(!expanded)
                        expanded = !expanded
                    }
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            ) {
                Icon(
                    Icons.Default.Psychology,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = ChatType.meta,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = disclosureRotation },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = if (allowSpatialTransitions) {
                    fadeIn(tween(400)) + expandVertically(tween(400))
                } else {
                    EnterTransition.None
                },
                exit = if (allowSpatialTransitions) {
                    fadeOut(tween(400)) + shrinkVertically(tween(400))
                } else {
                    ExitTransition.None
                },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp),
                ) {
                    val promoted = remember(messageId) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
                    records.forEach { record ->
                        MemoryOpsRow(
                            record = record,
                            promoted = promoted[record.id] == true,
                            onDisable = {
                                haptics.confirm()
                                scope.launch {
                                    presenter.disable(record.rowId, record.conversationId, record.layer)
                                }
                            },
                            onPromote = {
                                haptics.confirm()
                                scope.launch {
                                    if (presenter.promote(record.rowId, record.conversationId)) {
                                        promoted[record.id] = true
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryOpsRow(
    record: MemoryOpRecordView,
    promoted: Boolean,
    onDisable: () -> Unit,
    onPromote: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        val badge = when (record.op) {
            MemoryOpRecordEntity.OP_UPDATE -> R.string.memory_op_update
            MemoryOpRecordEntity.OP_DELETE -> R.string.memory_op_delete
            MemoryOpRecordEntity.OP_SET -> R.string.memory_op_set
            else -> R.string.memory_op_save
        }
        val badgeTint = if (record.enabled) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        }
        Text(
            text = stringResource(badge),
            style = ChatType.meta,
            fontWeight = FontWeight.SemiBold,
            color = badgeTint,
            maxLines = 1,
            modifier = Modifier.width(40.dp),
        )
        // Category, not layer: the owner asked to read "what was remembered" as 类型：内容, and the
        // audit row already carries enough to name the category — a profile record's rowId *is* the
        // whitelist key, so no extra column and no migration.
        val typeLabel = when (record.layer) {
            MemoryOpRecordEntity.LAYER_PROFILE -> profileFieldLabel(record.rowId)
            MemoryOpRecordEntity.LAYER_GLOBAL_EVENT -> R.string.memory_type_more
            else -> R.string.memory_type_conversation
        }
        Text(
            text = stringResource(R.string.memory_type_prefix, stringResource(typeLabel)),
            style = ChatType.meta,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            maxLines = 1,
        )
        Text(
            text = record.content,
            style = ChatType.metaNormal,
            color = if (record.enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            },
            textDecoration = if (record.enabled) null else TextDecoration.LineThrough,
            modifier = Modifier.weight(1f),
        )
        // "Promote to global": only a live conversation row can be copied into the shared bucket.
        if (record.layer == MemoryOpRecordEntity.LAYER_CONVERSATION &&
            record.enabled && record.op != MemoryOpRecordEntity.OP_DELETE
        ) {
            IconButton(
                onClick = onPromote,
                enabled = !promoted,
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    Icons.Default.Upgrade,
                    contentDescription = stringResource(R.string.memory_promote_global),
                    modifier = Modifier.size(14.dp),
                    tint = if (promoted) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                    },
                )
            }
        }
        // A delete record (or an already disabled one) has nothing left to disable. Profile fields
        // are managed in settings, not from here.
        if (record.enabled && record.op != MemoryOpRecordEntity.OP_DELETE &&
            record.layer != MemoryOpRecordEntity.LAYER_PROFILE
        ) {
            IconButton(onClick = onDisable, modifier = Modifier.size(24.dp)) {
                Icon(
                    Icons.Default.Clear,
                    contentDescription = stringResource(R.string.memory_ops_disable),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
                )
            }
        } else {
            Spacer(modifier = Modifier.width(24.dp))
        }
    }
}
