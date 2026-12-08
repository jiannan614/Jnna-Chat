package uk.jnna.chat.ui.chat

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import uk.jnna.chat.ui.motion.pressFeedback

/** How long a save verdict stays on screen before it folds away. */
private const val MEDIA_SAVE_VERDICT_VISIBLE_MS = 2_200L

private enum class MediaSaveVerdict {
    SUCCESS,
    FAILURE,
}

/**
 * The always-visible download control of the full-screen viewer.
 *
 * Saving used to live only behind a long press, so a picture the model had just generated was
 * effectively un-downloadable without discovering the gesture. This capsule sits in the same
 * overlay as the close button, fills with the theme colour and carries its own label, so it reads
 * as the primary action of the viewer.
 *
 * §18: the verdict is shown **here**, not only through [onMessage]. The viewer lives in its own
 * dialog window, and the app's single snackbar host belongs to the main window — a save that only
 * reports to the host looks like nothing happened at all.
 *
 * The long-press sheet is untouched: it still owns share and info, and a second way to save.
 */
@Composable
internal fun MediaSaveButton(
    url: String,
    isVideo: Boolean,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(url) { mutableStateOf(false) }
    var verdict by remember(url) { mutableStateOf<MediaSaveVerdict?>(null) }
    val savedMessage = stringResource(R.string.img_saved)
    val failedMessage = stringResource(R.string.img_save_failed)

    LaunchedEffect(verdict) {
        if (verdict == null) return@LaunchedEffect
        delay(MEDIA_SAVE_VERDICT_VISIBLE_MS)
        verdict = null
    }

    fun save() {
        if (saving) return
        saving = true
        verdict = null
        scope.launch {
            val ok = if (isVideo) {
                saveVideoToGallery(context, url)
            } else {
                saveImageToGallery(context, url)
            }
            saving = false
            verdict = if (ok) MediaSaveVerdict.SUCCESS else MediaSaveVerdict.FAILURE
            onMessage(if (ok) savedMessage else failedMessage)
        }
    }

    // Pre-Q gallery writes need WRITE_EXTERNAL_STORAGE; request it, then save.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            save()
        } else {
            verdict = MediaSaveVerdict.FAILURE
            onMessage(failedMessage)
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(
            visible = verdict != null,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            MediaSaveVerdictPill(success = verdict == MediaSaveVerdict.SUCCESS)
        }
        val pressSource = remember { MutableInteractionSource() }
        Surface(
            onClick = {
                if (saving) return@Surface
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    save()
                } else {
                    permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            interactionSource = pressSource,
            modifier = Modifier
                .size(48.dp)
                .shadow(8.dp, CircleShape)
                .pressFeedback(pressSource, scale = 0.92f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.img_action_save),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

/** The in-window verdict: a check or a warning on a themed pill, legible over any picture. */
@Composable
private fun MediaSaveVerdictPill(success: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (success) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        contentColor = if (success) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onErrorContainer
        },
        modifier = Modifier.shadow(8.dp, RoundedCornerShape(50)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (success) Icons.Default.Check else Icons.Default.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (success) R.string.img_saved else R.string.img_save_failed,
                ),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
