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
import uk.jnna.chat.data.OpenAiCompatiblePresets
import uk.jnna.chat.data.ProviderPresets
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy
import uk.jnna.chat.data.ProtocolProviderPresets
import uk.jnna.chat.util.Constants

/**
 * 供应商连接方式 — the third section of 网络与代理 (51: it used to be its own page).
 *
 * One card per provider, one three-way choice per card: 直连 / 隧道 / 本地代理. The choice is stored by
 * provider *identity* ([ProviderRoutingPolicy.customKey]), so renaming a custom provider or editing
 * its endpoint keeps the choice; deleting it drops the choice.
 *
 * 51 changed the rule underneath: an untouched provider is **direct**, full stop. A row therefore
 * never says "跟随默认出口" — there is no default exit any more — and a chosen exit that is not ready
 * says so on the card itself, before a request is ever made, instead of failing at send time.
 */
internal data class RoutingRow(val name: String, val key: String, val baseUrl: String?)

/** The rows in the order the app lists providers elsewhere: built-in, compatible presets, native, custom. */
internal fun routingRows(
    customRefs: List<Pair<String, String>>,
    baseUrls: Map<String, String>,
): List<RoutingRow> {
    val presetNames = ProviderPresets.displayNames + ProtocolProviderPresets.displayNames
    return buildList {
        add(
            RoutingRow(
                name = Constants.PROVIDER_DEEPSEEK,
                key = ProviderRoutingPolicy.presetKey(Constants.PROVIDER_DEEPSEEK),
                baseUrl = OpenAiCompatiblePresets.all
                    .firstOrNull { it.displayName == Constants.PROVIDER_DEEPSEEK }?.baseUrl,
            )
        )
        OpenAiCompatiblePresets.all.forEach { preset ->
            add(
                RoutingRow(
                    name = preset.displayName,
                    key = ProviderRoutingPolicy.presetKey(preset.displayName),
                    baseUrl = preset.baseUrl,
                )
            )
        }
        ProtocolProviderPresets.all.filter { it.available }.forEach { preset ->
            add(
                RoutingRow(
                    name = preset.displayName,
                    key = ProviderRoutingPolicy.presetKey(preset.displayName),
                    baseUrl = preset.baseUrl,
                )
            )
        }
        customRefs.filter { (name, _) -> name !in presetNames }.forEach { (name, id) ->
            add(
                RoutingRow(
                    name = name,
                    key = ProviderRoutingPolicy.customKey(id),
                    baseUrl = baseUrls[name],
                )
            )
        }
    }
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
        items = rows.map { row ->
            {
                val selected = modes[row.key] ?: ProviderRoute.DIRECT
                // The rule lives on the policy, not here — the same call decides whether the request
                // is allowed to leave, so a card can never say "fine" while the request fails.
                // The three flags are keys rather than inputs: they are what makes a switch flip on
                // this page repaint the rows although the rule is read from the policy.
                val block = remember(row.key, row.baseUrl, tunnelReady, localProxyEnabled, localProxyUsable) {
                    ProviderRoutingPolicy.blockOf(row.key, row.baseUrl)
                }
                RoutingRowItem(
                    row = row,
                    selected = selected,
                    block = block,
                    onSelect = { onSelect(row, it) },
                )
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
