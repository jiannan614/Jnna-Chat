package uk.jnna.chat.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.ui.theme.ChatType

/**
 * The video-model picker behind the drawer's "Generate video" cell (design decision: the video config slot).
 *
 * It only ever lists models whose output is a video, so the cell can never hand a chat model to a
 * job endpoint. Picking a row selects that model for the conversation — the same contract as the
 * image cell: it stores nothing of its own, and video models are added in the ordinary model
 * manager.
 */
@Composable
internal fun VideoModelPickerDialog(
    videoModels: List<String>,
    selectedModel: String,
    modelAliases: Map<String, String>,
    customProviders: List<CustomProviderConfig>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.video_gen_picker_title),
                style = ChatType.sheetTitle,
            )
        },
        text = {
            if (videoModels.isEmpty()) {
                Text(
                    text = stringResource(R.string.video_gen_picker_empty),
                    style = ChatType.body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(videoModels, key = { it }) { model ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(model) }
                                .padding(vertical = 8.dp),
                        ) {
                            RadioButton(
                                selected = model == selectedModel,
                                onClick = { onSelect(model) },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = modelDisplayName(
                                    model,
                                    modelAliases,
                                    customProviders,
                                    true,
                                ),
                                style = ChatType.body,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
