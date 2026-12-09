package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface

/**
 * Attachment launchers live with the composer (they need its camera targets and import pipeline),
 * while the drawer is rendered by the chat screen. This bridge is the seam between the two: the
 * composer publishes its current launchers, the drawer invokes them.
 */
internal class ComposerAttachmentActions {
    var onCamera: (() -> Unit)? = null
    var onPhotos: (() -> Unit)? = null
    var onVideos: (() -> Unit)? = null
    var onFiles: (() -> Unit)? = null
}

/** Top corners only: the drawer grows out of the bottom edge of the screen, like a keyboard. */
private val DrawerShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

private val DrawerRowHeight = 44.dp
private val DrawerTileShape = RoundedCornerShape(18.dp)
private val DrawerCellShape = RoundedCornerShape(14.dp)
private val DrawerTileSize = 56.dp

/** One gap for every axis: rows, columns and sections all breathe at the same rhythm. */
private val DrawerGap = 8.dp
private val DrawerSectionGap = 10.dp

/** Equal insets on every edge, so the panel never reads as top-heavy. */
private val DrawerInset = 14.dp

/** The two-column action grid: two cells per row, a lone cell spanning the full row. */
private class DrawerCell(
    val icon: ImageVector,
    val labelRes: Int,
    val supporting: String? = null,
    val enabled: Boolean = true,
    val switch: Boolean = false,
    val checked: Boolean = false,
    val onClick: () -> Unit = {},
    val onToggle: ((Boolean) -> Unit)? = null,
)

/**
 * The "+" trigger. It turns into a close glyph while the drawer is open, which doubles as the
 * affordance for "press again to close".
 */
@Composable
internal fun ComposerPlusButton(
    expanded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "plusRotation",
    )
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(32.dp),
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = stringResource(R.string.more),
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { rotationZ = rotation },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Full-width function drawer under the composer — the WeChat input-method panel, not a floating
 * menu. One page, three bands: attachments, a hairline, then a two-column grid of everything the
 * one-line control row cannot hold. The context breakdown is not here any more: it is a dialog
 * opened from the composer ring, because a token table needed more room than the panel had and
 * pushed the actions into a second page.
 */
@Composable
internal fun ComposerFunctionDrawer(
    actions: ComposerAttachmentActions,
    attachEnabled: Boolean,
    canCompact: Boolean,
    isCompacting: Boolean,
    onCompactClick: () -> Unit,
    onAdvancedClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    showLowContextMode: Boolean = false,
    lowContextModeEnabled: Boolean = false,
    onLowContextModeToggle: (Boolean) -> Unit = {},
    codeExecutionVisible: Boolean = false,
    codeExecutionEnabled: Boolean = false,
    onCodeExecutionToggle: (Boolean) -> Unit = {},
    serviceTierVisible: Boolean = false,
    serviceTierLabel: String = "",
    onServiceTierClick: () -> Unit = {},
    showShell: Boolean = false,
    shellEnabled: Boolean = false,
    onShellToggle: (Boolean) -> Unit = {},
    /** True only when at least one image model is enabled, so the feature is invisible otherwise. */
    imageGenerationVisible: Boolean = false,
    imageGenerationModelLabel: String = "",
    onImageGenerationClick: () -> Unit = {},
    /** True only when at least one video model is enabled (design decision: the video config slot). */
    videoGenerationVisible: Boolean = false,
    videoGenerationModelLabel: String = "",
    onVideoGenerationClick: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(
                shape = DrawerShape,
                weight = GlassWeight.PANEL,
                tint = MaterialTheme.colorScheme.primary,
            )
            .padding(DrawerInset),
        verticalArrangement = Arrangement.spacedBy(DrawerSectionGap),
    ) {
        // Grabber: small, centred, and the second way to close the drawer besides the plus.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DrawerGap),
        ) {
            DrawerAttachmentTile(Icons.Default.PhotoCamera, R.string.camera, attachEnabled, actions.onCamera)
            DrawerAttachmentTile(Icons.Default.Image, R.string.photos, attachEnabled, actions.onPhotos)
            DrawerAttachmentTile(Icons.Default.Videocam, R.string.videos, attachEnabled, actions.onVideos)
            DrawerAttachmentTile(Icons.Default.AttachFile, R.string.files, attachEnabled, actions.onFiles)
        }

        // A hairline keeps the attachment band and the action grid readable as two sections without
        // spending a whole row of vertical space on a label.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        )

        val cells = buildList {
            add(
                DrawerCell(
                    icon = Icons.Default.Compress,
                    labelRes = R.string.context_compact,
                    enabled = canCompact && !isCompacting,
                    onClick = onCompactClick,
                ),
            )
            add(
                DrawerCell(
                    icon = Icons.Default.Tune,
                    labelRes = R.string.advanced_settings,
                    onClick = onAdvancedClick,
                ),
            )
            if (showLowContextMode) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Memory,
                        labelRes = R.string.low_context_mode,
                        switch = true,
                        checked = lowContextModeEnabled,
                        onToggle = onLowContextModeToggle,
                    ),
                )
            }
            if (codeExecutionVisible) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Terminal,
                        labelRes = R.string.code_execution,
                        switch = true,
                        checked = codeExecutionEnabled,
                        onToggle = onCodeExecutionToggle,
                    ),
                )
            }
            if (serviceTierVisible) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Speed,
                        labelRes = R.string.openai_service_tier_title,
                        supporting = serviceTierLabel,
                        onClick = onServiceTierClick,
                    ),
                )
            }
            if (showShell) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Terminal,
                        labelRes = R.string.shell_title,
                        switch = true,
                        checked = shellEnabled,
                        onToggle = onShellToggle,
                    ),
                )
            }
            if (imageGenerationVisible) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Image,
                        labelRes = R.string.image_gen_drawer_entry,
                        supporting = imageGenerationModelLabel.takeIf(String::isNotBlank),
                        onClick = onImageGenerationClick,
                    ),
                )
            }
            if (videoGenerationVisible) {
                add(
                    DrawerCell(
                        icon = Icons.Default.Videocam,
                        labelRes = R.string.video_gen_drawer_entry,
                        supporting = videoGenerationModelLabel.takeIf(String::isNotBlank),
                        onClick = onVideoGenerationClick,
                    ),
                )
            }
        }
        DrawerActionGrid(cells)
    }
}

@Composable
private fun DrawerActionGrid(cells: List<DrawerCell>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DrawerGap),
    ) {
        cells.chunked(2).forEach { rowCells ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DrawerGap),
            ) {
                // An odd cell takes the whole row instead of leaving a visible hole on one side.
                val weight = if (rowCells.size == 1) 2f else 1f
                rowCells.forEach { cell ->
                    DrawerCellView(cell, Modifier.weight(weight))
                }
            }
        }
    }
}

@Composable
private fun DrawerCellView(cell: DrawerCell, modifier: Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = DrawerRowHeight)
            .clip(DrawerCellShape)
            .clickable(enabled = cell.enabled) {
                if (cell.switch) cell.onToggle?.invoke(!cell.checked) else cell.onClick()
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            cell.icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (cell.enabled) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(cell.labelRes),
                style = MaterialTheme.typography.bodySmall,
                color = if (cell.enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!cell.supporting.isNullOrBlank()) {
                Text(
                    text = cell.supporting,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (cell.switch) {
            Spacer(Modifier.width(6.dp))
            Switch(
                checked = cell.checked,
                onCheckedChange = cell.onToggle,
                enabled = cell.enabled,
                modifier = Modifier.scale(0.62f),
            )
        }
    }
}

@Composable
private fun RowScope.DrawerAttachmentTile(
    icon: ImageVector,
    labelRes: Int,
    enabled: Boolean,
    onClick: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(DrawerTileShape)
            .clickable(enabled = enabled && onClick != null) { onClick?.invoke() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(DrawerTileSize)
                .clip(DrawerTileShape)
                .background(
                    MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.07f else 0.035f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            )
        }
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
