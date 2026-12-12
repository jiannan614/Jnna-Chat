package uk.jnna.chat.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.tunnel.TunnelState
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.AgoraDialog

/**
 * 46: the tunnel section of 网络与代理.
 *
 * The six-way compatibility test is no longer part of the page — a user should never have to choose a
 * uTLS fingerprint to get online. The test itself still exists, because support needs it to prove
 * where a handshake dies, but it now lives behind the diagnostics row: one sheet, two actions, and the
 * results only ever appear inside the redacted diagnostics text.
 */
@Composable
internal fun TunnelEngineSection(
    state: TunnelState,
    probeResult: String?,
    probeFailed: Boolean,
    probing: Boolean,
    autoStart: Boolean,
    onAutoStartChange: (Boolean) -> Unit,
    onProbe: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onImport: () -> Unit,
    onDisable: () -> Unit,
    onRestore: () -> Unit,
    canRestore: Boolean,
) {
    SettingsGroup(
        title = stringResource(R.string.tunnel_engine_title),
        items = listOf(
            {
                TunnelEngineStatusRow(
                    state = state,
                    onDisable = onDisable,
                    onRestore = onRestore,
                    canRestore = canRestore,
                )
            },
            {
                // 48: the tunnel is what needs an action at startup, so this switch is about the
                // engine. The user's own proxy keeps its own switch and stays as it was left.
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.proxy_auto_start_title)) },
                    supportingContent = { Text(stringResource(R.string.proxy_auto_start_sub)) },
                    trailingContent = { Switch(checked = autoStart, onCheckedChange = onAutoStartChange) },
                )
            },
            {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.tunnel_probe_title)) },
                    supportingContent = {
                        Text(
                            text = probeResult ?: stringResource(R.string.tunnel_probe_summary),
                            color = if (probeFailed) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                    trailingContent = {
                        TextButton(
                            enabled = state is TunnelState.Running && !probing,
                            onClick = onProbe,
                        ) {
                            Text(
                                stringResource(
                                    if (probing) R.string.tunnel_probe_running else R.string.tunnel_probe_action,
                                ),
                            )
                        }
                    },
                )
            },
            {
                SettingsItem(
                    modifier = Modifier.iosClickable(onClick = onOpenDiagnostics),
                    headlineContent = { Text(stringResource(R.string.tunnel_diag_title)) },
                    supportingContent = { Text(stringResource(R.string.tunnel_diag_summary)) },
                )
            },
            {
                SettingsItem(
                    modifier = Modifier.iosClickable(onClick = onImport),
                    headlineContent = { Text(stringResource(R.string.tunnel_import_title)) },
                    supportingContent = { Text(stringResource(R.string.tunnel_import_summary)) },
                )
            },
        ),
    )
}

/**
 * One node as its own card in the lazy list: the row shows only its name and protocol, and the
 * address, the transport and the actions live in the expanded state. A list of endpoints is exactly
 * the thing that should not be readable over someone's shoulder.
 */
@Composable
internal fun TunnelNodeCard(
    node: TunnelNode,
    active: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    SettingsCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsItem(
                modifier = Modifier.iosClickable(onClick = onToggleExpanded),
                headlineContent = { Text(node.name) },
                supportingContent = {
                    Text(
                        text = if (active) {
                            node.type.name + " · " + stringResource(R.string.tunnel_node_active)
                        } else {
                            node.type.name
                        },
                    )
                },
            )
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TunnelNodeDetails(node = node)
                    TunnelNodeActions(
                        active = active,
                        onEnable = onEnable,
                        onDisable = onDisable,
                        onCopy = onCopy,
                        onShare = onShare,
                        onDelete = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TunnelEmptyCard(onImport: () -> Unit) {
    SettingsCard {
        SettingsItem(
            modifier = Modifier.iosClickable(onClick = onImport),
            headlineContent = {
                Text(
                    stringResource(R.string.tunnel_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
    }
}

@Composable
internal fun TunnelClearCard(onClear: () -> Unit) {
    SettingsCard {
        SettingsItem(
            modifier = Modifier.iosClickable(onClick = onClear),
            headlineContent = {
                Text(stringResource(R.string.tunnel_clear), color = MaterialTheme.colorScheme.error)
            },
        )
    }
}

/**
 * The diagnostics sheet.
 *
 * Copying is the everyday action; the compatibility self-test sits behind it because it restarts the
 * tunnel six times and only support ever needs it. The sheet never prints a fingerprint or a packet
 * encoding — the results go into the diagnostics text, where they belong.
 */
@Composable
internal fun DiagnosticsSheet(
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onSelfTest: () -> Unit,
    selfTestRunning: Boolean,
    selfTestTried: Int,
    selfTestTotal: Int,
) {
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tunnel_diag_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.tunnel_diag_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = onCopy) {
                    Text(stringResource(R.string.copy))
                }
                TextButton(
                    enabled = !selfTestRunning && selfTestTried < selfTestTotal,
                    onClick = onSelfTest,
                ) {
                    Text(
                        if (selfTestRunning) {
                            stringResource(R.string.tunnel_compat_running)
                        } else {
                            stringResource(R.string.tunnel_compat_action)
                        },
                    )
                }
                if (selfTestTried > 0) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$selfTestTried / $selfTestTotal",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
