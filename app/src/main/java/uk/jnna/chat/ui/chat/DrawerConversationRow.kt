package uk.jnna.chat.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.model.ChatConversation
import uk.jnna.chat.ui.common.AgoraHaptics
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * One conversation row of the drawer list: the selection pill plus, between two adjacent rows
 * of the same group, a hairline rule drawn at the bottom of the row's outer container (plan a).
 * The long-press context menu is anchored to the same container, so the popup and the row keep
 * moving together.
 *
 * Split out of `ChatDrawerContent.kt` to stay inside the 800-line source budget; the drawer list
 * still owns the key order and decides [showDivider], this file only renders one row.
 */
@Composable
internal fun DrawerConversationRow(
    conversation: ChatConversation,
    isSelected: Boolean,
    title: String,
    indicator: DrawerConversationIndicator,
    menuEnabled: Boolean,
    deleteEnabled: Boolean,
    isSwitching: Boolean,
    haptics: AgoraHaptics,
    viewModel: ChatViewModel,
    scope: CoroutineScope,
    requestPinScroll: (String) -> Unit,
    onRequestClose: suspend () -> Unit,
    onRequestRename: (String, String) -> Unit,
    onRequestDelete: (String) -> Unit,
    showDivider: Boolean,
    /** §10: a group row carries the group-settings entry and the group icon. */
    isGroup: Boolean = false,
) {
    val unreadDescription = stringResource(R.string.conversation_unread_generation)
    var showMenu by remember { mutableStateOf(false) }
    var pressOffset by remember { mutableStateOf(DpOffset.Zero) }
    var lastPosition by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val selectionContainerColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionContainer",
    )
    val selectionContentColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionContent",
    )
    val selectionIndicatorColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(durationMillis = 250),
        label = "drawerConversationSelectionIndicator",
    )
    Box(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                // 48 dp: the top of the 46–48 dp band, leaving room for the 24 sp title line
                // plus the hairline rule drawn inside the container's bottom padding.
                .height(48.dp)
                .padding(vertical = 2.dp)
                .clip(CircleShape)
                .pointerInput(showMenu) {
                    if (!showMenu) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(
                                    PointerEventPass.Initial,
                                )
                                lastPosition =
                                    event.changes.first().position
                            }
                        }
                    }
                }
                .combinedClickable(
                    enabled = !isSwitching,
                    hapticFeedbackEnabled = false,
                    onClick = {
                        viewModel.selectConversation(conversation.id)
                        scope.launch {
                            onRequestClose()
                        }
                    },
                    onLongClick = {
                        haptics.longPress()
                        pressOffset = with(density) {
                            val x = lastPosition.x
                                .toDp()
                                .coerceIn(16.dp, 200.dp)
                            // Reviewed against the 48 dp row: the offset is relative to the
                            // press point, so the taller row does not shift the popup by
                            // itself; the -28 dp lift still keeps the menu's first item near
                            // the finger without covering it.
                            DpOffset(
                                x,
                                lastPosition.y.toDp() - 28.dp,
                            )
                        }
                        showMenu = true
                    }
                ),
            color = selectionContainerColor,
            shape = CircleShape
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // §10: a group row is told apart by this icon, not by a separate list.
                if (isGroup) {
                    Icon(
                        Icons.Default.Groups,
                        contentDescription = stringResource(R.string.group_settings_title),
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 6.dp),
                        tint = selectionContentColor.copy(alpha = 0.7f),
                    )
                }
                Crossfade(
                    targetState = title,
                    animationSpec = tween(
                        durationMillis = 200,
                        easing = FastOutSlowInEasing,
                    ),
                    modifier = Modifier.weight(1f),
                    label = "DrawerConversationTitleCrossfade",
                ) { currentTitle ->
                    Text(
                        text = currentTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 17.sp,
                            lineHeight = 24.sp,
                        ),
                        fontWeight = FontWeight.Medium,
                        color = selectionContentColor,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier.size(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible =
                            indicator ==
                                DrawerConversationIndicator.GENERATING,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(200)),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = selectionIndicatorColor,
                        )
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible =
                            indicator ==
                                DrawerConversationIndicator.UNREAD,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(200)),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    CircleShape,
                                )
                                .semantics {
                                    contentDescription =
                                        unreadDescription
                                },
                        )
                    }
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // 16 dp inside the row, plus the content column's own gutter, keeps the rule
                    // level with the title text on both ends. Since #44 the drawer's right gutter
                    // is `16 dp + feather`, so the right end sits 32 dp + feather from the pane
                    // edge: deliberately inside the fade band, not under it.
                    .padding(horizontal = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
        }

        AgoraDropdownMenu(
            containerColor =
                MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 16.dp,
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
            offset = pressOffset
        ) {
            if (isGroup) {
                // §10: 群入口 — opens the group's settings (members, listen mode) from the row menu.
                AgoraDropdownMenuItem(
                    text = { Text(stringResource(R.string.group_settings_title)) },
                    leadingIcon = { Icon(Icons.Default.Groups, contentDescription = null) },
                    enabled = menuEnabled,
                    onClick = {
                        showMenu = false
                        viewModel.openGroupSettings(conversation.id)
                    },
                )
            }
            AgoraDropdownMenuItem(
                text = { Text(stringResource(if (conversation.isPinned) {
                    R.string.unpin_conversation
                } else {
                    R.string.pin_conversation
                })) },
                leadingIcon = {
                    Icon(
                        if (conversation.isPinned) Icons.Outlined.PushPin
                        else Icons.Default.PushPin,
                        contentDescription = null,
                    )
                },
                enabled = menuEnabled,
                onClick = {
                    showMenu = false
                    if (!conversation.isPinned) {
                        requestPinScroll(conversation.id)
                    }
                    viewModel.setConversationPinned(
                        conversation.id, !conversation.isPinned,
                    )
                },
            )
            AgoraDropdownMenuItem(
                text = { Text(stringResource(if (conversation.isArchived) {
                    R.string.unarchive_conversation
                } else {
                    R.string.archive_conversation
                })) },
                leadingIcon = {
                    Icon(
                        if (conversation.isArchived) Icons.Default.Unarchive
                        else Icons.Default.Archive,
                        contentDescription = null,
                    )
                },
                enabled = menuEnabled,
                onClick = {
                    showMenu = false
                    // §15: archiving is reversible and never deletes; the row simply moves to the
                    // drawer's 归档 section.
                    viewModel.setConversationArchived(
                        conversation.id, !conversation.isArchived,
                    )
                },
            )
            AgoraDropdownMenuItem(
                text = {
                    Text(stringResource(R.string.generate_title))
                },
                leadingIcon = {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                    )
                },
                enabled = menuEnabled,
                onClick = {
                    showMenu = false
                    viewModel.generateTitle(conversation.id)
                }
            )
            AgoraDropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                leadingIcon = {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                    )
                },
                enabled = menuEnabled,
                onClick = {
                    showMenu = false
                    onRequestRename(
                        conversation.id,
                        conversation.title,
                    )
                }
            )
            AgoraDropdownMenuItem(
                text = {
                    Text(
                        stringResource(R.string.delete),
                        color = if (deleteEnabled) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.error.copy(
                                alpha = 0.5f,
                            )
                        },
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = if (deleteEnabled) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.error.copy(
                                alpha = 0.5f,
                            )
                        },
                    )
                },
                enabled = deleteEnabled,
                onClick = {
                    showMenu = false
                    onRequestDelete(conversation.id)
                }
            )
        }
    }
}
