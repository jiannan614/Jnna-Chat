package uk.jnna.chat.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.EgressBlock
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy

/**
 * 供应商连接方式 — the third section of 网络与代理 (51: it used to be its own page).
 *
 * One card per **running provider**, one three-way choice per card: 直连 / 隧道 / 本地代理. The rows
 * come from [ProviderRoutingPolicy.identityEntries] — the same runtime-name → key map the request path
 * reads — so the key a tap writes is by construction the key a request looks up.
 *
 * 52 fixed what made this section decorative: it used to draw one row per *preset*, keyed
 * `preset:<display name>`, while a provider created from that preset sends its requests under
 * `custom:custom-provider-<uuid>`. Selecting 隧道 wrote a choice nothing read, and the request went
 * out 直连 with the setting looking accepted. A row is now a provider that exists, not a catalogue
 * entry that might.
 *
 * A chosen exit that is not ready says so on the card, before a request is ever made.
 */
internal data class RoutingRow(val name: String, val key: String, val baseUrl: String?)

/**
 * One row per registered provider, in registration order (built-ins first, then custom providers).
 *
 * [baseUrls] is the per-provider endpoint the settings hold; it is only used to label a local endpoint
 * as always-direct, never to decide anything else.
 */
internal fun routingRows(
    identities: Map<String, String>,
    baseUrls: Map<String, String>,
): List<RoutingRow> = identities.map { (name, key) ->
    RoutingRow(name = name, key = key, baseUrl = baseUrls[name])
}

@Composable
internal fun ProviderRoutingSection(
    rows: List<RoutingRow>,
    modes: Map<String, ProviderRoute>,
    tunnelReady: Boolean,
    localProxyEnabled: Boolean,
    localProxyUsable: Boolean,
    onSelect: (RoutingRow, ProviderRoute) -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.provider_routing_group),
        items = if (rows.isEmpty()) {
            // A provider that does not exist has no traffic to route, so an empty list says so
            // instead of drawing catalogue rows whose keys nothing would ever read.
            listOf {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.provider_routing_empty)) },
                )
            }
        } else {
            rows.map { row ->
                {
                    val selected = modes[row.key] ?: ProviderRoute.DIRECT
                    // The rule lives on the policy, not here — the same call decides whether the
                    // request is allowed to leave, so a card can never say "fine" while it fails.
                    // The three flags are keys rather than inputs: they are what makes a switch flip
                    // on this page repaint the rows although the rule is read from the policy.
                    val block = remember(
                        row.key,
                        row.baseUrl,
                        tunnelReady,
                        localProxyEnabled,
                        localProxyUsable,
                    ) {
                        ProviderRoutingPolicy.blockOf(row.key, row.baseUrl)
                    }
                    RoutingRowItem(
                        row = row,
                        selected = selected,
                        block = block,
                        onSelect = { onSelect(row, it) },
                    )
                }
            }
        },
    )
}

@Composable
private fun RoutingRowItem(
    row: RoutingRow,
    selected: ProviderRoute,
    block: EgressBlock,
    onSelect: (ProviderRoute) -> Unit,
) {
    val problem = block != EgressBlock.NONE
    val statusColor by animateColorAsState(
        targetValue = if (problem) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "routing-status-color",
    )
    SettingsItem(
        // 51: name and status share one line and the selector sits right under it, so a row is two
        // compact lines instead of a card with a hole in the middle.
        headlineContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = row.name,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = statusText(row, selected, block),
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        supportingContent = {
            if (!ProviderRoutingPolicy.isLocalBaseUrl(row.baseUrl)) {
                RouteSelector(selected = selected, onSelect = onSelect)
            }
        },
    )
}

/**
 * Three equal thirds, full width, one line each — 本地代理 fits without wrapping, so the label is the
 * short word and the longer sentence stays in the status line.
 */
@Composable
private fun RouteSelector(selected: ProviderRoute, onSelect: (ProviderRoute) -> Unit) {
    val options = listOf(
        ProviderRoute.DIRECT to stringResource(R.string.provider_route_direct),
        ProviderRoute.TUNNEL to stringResource(R.string.provider_route_tunnel),
        ProviderRoute.LOCAL_PROXY to stringResource(R.string.provider_route_local_proxy),
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        options.forEachIndexed { index, (route, label) ->
            val isSelected = selected == route
            // The selection moves the moment it is tapped; the label colour crossfades so the change
            // reads as a state change rather than a hard swap.
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                label = "route-label-color",
            )
            SegmentedButton(
                selected = isSelected,
                onClick = { onSelect(route) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                modifier = Modifier.weight(1f),
                colors = SegmentedButtonDefaults.colors(
                    activeContentColor = contentColor,
                    inactiveContentColor = contentColor,
                ),
                icon = {},
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

@Composable
private fun statusText(row: RoutingRow, selected: ProviderRoute, block: EgressBlock): String = when {
    ProviderRoutingPolicy.isLocalBaseUrl(row.baseUrl) -> stringResource(R.string.provider_routing_status_local)
    block == EgressBlock.TUNNEL_NOT_RUNNING -> stringResource(R.string.provider_routing_status_tunnel_down)
    block == EgressBlock.LOCAL_PROXY_OFF -> stringResource(R.string.provider_routing_status_local_proxy_off)
    block == EgressBlock.LOCAL_PROXY_INCOMPLETE ->
        stringResource(R.string.provider_routing_status_local_proxy_missing)
    selected == ProviderRoute.TUNNEL -> stringResource(R.string.provider_routing_status_tunnel)
    selected == ProviderRoute.LOCAL_PROXY -> stringResource(R.string.provider_routing_status_local_proxy)
    else -> stringResource(R.string.provider_routing_status_direct)
}
