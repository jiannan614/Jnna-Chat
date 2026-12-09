package uk.jnna.chat.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.api.video.VideoGenerationClient
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.viewmodel.VideoSecondsSelection

/**
 * The one confirmation every video submission passes through (design decision), now with the clip length
 * (design decision).
 *
 * It says the two things that actually matter before money moves: a clip is billed on the user's own
 * key, and it can take minutes — so the card will not look frozen while the vendor renders. There is
 * no "don't ask again" box on purpose: a clip costs far more than a picture, and a remembered
 * "always allow" is how a surprise bill happens.
 *
 * The length row exists because the length is a pass-through by design: a capability with no input is
 * a capability nobody has. The chips are the four values most vendors document; the field takes any
 * integer, and a value outside the suggested range is still sent — the vendor's 4xx is the answer.
 */
@Composable
internal fun VideoSendConfirmDialog(
    modelId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var secondsText by remember { mutableStateOf(VideoSecondsSelection.currentText()) }
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.video_gen_confirm_title),
                style = ChatType.sheetTitle,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.video_gen_confirm_body,
                        ModelId.parse(modelId).modelName,
                    ),
                    style = ChatType.body,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.video_gen_seconds_title),
                    style = ChatType.body,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VideoGenerationClient.SUGGESTED_SECONDS.forEach { suggestion ->
                        FilterChip(
                            selected = secondsText == suggestion.toString(),
                            onClick = { secondsText = suggestion.toString() },
                            label = { Text(suggestion.toString()) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = secondsText,
                    onValueChange = { typed ->
                        // Integer shaping only: keep what is a number, drop everything else. No
                        // range refusal — an unusual length is the vendor's call, not ours.
                        val shaped = typed.filter(Char::isDigit).take(4)
                        secondsText = shaped
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.width(140.dp),
                    supportingText = {
                        Text(stringResource(R.string.video_gen_seconds_hint))
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    // A field emptied by the user keeps the previous choice rather than inventing one.
                    VideoSecondsSelection.parse(secondsText)?.let(VideoSecondsSelection::choose)
                    onConfirm()
                },
            ) {
                Text(stringResource(R.string.video_gen_confirm_generate))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
