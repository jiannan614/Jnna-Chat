package uk.jnna.chat.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.BypassRejection
import uk.jnna.chat.data.LocalProxyConfig
import uk.jnna.chat.data.LocalProxyKind
import uk.jnna.chat.data.LocalProxyTester
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy
import uk.jnna.chat.data.ProviderRoutingStore
import uk.jnna.chat.data.ProxyBypassModel
import uk.jnna.chat.data.StartupAutoEnableStore
import uk.jnna.chat.data.TunnelCompatCombo
import uk.jnna.chat.data.TunnelCompatStore
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelNodeStore
import uk.jnna.chat.data.TunnelParseResult
import uk.jnna.chat.data.TunnelSelectionStore
import uk.jnna.chat.data.TunnelUriParser
import uk.jnna.chat.tunnel.ComboOutcome
import uk.jnna.chat.tunnel.TunnelEngineProvider
import uk.jnna.chat.tunnel.TunnelProbe
import uk.jnna.chat.tunnel.TunnelState
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * 设置 → 网络与代理 (51: one page, three sections, no second screen).
 *
 * The order is the order a person meets the problem: the proxy they already run (plus the addresses
 * that must never touch it), the tunnel the app can start itself, then how each provider leaves the
 * device. 51 folded 供应商连接方式 back into this page — bouncing to a second screen to make a choice
 * that depends on the two sections above it was the wrong shape — so everything is set here, top to
 * bottom.
 *
 * The page uses the same scaffold, card surface, corner radius and row metrics as every other
 * settings page — nothing here invents a density of its own. The node list stays lazy: [nodes] can
 * grow to dozens of imported nodes, and each row expands in place so the address stays hidden until
 * someone asks for it.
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
    val autoEnableStore = remember(context) { StartupAutoEnableStore(context) }
    val startupAutoEnable by autoEnableStore.enabled.collectAsState(initial = true)

    val bypassState = remember(proxyBypass) { ProxyBypassModel.read(proxyBypass, "") }

    val store = remember(context) { TunnelNodeStore(context) }
    val nodes by store.nodes.collectAsState(initial = emptyList())
    val selection = remember(context) { TunnelSelectionStore(context) }
    val selectedKey by selection.selectedKey.collectAsState(initial = null)
    val compatStore = remember(context) { TunnelCompatStore(context) }
    var activeCompat by remember { mutableStateOf(compatStore.selected()) }
    val controller = remember(context) { TunnelEngineProvider.get(context) }
    var engineState by remember { mutableStateOf(controller.state) }
    var comboOutcomes by remember { mutableStateOf(controller.comboOutcomes()) }
    var selfTestRunning by remember { mutableStateOf(false) }
    var selfTestTried by remember { mutableStateOf(0) }
    val routingStore = remember(context) { ProviderRoutingStore(context) }
    val modes by routingStore.modes.collectAsState(initial = emptyMap())
    val customProviders by settings.customProviders.collectAsState()
    val providerBaseUrls by settings.providerBaseUrls.collectAsState()

    // 51: a tap is saved immediately; the row swaps to the new choice on the tap itself and the
    // override is dropped as soon as the store echoes the same value back. Without this a DataStore
    // round trip reads as "the button did nothing".
    var pendingModes by remember { mutableStateOf<Map<String, ProviderRoute>>(emptyMap()) }
    LaunchedEffect(modes) {
        pendingModes = pendingModes.filter { (key, route) -> modes[key] != route }
    }
    val effectiveModes = modes + pendingModes

    var disclaimerExpanded by remember { mutableStateOf(false) }
    var authExpanded by remember { mutableStateOf(false) }
    var domainDraft by remember { mutableStateOf("") }
    var domainRejection by remember { mutableStateOf<BypassRejection?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<String?>(null) }
    var probeFailed by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<LocalProxyTester.Result?>(null) }
    var editingAuth by remember { mutableStateOf<ProxyAuthField?>(null) }
    var expandedNodes by remember { mutableStateOf(setOf<String>()) }

    val enableNode: (TunnelNode) -> Unit = { node ->
        scope.launch(Dispatchers.IO) {
            val result = controller.enable(node, emptyList(), activeCompat, bypassState.customDomains)
            engineState = result
            if (result is TunnelState.Running) selection.select(node.dedupeKey) else selection.clear()
        }
    }
    val disableTunnel: () -> Unit = {
        scope.launch(Dispatchers.IO) {
            controller.disable()
            engineState = controller.state
            selection.clear()
        }
    }
    val customRefs = customProviders.map { it.name to it.providerId }
    // 52: rows are the providers that exist, keyed exactly as the request path keys them. Recomputed
    // when the provider list or its endpoints change, since both feed the identity map.
    val routingRowsForPage = remember(customRefs, providerBaseUrls) {
        routingRows(ProviderRoutingPolicy.identityEntries(), providerBaseUrls)
    }
    val localProxyConfig = remember(proxyType, proxyHost, proxyPort) {
        LocalProxyConfig(
            kind = if (proxyType.equals("http", true)) LocalProxyKind.HTTP else LocalProxyKind.SOCKS5,
            host = proxyHost.trim(),
            port = proxyPort.toIntOrNull() ?: 0,
        )
    }

    CollapsingSettingsLazyScaffold(
        title = stringResource(R.string.settings_network_proxy),
        onBack = onBack,
        contentHorizontalPadding = 24.dp,
    ) {
        // ── 说明 ────────────────────────────────────────────────────────────────────────────────
        item {
            DisclaimerBlock(
                expanded = disclaimerExpanded,
                onToggle = { disclaimerExpanded = !disclaimerExpanded },
            )
        }

        // ── ① 本地代理 ──────────────────────────────────────────────────────────────────────────
        item { SectionGap() }
        item { SectionHeader(stringResource(R.string.proxy_section_title)) }
        item {
            LocalProxySection(
                enabled = proxyEnabled,
                onEnabledChange = { settings.setProxyEnabled(it) },
                type = proxyType,
                onTypeChange = { settings.setProxyType(it) },
                host = proxyHost,
                onHostChange = { settings.setProxyHost(it) },
                port = proxyPort,
                onPortChange = { settings.setProxyPort(it) },
                username = proxyUsername,
                password = proxyPassword,
                authExpanded = authExpanded,
                onAuthToggle = { authExpanded = !authExpanded },
                onEditAuth = { editingAuth = it },
                testing = testing,
                testResult = testResult,
                onTest = {
                    testing = true
                    testResult = null
                    scope.launch(Dispatchers.IO) {
                        val config = LocalProxyConfig(
                            kind = if (proxyType.equals("socks", true)) {
                                LocalProxyKind.SOCKS5
                            } else {
                                LocalProxyKind.HTTP
                            },
                            host = proxyHost.trim(),
                            port = proxyPort.toIntOrNull() ?: 0,
                            username = proxyUsername,
                            password = proxyPassword,
                        )
                        val outcome = LocalProxyTester.test(config)
                        testing = false
                        testResult = outcome
                    }
                },
            )
        }

        // ── 仍在「本地代理」分区里：哪些地址不走它 ────────────────────────────────────────────────
        item { Spacer(modifier = Modifier.height(8.dp)) }
        item {
            BypassSection(
                state = bypassState,
                onToggle = { preset ->
                    settings.setProxyBypass(
                        ProxyBypassModel.compose(ProxyBypassModel.toggle(bypassState, preset)),
                    )
                },
            )
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
        item {
            CustomDomainSection(
                domains = bypassState.customDomains,
                draft = domainDraft,
                rejection = domainRejection,
                onDraftChange = {
                    domainDraft = it
                    domainRejection = null
                },
                onAdd = {
                    val result = ProxyBypassModel.add(domainDraft, bypassState.customDomains)
                    domainRejection = result.rejection
                    if (result.added) {
                        settings.setProxyBypass(
                            ProxyBypassModel.compose(bypassState.copy(customDomains = result.domains)),
                        )
                        domainDraft = ""
                    }
                },
                onRemove = { domain ->
                    settings.setProxyBypass(
                        ProxyBypassModel.compose(
                            bypassState.copy(
                                customDomains = ProxyBypassModel.remove(domain, bypassState.customDomains),
                            ),
                        ),
                    )
                },
            )
        }

        // ── ② 内置隧道引擎 ──────────────────────────────────────────────────────────────────────
        item { SectionGap() }
        item { SectionHeader(stringResource(R.string.tunnel_engine_title)) }
        item {
            TunnelEngineSection(
                state = engineState,
                probeResult = probeResult,
                probeFailed = probeFailed,
                probing = probing,
                autoStart = startupAutoEnable,
                onAutoStartChange = { value -> scope.launch { autoEnableStore.set(value) } },
                onProbe = {
                    probing = true
                    scope.launch(Dispatchers.IO) {
                        val outcome = controller.probe()
                        probeResult = outcome?.let { describeProbe(context, it) }
                        probeFailed = outcome !is TunnelProbe.Outcome.Reachable
                        probing = false
                    }
                },
                onOpenDiagnostics = { showDiagnostics = true },
                onImport = { showImport = true },
                onDisable = disableTunnel,
                onRestore = {
                    nodes.firstOrNull { it.dedupeKey == selectedKey }?.let(enableNode)
                },
                canRestore = selectedKey != null && nodes.any { it.dedupeKey == selectedKey },
            )
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
        items(nodes, key = { it.dedupeKey }) { node ->
            TunnelNodeCard(
                node = node,
                active = (engineState as? TunnelState.Running)?.nodeKey == node.dedupeKey,
                expanded = node.dedupeKey in expandedNodes,
                onToggleExpanded = {
                    expandedNodes = if (node.dedupeKey in expandedNodes) {
                        expandedNodes - node.dedupeKey
                    } else {
                        expandedNodes + node.dedupeKey
                    }
                },
                onEnable = { enableNode(node) },
                onDisable = disableTunnel,
                onCopy = { copyUri(context, node.raw) },
                onShare = { shareUri(context, node.raw) },
                onDelete = {
                    scope.launch {
                        store.remove(node.dedupeKey)
                        expandedNodes = expandedNodes - node.dedupeKey
                    }
                },
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        if (nodes.isEmpty()) {
            item { TunnelEmptyCard(onImport = { showImport = true }) }
        } else {
            item { Spacer(modifier = Modifier.height(8.dp)) }
            item {
                TunnelClearCard(
                    onClear = {
                        scope.launch {
                            store.clear()
                            expandedNodes = emptySet()
                        }
                    },
                )
            }
        }

        // ── ③ 供应商连接方式 ────────────────────────────────────────────────────────────────────
        item { SectionGap() }
        item {
            SectionHeader(
                title = stringResource(R.string.provider_routing_title),
                subtitle = stringResource(R.string.provider_routing_intro),
            )
        }
        item {
            ProviderRoutingSection(
                rows = routingRowsForPage,
                modes = effectiveModes,
                tunnelReady = engineState is TunnelState.Running,
                localProxyEnabled = proxyEnabled,
                localProxyUsable = localProxyConfig.isUsable,
                onSelect = { row, route ->
                    pendingModes = pendingModes + (row.key to route)
                    scope.launch { routingStore.setMode(row.key, route) }
                },
            )
        }
        item {
            Text(
                text = stringResource(R.string.tunnel_external_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }

    if (showDiagnostics) {
        DiagnosticsSheet(
            onDismiss = { showDiagnostics = false },
            onCopy = {
                copyText(
                    context = context,
                    label = "jnna-tunnel-diagnostics",
                    text = controller.diagnosticsText(),
                    toastRes = R.string.tunnel_diag_copied,
                )
            },
            onSelfTest = {
                val node = nodes.firstOrNull { it.dedupeKey == selectedKey } ?: nodes.firstOrNull()
                if (node != null) {
                    selfTestRunning = true
                    selfTestTried = 0
                    scope.launch(Dispatchers.IO) {
                        TunnelCompatCombo.matrix().forEach { combo ->
                            controller.selfTestCombo(
                                node = node,
                                combo = combo,
                                directDomains = bypassState.customDomains,
                            )
                            comboOutcomes = controller.comboOutcomes()
                            selfTestTried += 1
                        }
                        selfTestRunning = false
                        engineState = controller.state
                    }
                }
            },
            selfTestRunning = selfTestRunning,
            selfTestTried = selfTestTried,
            selfTestTotal = TunnelCompatCombo.matrix().size,
        )
    }

    editingAuth?.let { field ->
        ProxyFieldDialog(
            field = field,
            initial = if (field == ProxyAuthField.USERNAME) proxyUsername else proxyPassword,
            onDismiss = { editingAuth = null },
            onSave = { value ->
                if (field == ProxyAuthField.USERNAME) {
                    settings.setProxyUsername(value.trim())
                } else {
                    settings.setProxyPassword(value)
                }
                editingAuth = null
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
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.tunnel_import_done, added.size, failed),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}
