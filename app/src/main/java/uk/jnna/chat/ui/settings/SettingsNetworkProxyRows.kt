package uk.jnna.chat.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.TunnelConfigBuilder
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.tunnel.TunnelFailure
import uk.jnna.chat.tunnel.TunnelProbe
import uk.jnna.chat.tunnel.TunnelState
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.AgoraDialog

/**
 * 46: rows shared by the three sections of 网络与代理 — the engine status line, the node details and
 * actions that only show when a node is expanded, and the two dialogs the page opens.
 */

internal enum class ProxyAuthField { USERNAME, PASSWORD }

internal fun isLoopbackHost(host: String): Boolean {
    val text = host.trim().lowercase()
    return text.isEmpty() || text == "127.0.0.1" || text == "localhost" || text == "::1"
}

/** 48: the two shortcuts are pre-fills for an editable field, not the only allowed answers. */
internal const val LOOPBACK_HOST = "127.0.0.1"

/** A typical address of a machine on the same network — the starting point for the 局域网 shortcut. */
internal const val LAN_HOST_EXAMPLE = "192.168.1.2"

/** True when the typed address is a private LAN address, so the shortcut can show as chosen. */
internal fun isLanHost(host: String): Boolean {
    val text = host.trim()
    if (text.isEmpty() || isLoopbackHost(text)) return false
    val octets = text.split('.')
    if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
        val first = octets[0].toInt()
        val second = octets[1].toInt()
        return first == 10 || (first == 192 && second == 168) || (first == 172 && second in 16..31)
    }
    // A LAN device name works too: nas.local, printer.home.
    return text.endsWith(".local", ignoreCase = true) || !text.contains('.')
}

/** T-E6: one row that says what the engine is doing, and the one action that changes it. */
@Composable
internal fun TunnelEngineStatusRow(
    state: TunnelState,
    onDisable: () -> Unit,
    onRestore: () -> Unit,
    canRestore: Boolean,
) {
    val (summary, action) = when (state) {
        TunnelState.Off -> stringResource(R.string.tunnel_engine_status_off) to
            if (canRestore) stringResource(R.string.tunnel_engine_restore) else null
        TunnelState.Starting -> stringResource(R.string.tunnel_engine_status_starting) to null
        is TunnelState.Running -> stringResource(
            R.string.tunnel_engine_status_running,
            state.nodeName,
            state.port,
        ) to stringResource(R.string.tunnel_engine_disable)
        is TunnelState.Failed -> stringResource(
            if (state.reason == TunnelFailure.UNSUPPORTED_ABI) {
                R.string.tunnel_engine_unsupported
            } else {
                R.string.tunnel_engine_status_failed
            },
            *(if (state.reason == TunnelFailure.UNSUPPORTED_ABI) emptyArray() else arrayOf(state.reason)),
        ) to null
    }
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.tunnel_engine_title)) },
        supportingContent = { Text(summary) },
        trailingContent = {
            when {
                state is TunnelState.Running -> TextButton(onClick = onDisable) { Text(action!!) }
                action != null -> TextButton(onClick = onRestore) { Text(action) }
                else -> Unit
            }
        },
    )
}

@Composable
internal fun ProxyValueRow(title: String, value: String, onClick: () -> Unit) {
    SettingsItem(
        modifier = Modifier.iosClickable(onClick = onClick),
        headlineContent = { Text(title) },
        supportingContent = { Text(value, maxLines = 2) },
    )
}

/** Everything about the node that is not its name: the endpoint, the handshake, the transport. */
@Composable
internal fun TunnelNodeDetails(node: TunnelNode) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 4.dp),
    ) {
        DetailLine(label = stringResource(R.string.tunnel_detail_endpoint), value = "${node.host}:${node.port}")
        if (node.security.isNotEmpty()) {
            DetailLine(label = stringResource(R.string.tunnel_detail_security), value = node.security)
        }
        if (node.sni.isNotEmpty()) {
            DetailLine(label = stringResource(R.string.tunnel_detail_sni), value = node.sni)
        }
        if (node.transport.isNotEmpty()) {
            DetailLine(label = stringResource(R.string.tunnel_detail_transport), value = node.transport)
        }
        if (node.method.isNotEmpty()) {
            DetailLine(label = stringResource(R.string.tunnel_detail_method), value = node.method)
        }
        if (!TunnelConfigBuilder.carriesTransport(node.transport)) {
            WarningLine(stringResource(R.string.tunnel_unsupported_transport, node.transport))
        }
        if (node.unparsableFields.isNotEmpty()) {
            WarningLine(
                stringResource(R.string.tunnel_unparsable, node.unparsableFields.joinToString(", ")),
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun WarningLine(text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Icon(
            Icons.Default.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
internal fun TunnelNodeActions(
    active: Boolean,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (active) {
                TextButton(onClick = onDisable) { Text(stringResource(R.string.tunnel_engine_disable)) }
            } else {
                TextButton(onClick = onEnable) { Text(stringResource(R.string.tunnel_engine_enable)) }
            }
            TextButton(onClick = onCopy) {
                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.tunnel_copy_uri))
            }
            TextButton(onClick = onShare) {
                Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.tunnel_share))
            }
            TextButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.tunnel_delete), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun ProxyFieldDialog(
    field: ProxyAuthField,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(field, initial) { mutableStateOf(initial) }
    val title = when (field) {
        ProxyAuthField.USERNAME -> R.string.proxy_username_title
        ProxyAuthField.PASSWORD -> R.string.proxy_password_title
    }
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title), fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) { Text(stringResource(R.string.provider_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_cancel)) }
        },
    )
}

@Composable
internal fun TunnelImportDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    var draft by remember { mutableStateOf("") }
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tunnel_import_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.tunnel_import_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 6,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onImport(draft) }) { Text(stringResource(R.string.tunnel_import_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_cancel)) }
        },
    )
}

internal fun describeProbe(context: Context, outcome: TunnelProbe.Outcome): String = when (outcome) {
    is TunnelProbe.Outcome.Reachable ->
        context.getString(R.string.tunnel_probe_ok, outcome.host, outcome.port, outcome.elapsedMs.toInt())
    is TunnelProbe.Outcome.SocksReply -> context.getString(R.string.tunnel_probe_fail, outcome.description)
    is TunnelProbe.Outcome.ListenerUnavailable ->
        context.getString(R.string.tunnel_probe_fail, outcome.reason)
}

internal fun copyText(context: Context, label: String, text: String, toastRes: Int) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, toastRes, Toast.LENGTH_SHORT).show()
}

internal fun copyUri(context: Context, uri: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("tunnel-uri", uri))
    Toast.makeText(context, R.string.tunnel_copied, Toast.LENGTH_SHORT).show()
}

internal fun shareUri(context: Context, uri: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, uri)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
}
