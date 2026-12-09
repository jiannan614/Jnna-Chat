package uk.jnna.chat.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelNodeStore
import uk.jnna.chat.data.TunnelParseResult
import uk.jnna.chat.data.TunnelRuleStore
import uk.jnna.chat.data.TunnelSelectionStore
import uk.jnna.chat.data.TunnelUriParser
import uk.jnna.chat.tunnel.TunnelEngineProvider
import uk.jnna.chat.tunnel.TunnelFailure
import uk.jnna.chat.tunnel.TunnelState
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * 设设置 → 网络与代理。
 *
 * Two sections, one page (design decision): the local proxy that applies to this app's own requests, and the
 * tunnel node list. Since the embedded engine landed, the node list is no longer "parse and hand off to an external
 * client" — a node can be switched on, and the built-in engine routes this app's requests through
 * it. Only this app's traffic is affected; there is no VpnService and no TUN device.
 *
 * The wording at the top is copied verbatim from the compliance document and must stay that way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsNetworkProxyPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = viewModel.settings
    val proxyEnabled by settings.proxyEnabled.collectAsState()
    val proxyType by settings.proxyType.collectAsState()
    val proxyHost by settings.proxyHost.collectAsState()
    val proxyPort by settings.proxyPort.collectAsState()
    val proxyUsername by settings.proxyUsername.collectAsState()
    val proxyPassword by settings.proxyPassword.collectAsState()
    val proxyBypass by settings.proxyBypass.collectAsState()

    val store = remember(context) { TunnelNodeStore(context) }
    val nodes by store.nodes.collectAsState(initial = emptyList())
    val ruleStore = remember(context) { TunnelRuleStore(context) }
    val selection = remember(context) { TunnelSelectionStore(context) }
    val selectedKey by selection.selectedKey.collectAsState(initial = null)
    val controller = remember(context) { TunnelEngineProvider.get(context) }
    var engineState by remember { mutableStateOf(controller.state) }

    var editing by remember { mutableStateOf<ProxyField?>(null) }
    var typeMenuExpanded by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var showRules by remember { mutableStateOf(false) }

    if (showRules) {
        SettingsTunnelRulesPage(onBack = { showRules = false })
        return
    }

    val enableNode: (TunnelNode) -> Unit = { node ->
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val rules = ruleStore.rulesNow()
            val result = controller.enable(node, rules)
            engineState = result
            if (result is TunnelState.Running) {
                selection.select(node.dedupeKey)
            } else {
                selection.clear()
            }
        }
    }
    val disableTunnel: () -> Unit = {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            controller.disable()
            engineState = controller.state
            selection.clear()
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_network_proxy),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            Text(
                text = stringResource(R.string.proxy_disclaimer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            SettingsGroup(
                title = stringResource(R.string.proxy_section_title),
                items = listOf(
                    {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.proxy_enable_title)) },
                            supportingContent = {
                                Text(
                                    if (proxyEnabled) {
                                        stringResource(R.string.proxy_enable_on)
                                    } else {
                                        stringResource(R.string.proxy_enable_off)
                                    },
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = proxyEnabled,
                                    onCheckedChange = { settings.setProxyEnabled(it) },
                                )
                            },
                        )
                    },
                    {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            SettingsItem(
                                modifier = Modifier.iosClickable { typeMenuExpanded = true },
                                headlineContent = { Text(stringResource(R.string.proxy_type_title)) },
                                supportingContent = { Text(proxyType.uppercase()) },
                            )
                            AgoraDropdownMenu(
                                expanded = typeMenuExpanded,
                                onDismissRequest = { typeMenuExpanded = false },
                            ) {
                                listOf("http", "socks").forEach { choice ->
                                    AgoraDropdownMenuItem(
                                        text = { Text(choice.uppercase()) },
                                        onClick = {
                                            settings.setProxyType(choice)
                                            typeMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    },
                    {
                        ProxyValueRow(
                            title = stringResource(R.string.proxy_host_title),
                            value = proxyHost,
                            onClick = { editing = ProxyField.HOST },
                        )
                    },
                    {
                        ProxyValueRow(
                            title = stringResource(R.string.proxy_port_title),
                            value = proxyPort,
                            onClick = { editing = ProxyField.PORT },
                        )
                    },
                    {
                        ProxyValueRow(
                            title = stringResource(R.string.proxy_username_title),
                            value = proxyUsername.ifEmpty { stringResource(R.string.proxy_not_set) },
                            onClick = { editing = ProxyField.USERNAME },
                        )
                    },
                    {
                        ProxyValueRow(
                            title = stringResource(R.string.proxy_password_title),
                            value = if (proxyPassword.isEmpty()) {
                                stringResource(R.string.proxy_not_set)
                            } else {
                                stringResource(R.string.proxy_password_set)
                            },
                            onClick = { editing = ProxyField.PASSWORD },
                        )
                    },
                    {
                        ProxyValueRow(
                            title = stringResource(R.string.proxy_bypass_title),
                            value = proxyBypass.replace('\n', ' ').ifEmpty {
                                stringResource(R.string.proxy_not_set)
                            },
                            onClick = { editing = ProxyField.BYPASS },
                        )
                    },
                ),
            )

            SettingsGroup(
                title = stringResource(R.string.tunnel_engine_title),
                items = buildList {
                    add {
                        TunnelEngineStatusRow(
                            state = engineState,
                            onDisable = disableTunnel,
                            onRestore = {
                                nodes.firstOrNull { it.dedupeKey == selectedKey }?.let(enableNode)
                            },
                            canRestore = selectedKey != null &&
                                nodes.any { it.dedupeKey == selectedKey },
                        )
                    }
                    add {
                        SettingsItem(
                            modifier = Modifier.iosClickable { showRules = true },
                            headlineContent = { Text(stringResource(R.string.tunnel_rules_title)) },
                            supportingContent = { Text(stringResource(R.string.tunnel_rules_summary)) },
                        )
                    }
                    add {
                        SettingsItem(
                            modifier = Modifier.iosClickable { showImport = true },
                            headlineContent = { Text(stringResource(R.string.tunnel_import_title)) },
                            supportingContent = { Text(stringResource(R.string.tunnel_import_summary)) },
                        )
                    }
                    nodes.forEach { node ->
                        add {
                            TunnelNodeRow(
                                node = node,
                                active = (engineState as? TunnelState.Running)?.nodeKey == node.dedupeKey,
                                onEnable = { enableNode(node) },
                                onDisable = disableTunnel,
                                onCopy = { copyUri(context, node.raw) },
                                onShare = { shareUri(context, node.raw) },
                                onDelete = { scope.launch { store.remove(node.dedupeKey) } },
                            )
                        }
                    }
                    if (nodes.isEmpty()) {
                        add {
                            SettingsItem(
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.tunnel_empty),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                            )
                        }
                    } else {
                        add {
                            SettingsItem(
                                modifier = Modifier.iosClickable { scope.launch { store.clear() } },
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.tunnel_clear),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                            )
                        }
                    }
                },
            )

            Text(
                text = stringResource(R.string.tunnel_external_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    editing?.let { field ->
        ProxyFieldDialog(
            field = field,
            initial = when (field) {
                ProxyField.HOST -> proxyHost
                ProxyField.PORT -> proxyPort
                ProxyField.USERNAME -> proxyUsername
                ProxyField.PASSWORD -> proxyPassword
                ProxyField.BYPASS -> proxyBypass
            },
            onDismiss = { editing = null },
            onSave = { value ->
                when (field) {
                    ProxyField.HOST -> settings.setProxyHost(value.trim())
                    ProxyField.PORT -> settings.setProxyPort(value.trim())
                    ProxyField.USERNAME -> settings.setProxyUsername(value.trim())
                    ProxyField.PASSWORD -> settings.setProxyPassword(value)
                    ProxyField.BYPASS -> settings.setProxyBypass(value)
                }
                editing = null
            },
        )
    }

    if (showImport) {
        TunnelImportDialog(
            onDismiss = { showImport = false },
            onImport = { text ->
                showImport = false
                val results = TunnelUriParser.parseAll(text)
                scope.launch {
                    val added = store.import(results)
                    val failed = results.count { it is TunnelParseResult.Failed }
                    Toast.makeText(
                        context,
                        context.getString(R.string.tunnel_import_done, added.size, failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}

private enum class ProxyField { HOST, PORT, USERNAME, PASSWORD, BYPASS }

/** Oone row that says what the engine is doing, and the one action that changes it. */
@Composable
private fun TunnelEngineStatusRow(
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
private fun ProxyValueRow(title: String, value: String, onClick: () -> Unit) {
    SettingsItem(
        modifier = Modifier.iosClickable(onClick = onClick),
        headlineContent = { Text(title) },
        supportingContent = {
            Text(value, maxLines = 2)
        },
    )
}

@Composable
private fun TunnelNodeRow(
    node: TunnelNode,
    active: Boolean,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val endpoint = "${node.host}:${node.port}"
    val details = buildList {
        add(endpoint)
        if (node.security.isNotEmpty()) add(node.security)
        if (node.sni.isNotEmpty()) add("SNI ${node.sni}")
        if (node.transport.isNotEmpty()) add(node.transport)
        if (node.method.isNotEmpty()) add(node.method)
    }.joinToString(" · ")
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = node.type.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = details,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (node.unparsableFields.isNotEmpty()) {
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        R.string.tunnel_unparsable,
                        node.unparsableFields.joinToString(", "),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (active) {
                TextButton(onClick = onDisable) {
                    Text(stringResource(R.string.tunnel_engine_disable))
                }
            } else {
                TextButton(onClick = onEnable) {
                    Text(stringResource(R.string.tunnel_engine_enable))
                }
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
                Text(
                    stringResource(R.string.tunnel_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ProxyFieldDialog(
    field: ProxyField,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(field, initial) { mutableStateOf(initial) }
    val title = when (field) {
        ProxyField.HOST -> R.string.proxy_host_title
        ProxyField.PORT -> R.string.proxy_port_title
        ProxyField.USERNAME -> R.string.proxy_username_title
        ProxyField.PASSWORD -> R.string.proxy_password_title
        ProxyField.BYPASS -> R.string.proxy_bypass_title
    }
    val multiline = field == ProxyField.BYPASS
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title), fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = !multiline,
                minLines = if (multiline) 5 else 1,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (multiline) 160.dp else 56.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text(stringResource(R.string.provider_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

@Composable
private fun TunnelImportDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onImport(draft) }) {
                Text(stringResource(R.string.tunnel_import_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

private fun copyUri(context: Context, uri: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("tunnel-uri", uri))
    Toast.makeText(context, R.string.tunnel_copied, Toast.LENGTH_SHORT).show()
}

private fun shareUri(context: Context, uri: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, uri)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, null))
    }
}
