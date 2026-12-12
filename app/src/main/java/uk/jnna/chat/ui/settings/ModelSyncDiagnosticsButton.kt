package uk.jnna.chat.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R

/**
 * "Copy diagnostics" action shown only after a model refresh failed.
 *
 * The text comes from the failure classifier and never contains an API key, so the user can paste it
 * into an issue or a message to the author without leaking a credential.
 */
@Composable
internal fun ModelSyncDiagnosticsButton(diagnostics: String) {
    val context = LocalContext.current
    IconButton(
        onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Jnna model refresh diagnostics", diagnostics)
            )
            Toast.makeText(context, R.string.models_sync_copied, Toast.LENGTH_SHORT).show()
        },
    ) {
        Icon(
            Icons.Default.ContentCopy,
            contentDescription = stringResource(R.string.models_sync_copy_diagnostics),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
    }
}
