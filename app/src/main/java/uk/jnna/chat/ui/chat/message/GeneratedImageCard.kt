package uk.jnna.chat.ui.chat.message

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.model.MessageSegment
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.model.ToolImageAttachment
import uk.jnna.chat.ui.chat.rememberMediaLoadingVisible
import uk.jnna.chat.viewmodel.ImageBridgeHolder
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassOutlineColor
import uk.jnna.chat.ui.theme.glassSurface
import java.util.Locale

/**
 * Actions the §10 bridge owns for an image job. Null everywhere else, which is exactly what keeps
 * the confirm / ignore / cancel buttons out of the direct image-model path.
 *
 * It travels as a composition local so no message host has to thread three callbacks through its
 * already size-capped parameter list.
 */
internal class GeneratedImageJobActions(
    val onConfirm: (jobId: String) -> Unit,
    val onIgnore: (jobId: String) -> Unit,
    val onCancel: (jobId: String) -> Unit,
)

internal val LocalGeneratedImageJobActions = staticCompositionLocalOf<GeneratedImageJobActions?> { null }

/**
 * Job actions for the bridge path, or null when no dispatcher is installed.
 *
 * Null matters: a direct image-model Run has its own Stop button, so its running card must not
 * show a second, dead [取消].
 */
internal fun imageJobActionsOrNull(): GeneratedImageJobActions? =
    ImageBridgeHolder.dispatcher?.let { dispatcher ->
        GeneratedImageJobActions(
            onConfirm = dispatcher::confirm,
            onIgnore = dispatcher::ignore,
            onCancel = dispatcher::cancel,
        )
    }

/**
 * The card for one `type = "image"` segment — the whole of §11.3's five states in one place.
 *
 * It lives in its own file because every message host is at or near the source-size cap, and
 * because the five states share one frame: the placeholder, the confirmation prompt and the
 * failure state all paint the same pane, so splitting them would let the frames drift apart.
 *
 * Theme rules this file must keep (§11.2):
 * - a loaded image is opaque, so it gets no material at all — only a rounded frame;
 * - the pane states never sample a liquid-glass wallpaper slice (`backdrop` / `refract` stay
 *   false): the card scrolls with the list, and per-frame slice alignment eats scroll frames;
 * - every pane state carries a hairline from [glassOutlineColor], otherwise an AMOLED background
 *   swallows a surfaceVariant pane whole;
 * - the running animation is [GeneratedImagePendingDots], which already honours the motion policy;
 * - all text goes through [MaterialTheme.typography] so a custom font keeps its proportions.
 *
 * @param imagePaths every image path of the message, so the fullscreen viewer can page.
 * @param imageIndex this segment's position inside [imagePaths].
 * @param onConfirm / [onIgnore] / [onCancel] are null when the caller owns no job (direct path);
 *   the bridge path (§10) passes them and the buttons appear.
 */
@Composable
internal fun GeneratedImageCard(
    segment: MessageSegment,
    imagePaths: List<String>,
    imageIndex: Int,
    onMediaClick: (List<String>, Int) -> Unit,
    onConfirm: ((String) -> Unit)? = null,
    onIgnore: ((String) -> Unit)? = null,
    onCancel: ((String) -> Unit)? = null,
    runActive: Boolean = true,
    recoveryPath: String? = null,
) {
    val jobId = segment.toolCallId.orEmpty()
    val attachment = segment.toolImages.firstOrNull()
    // A row that still says RUNNING after its run ended can never produce a picture: the spinner
    // would stay for the rest of the session. The durable message-level image list is the
    // fallback, so a segment that lost its attachment still shows the file that was written.
    val path = attachment?.path ?: recoveryPath
    when {
        segment.toolState == ToolExecutionStates.CALLING && onConfirm != null -> {
            GeneratedImageConfirmPane(
                prompt = segment.content,
                onConfirm = { onConfirm(jobId) },
                onIgnore = onIgnore?.let { ignore -> { ignore(jobId) } },
            )
        }
        segment.toolState == ToolExecutionStates.RUNNING && runActive -> {
            GeneratedImageRunningPane(
                // Null when the row has no heartbeat: a bridged job writes its state once, and a
                // frozen "0s" would look like a stalled clock.
                elapsedMs = segment.toolProgress?.toLongOrNull(),
                onCancel = onCancel?.let { cancel -> { cancel(jobId) } },
            )
        }
        path != null -> {
            GeneratedImageResultPane(
                path = path,
                aspectRatio = generatedImageAspectRatio(attachment?.width, attachment?.height),
                imagePaths = imagePaths,
                imageIndex = imageIndex,
                onMediaClick = onMediaClick,
                // §16: the success line stays on the card, so a picture is never a bare bitmap
                // with no record of which model drew it or how long it took.
                successLine = generatedImageSuccessLine(segment, attachment),
            )
        }
        else -> GeneratedImageFailedPane(
            stopped = segment.toolState == ToolExecutionStates.STOPPED,
            detail = segment.toolResultText,
        )
    }
}

/** Square unless the provider reported a real size, so a square job never changes frame. */
private fun generatedImageAspectRatio(width: Int?, height: Int?): Float =
    if (width != null && height != null && width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        1f
    }

/** Elapsed time as the provider reported it: no percentage, no estimate. */
private fun formatElapsedMs(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes > 0L) {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    } else {
        String.format(Locale.US, "%ds", seconds)
    }
}

/**
 * The persistent "已生成 · 模型 · 尺寸 · 耗时" line, or null when the row carries none of it.
 *
 * Every part is read from the settled segment, so an old row without model or duration simply
 * shows less instead of inventing a value.
 */
@Composable
private fun generatedImageSuccessLine(
    segment: MessageSegment,
    attachment: ToolImageAttachment?,
): String? {
    val model = segment.toolDisplayName?.takeIf(String::isNotBlank)
    val size = attachment?.let { att ->
        val width = att.width ?: 0
        val height = att.height ?: 0
        if (width > 0 && height > 0) "${width}×${height}" else null
    }
    val duration = segment.toolProgress?.toLongOrNull()?.let(::formatElapsedMs)
    val parts = listOfNotNull(model, size, duration)
    if (parts.isEmpty()) return null
    return stringResource(R.string.image_gen_done_info, parts.joinToString(" · "))
}

/** The shared pane frame: glass when enabled, solid when not, always with a hairline. */
@Composable
private fun Modifier.generatedImagePane(shape: RoundedCornerShape): Modifier =
    this
        .glassSurface(
            shape = shape,
            weight = GlassWeight.THIN,
            fallbackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        .border(1.dp, glassOutlineColor(), shape)

@Composable
private fun GeneratedImageRunningPane(
    elapsedMs: Long?,
    onCancel: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .generatedImagePane(shape),
        contentAlignment = Alignment.Center,
    ) {
        GeneratedImagePendingDots(
            animationKey = "generated-image:running",
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (elapsedMs == null) {
                    stringResource(R.string.image_gen_running)
                } else {
                    stringResource(
                        R.string.image_gen_running_elapsed,
                        formatElapsedMs(elapsedMs),
                    )
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onCancel != null) {
                TextButton(onClick = onCancel) {
                    Text(
                        text = stringResource(R.string.image_gen_cancel),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneratedImageConfirmPane(
    prompt: String,
    onConfirm: () -> Unit,
    onIgnore: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .generatedImagePane(shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.image_gen_confirm_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // The prompt is model-authored and unbounded: three lines, then an ellipsis. Long
        // translations must never push the buttons off the card (§11.2 pitfall 5).
        Text(
            text = prompt,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            if (onIgnore != null) {
                TextButton(onClick = onIgnore) {
                    Text(
                        text = stringResource(R.string.image_gen_confirm_ignore),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.image_gen_confirm_generate),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun GeneratedImageResultPane(
    path: String,
    aspectRatio: Float,
    imagePaths: List<String>,
    imageIndex: Int,
    onMediaClick: (List<String>, Int) -> Unit,
    successLine: String? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    // A failed decode must be retryable without leaving the card: the token re-runs the read.
    var reloadToken by remember(path) { mutableStateOf(0) }
    val load = rememberGeneratedImageLoad(path, reloadToken)
    // The indicator only appears once loading has actually taken a moment, so a picture that
    // decodes immediately never flashes a box in front of itself.
    val showLoading = rememberMediaLoadingVisible(
        path,
        load is GeneratedImageLoad.Loading,
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(shape),
            contentAlignment = Alignment.Center,
        ) {
            when (val state = load) {
                is GeneratedImageLoad.Loaded -> Image(
                    bitmap = state.image,
                    contentDescription = stringResource(R.string.image_gen_open_fullscreen),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onMediaClick(imagePaths, imageIndex.coerceAtLeast(0)) },
                )
                is GeneratedImageLoad.Failed -> GeneratedImageLoadFailed(
                    reason = state.reason,
                    onRetry = { reloadToken++ },
                )
                GeneratedImageLoad.Loading -> if (showLoading) {
                    GeneratedImagePendingDots(
                        animationKey = "generated-image:loading:$path",
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        // §16: a finished picture keeps its record — model, size, real duration — under the frame.
        if (successLine != null) {
            Text(
                text = successLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

@Composable
private fun GeneratedImageLoadFailed(
    reason: String,
    onRetry: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .generatedImagePane(shape)
            .clickable(onClick = onRetry),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Default.BrokenImage,
                contentDescription = stringResource(R.string.image_gen_load_failed),
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.image_gen_retry),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // The reason is what makes a missing picture diagnosable instead of a mystery.
            Text(
                text = reason,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GeneratedImageFailedPane(
    stopped: Boolean,
    detail: String?,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .generatedImagePane(shape)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Default.BrokenImage,
                contentDescription = stringResource(R.string.image_gen_failed),
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(
                    if (stopped) R.string.image_gen_stopped else R.string.image_gen_failed,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
