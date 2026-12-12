package uk.jnna.chat.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.LocalProxyConfig
import uk.jnna.chat.data.LocalProxyKind
import uk.jnna.chat.data.OpenAiCompatiblePresets
import uk.jnna.chat.data.ProviderPresets
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy
import uk.jnna.chat.data.ProviderRoutingStore
import uk.jnna.chat.data.ProtocolProviderPresets
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.util.Constants
import uk.jnna.chat.viewmodel.ChatViewModel

/**
 * 供应商连接方式 (2026-12-11, §二/§三): one row per provider, one three-way choice per row.
 *
 * The choice is the single source of truth — 直连 / 走隧道 / 走本地代理 — and it is stored by provider
 * *identity*, so a custom provider keeps its choice when it is renamed or its endpoint changes, and
 * loses it only when the provider is deleted. Nothing here uses the routing engine's vocabulary: the
 * user sees a provider name, three words and a status.
 *
 * 48: this page no longer collects the proxy address. There is one set of proxy parameters and it
 * lives on 网络与代理 — two editable copies of the same address could only drift apart, and the request
 * path could only read one of them. What stays here is the choice and a read-only summary of the
 * endpoint the choice points at.
 */
private data class RoutingRow(val name: String, val key: String, val local: Boolean)

@Composable
fun SettingsProviderRoutingPage(
    viewModel: ChatViewModel,
    tunnelReady: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ProviderRoutingStore(context) }
    val modes by store.modes.collectAsState(initial = emptyMap())
    val hintSeen by store.hintSeen.collectAsState(initial = true)
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val providerBaseUrls by viewModel.settings.providerBaseUrls.collectAsState()
    val proxyEnabled by viewModel.settings.proxyEnabled.collectAsState()
    val proxyType by viewModel.settings.proxyType.collectAsState()
    val proxyHost by viewModel.settings.proxyHost.collectAsState()
    val proxyPort by viewModel.settings.proxyPort.collectAsState()
    var showHint by remember { mutableStateOf(false) }

    // The endpoint the third choice points at, read straight from the network page's settings: the
    // address the user typed there is the address that will be used, with no second copy to fall out
    // of step. "Usable" also requires the master switch, because a switched-off proxy is not an exit.
    val proxyConfig = remember(proxyType, proxyHost, proxyPort) {
        LocalProxyConfig(
            kind = if (proxyType.equals("http", true)) LocalProxyKind.HTTP else LocalProxyKind.SOCKS5,
            host = proxyHost.trim(),
            port = proxyPort.toIntOrNull() ?: 0,
        )
    }
    val proxyUsable = proxyEnabled && proxyConfig.isUsable

    LaunchedEffect(hintSeen) {
        if (!hintSeen) showHint = true
    }

    val presetNames = ProviderPresets.displayNames + ProtocolProviderPresets.displayNames
    val rows = buildList {
        add(
            RoutingRow(
                name = Constants.PROVIDER_DEEPSEEK,
                key = ProviderRoutingPolicy.presetKey(Constants.PROVIDER_DEEPSEEK),
                local = false,
            )
        )
        OpenAiCompatiblePresets.all.forEach { preset ->
            add(
                RoutingRow(
                    name = preset.displayName,
                    key = ProviderRoutingPolicy.presetKey(preset.displayName),
                    local = ProviderRoutingPolicy.isLocalBaseUrl(preset.baseUrl),
                )
            )
        }
        ProtocolProviderPresets.all.filter { it.available }.forEach { preset ->
            add(
                RoutingRow(
                    name = preset.displayName,
                    key = ProviderRoutingPolicy.presetKey(preset.displayName),
                    local = ProviderRoutingPolicy.isLocalBaseUrl(preset.baseUrl),
                )
            )
        }
        customProviders.filter { it.name !in presetNames }.forEach { config ->
            add(
                RoutingRow(
                    name = config.name,
                    key = ProviderRoutingPolicy.customKey(config.providerId),
                    local = ProviderRoutingPolicy.isLocalBaseUrl(providerBaseUrls[config.name]),
                )
            )
        }
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.provider_routing_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            Text(
                text = stringResource(R.string.provider_routing_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingsGroup(
                title = stringResource(R.string.provider_routing_group),
                items = rows.map { row ->
                    {
                        // What the request will actually do: the stored choice if there is one,
                        // otherwise the same default the request path uses.
                        val explicit = modes[row.key]
                        val mode = explicit ?: when {
                            tunnelReady -> ProviderRoute.TUNNEL
                            proxyUsable -> ProviderRoute.LOCAL_PROXY
                            else -> ProviderRoute.DIRECT
                        }
                        val status = routingStatusText(row, mode, tunnelReady, proxyUsable) +
                            if (explicit == null && !row.local) {
                                stringResource(R.string.provider_routing_default_mark)
                            } else {
                                ""
                            }
                        SettingsItem(
                            headlineContent = { Text(row.name, fontWeight = FontWeight.Medium) },
                            supportingContent = {
                                Column {
                                    Text(
                                        text = status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (routingStatusIsProblem(row, mode, tunnelReady, proxyUsable)) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    if (!row.local) {
                                        RouteSelector(
                                            selected = mode,
                                            onSelect = { next ->
                                                scope.launch { store.setMode(row.key, next) }
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                },
            )

            // The parameters themselves are set one page back; this row says where they are and
            // whether the choice currently has an endpoint to reach.
            SettingsGroup(
                title = stringResource(R.string.local_proxy_group),
                items = listOf {
                    SettingsItem(
                        modifier = Modifier.iosClickable(onClick = onBack),
                        headlineContent = { Text(stringResource(R.string.local_proxy_group)) },
                        supportingContent = {
                            Text(
                                text = if (proxyConfig.isUsable) {
                                    stringResource(
                                        R.string.provider_routing_local_proxy_endpoint,
                                        proxyConfig.host,
                                        proxyConfig.port,
                                        if (proxyEnabled) {
                                            stringResource(R.string.proxy_enable_on)
                                        } else {
                                            stringResource(R.string.proxy_enable_off)
                                        },
                                    )
                                } else {
                                    stringResource(R.string.provider_routing_local_proxy_missing)
                                },
                            )
                        },
                        trailingContent = {
                            TextButton(onClick = onBack) {
                                Text(stringResource(R.string.provider_routing_local_proxy_edit))
                            }
                        },
                    )
                },
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showHint) {
        AgoraDialog(
            onDismissRequest = {
                showHint = false
                scope.launch { store.markHintSeen() }
            },
            title = {
                Text(
                    text = stringResource(R.string.provider_routing_hint_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.provider_routing_hint_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showHint = false
                        scope.launch { store.markHintSeen() }
                    },
                ) {
                    Text(stringResource(R.string.provider_routing_hint_ok))
                }
            },
        )
    }
}

@Composable
private fun RouteSelector(selected: ProviderRoute, onSelect: (ProviderRoute) -> Unit) {
    val options = listOf(
        ProviderRoute.DIRECT to stringResource(R.string.provider_route_direct),
        ProviderRoute.TUNNEL to stringResource(R.string.provider_route_tunnel),
        ProviderRoute.LOCAL_PROXY to stringResource(R.string.provider_route_local_proxy),
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.padding(top = 4.dp)) {
        options.forEachIndexed { index, (route, label) ->
            SegmentedButton(
                selected = selected == route,
                onClick = { onSelect(route) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun routingStatusText(
    row: RoutingRow,
    mode: ProviderRoute,
    tunnelReady: Boolean,
    proxyUsable: Boolean,
): String = when {
    row.local -> stringResource(R.string.provider_routing_status_local)
    mode == ProviderRoute.TUNNEL && tunnelReady -> stringResource(R.string.provider_routing_status_tunnel)
    mode == ProviderRoute.TUNNEL -> stringResource(R.string.provider_routing_status_tunnel_down)
    mode == ProviderRoute.LOCAL_PROXY && proxyUsable ->
        stringResource(R.string.provider_routing_status_local_proxy)
    mode == ProviderRoute.LOCAL_PROXY -> stringResource(R.string.provider_routing_status_local_proxy_missing)
    else -> stringResource(R.string.provider_routing_status_direct)
}

private fun routingStatusIsProblem(
    row: RoutingRow,
    mode: ProviderRoute,
    tunnelReady: Boolean,
    proxyUsable: Boolean,
): Boolean = !row.local && when (mode) {
    ProviderRoute.TUNNEL -> !tunnelReady
    ProviderRoute.LOCAL_PROXY -> !proxyUsable
    ProviderRoute.DIRECT -> false
}
