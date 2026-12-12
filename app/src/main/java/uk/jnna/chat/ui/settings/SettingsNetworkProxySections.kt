package uk.jnna.chat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.BypassRejection
import uk.jnna.chat.data.LocalProxyTester
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingInventory
import uk.jnna.chat.data.ProxyBypassModel
import uk.jnna.chat.data.ProxyBypassPreset
import uk.jnna.chat.data.ProxyBypassState
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface

/**
 * 46: the three blocks of 网络与代理, after the layout pass.
 *
 * The page now reads as **sections → card groups → rows**, the same hierarchy every other settings
 * page uses: [SectionHeader] is one step above [SettingsGroup]'s title, groups keep the app's 24dp
 * card corners and 2dp row seams, and the only new container — [SettingsCard] — is the surface
 * [SettingsGroup] already draws, reused for rows that must live in a lazy list.
 */

/** A section title: one step above [SettingsGroup]'s title, with room around it so sections breathe. */
@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (subtitle != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The gap between two sections: wider than the 24dp between groups, so the split is visible. */
@Composable
internal fun SectionGap() {
    Spacer(modifier = Modifier.height(40.dp))
}

/** One card on its own — the surface [SettingsGroup] draws, for rows that need to be lazy items. */
@Composable
internal fun SettingsCard(shape: Shape = RoundedCornerShape(24.dp), content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().glassSurface(shape, GlassWeight.PANEL, refract = true)) {
        content()
    }
}

/** The compliance paragraph, collapsed to one line so the controls are still on the first screen. */
@Composable
internal fun DisclaimerBlock(expanded: Boolean, onToggle: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.proxy_disclaimer_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onToggle) {
                Text(
                    stringResource(
                        if (expanded) R.string.proxy_disclaimer_less else R.string.proxy_disclaimer_more,
                    ),
                )
            }
        }
        if (expanded) {
            Text(
                text = stringResource(R.string.proxy_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LocalProxySection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    type: String,
    onTypeChange: (String) -> Unit,
    host: String,
    onHostChange: (String) -> Unit,
    port: String,
    onPortChange: (String) -> Unit,
    username: String,
    password: String,
    authExpanded: Boolean,
    onAuthToggle: () -> Unit,
    onEditAuth: (ProxyAuthField) -> Unit,
    testing: Boolean,
    testResult: LocalProxyTester.Result?,
    onTest: () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.proxy_section_title),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.proxy_enable_title)) },
                    supportingContent = {
                        Text(
                            if (enabled) {
                                stringResource(R.string.proxy_enable_on)
                            } else {
                                stringResource(R.string.proxy_enable_off)
                            },
                        )
                    },
                    trailingContent = {
                        Switch(checked = enabled, onCheckedChange = onEnabledChange)
                    },
                )
            }
            add {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.proxy_type_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val kinds = listOf("socks" to "SOCKS5", "http" to "HTTP")
                    val selectedIndex = kinds.indexOfFirst { it.first == type.lowercase() }.coerceAtLeast(0)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        kinds.forEachIndexed { index, (value, label) ->
                            SegmentedButton(
                                selected = selectedIndex == index,
                                onClick = { onTypeChange(value) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = kinds.size),
                            ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
            }
            add {
                // 48: the address is typed, not chosen. 本机 / 局域网设备 are pre-fills — a machine on
                // the LAN can sit on any address, and a proxy on a non-standard port is ordinary.
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.proxy_host_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    var hostDraft by remember { mutableStateOf(host) }
                    LaunchedEffect(host) { if (hostDraft != host) hostDraft = host }
                    OutlinedTextField(
                        value = hostDraft,
                        onValueChange = {
                            hostDraft = it
                            onHostChange(it.trim())
                        },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.proxy_host_hint)) },
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Uri,
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = host.trim() == LOOPBACK_HOST,
                            onClick = {
                                hostDraft = LOOPBACK_HOST
                                onHostChange(LOOPBACK_HOST)
                            },
                            label = { Text(stringResource(R.string.proxy_host_local)) },
                        )
                        FilterChip(
                            selected = isLanHost(host),
                            onClick = {
                                hostDraft = LAN_HOST_EXAMPLE
                                onHostChange(LAN_HOST_EXAMPLE)
                            },
                            label = { Text(stringResource(R.string.proxy_host_lan)) },
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.proxy_host_lan_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            add {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.proxy_port_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    var portDraft by remember { mutableStateOf(port) }
                    LaunchedEffect(port) { if (portDraft != port) portDraft = port }
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { typed ->
                            // Digits only, five characters: a port is a number, not free text.
                            val cleaned = typed.filter(Char::isDigit).take(5)
                            portDraft = cleaned
                            onPortChange(cleaned)
                        },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.proxy_port_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("7890", "1080", "10809", "2080").forEach { candidate ->
                            FilterChip(
                                selected = port == candidate,
                                onClick = {
                                    portDraft = candidate
                                    onPortChange(candidate)
                                },
                                label = { Text(candidate) },
                            )
                        }
                    }
                }
            }
            add {
                SettingsItem(
                    modifier = Modifier.iosClickable(onClick = onAuthToggle),
                    headlineContent = { Text(stringResource(R.string.proxy_auth_toggle)) },
                    supportingContent = {
                        Text(
                            if (username.isBlank()) {
                                stringResource(R.string.proxy_auth_off)
                            } else {
                                stringResource(R.string.proxy_auth_on, username)
                            },
                        )
                    },
                )
            }
            if (authExpanded) {
                add {
                    ProxyValueRow(
                        title = stringResource(R.string.proxy_username_title),
                        value = username.ifEmpty { stringResource(R.string.proxy_not_set) },
                        onClick = { onEditAuth(ProxyAuthField.USERNAME) },
                    )
                }
                add {
                    ProxyValueRow(
                        title = stringResource(R.string.proxy_password_title),
                        value = if (password.isEmpty()) {
                            stringResource(R.string.proxy_not_set)
                        } else {
                            stringResource(R.string.proxy_password_set)
                        },
                        onClick = { onEditAuth(ProxyAuthField.PASSWORD) },
                    )
                }
            }
            add {
                LocalProxyTestRow(
                    testing = testing,
                    result = testResult,
                    enabled = host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535,
                    onTest = onTest,
                )
            }
        },
    )
}

@Composable
internal fun LocalProxyTestRow(
    testing: Boolean,
    result: LocalProxyTester.Result?,
    enabled: Boolean,
    onTest: () -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.proxy_test_title)) },
        supportingContent = {
            Text(
                text = when {
                    testing -> stringResource(R.string.proxy_test_running)
                    result is LocalProxyTester.Result.Ok -> stringResource(
                        R.string.proxy_test_ok,
                        LocalProxyTester.PROBE_HOST,
                        LocalProxyTester.PROBE_PORT,
                        result.elapsedMs.toInt(),
                    )
                    result is LocalProxyTester.Result.Failed ->
                        stringResource(R.string.proxy_test_fail, result.reason)
                    else -> stringResource(R.string.proxy_test_summary)
                },
                color = if (result is LocalProxyTester.Result.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
        trailingContent = {
            TextButton(enabled = enabled && !testing, onClick = onTest) {
                Text(stringResource(R.string.proxy_test_action))
            }
        },
    )
}

@Composable
internal fun BypassSection(state: ProxyBypassState, onToggle: (ProxyBypassPreset) -> Unit) {
    SettingsGroup(
        title = stringResource(R.string.bypass_section_title),
        items = listOf(
            {
                BypassSwitchRow(
                    title = stringResource(R.string.bypass_loopback_title),
                    subtitle = stringResource(R.string.bypass_loopback_sub),
                    checked = ProxyBypassPreset.LOOPBACK in state.presets,
                    onCheckedChange = { onToggle(ProxyBypassPreset.LOOPBACK) },
                )
            },
            {
                BypassSwitchRow(
                    title = stringResource(R.string.bypass_lan_title),
                    subtitle = stringResource(R.string.bypass_lan_sub),
                    checked = ProxyBypassPreset.LAN in state.presets,
                    onCheckedChange = { onToggle(ProxyBypassPreset.LAN) },
                )
            },
            {
                BypassSwitchRow(
                    title = stringResource(R.string.bypass_local_names_title),
                    subtitle = stringResource(R.string.bypass_local_names_sub),
                    checked = ProxyBypassPreset.LOCAL_NAMES in state.presets,
                    onCheckedChange = { onToggle(ProxyBypassPreset.LOCAL_NAMES) },
                )
            },
            {
                Text(
                    text = bypassSummary(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            },
        ),
    )
}

@Composable
internal fun BypassSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomDomainSection(
    domains: List<String>,
    draft: String,
    rejection: BypassRejection?,
    onDraftChange: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.bypass_custom_title),
        items = listOf {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.bypass_custom_hint)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = onAdd) { Text(stringResource(R.string.bypass_custom_add)) }
                }
                rejection?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = rejectionText(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (domains.isEmpty()) {
                    Text(
                        text = stringResource(R.string.bypass_custom_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        domains.forEach { domain ->
                            InputChip(
                                selected = false,
                                onClick = { onRemove(domain) },
                                label = { Text(domain) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
internal fun ProviderEntryRow(
    customRefs: List<Pair<String, String>>,
    baseUrls: Map<String, String>,
    modes: Map<String, ProviderRoute>,
    onClick: () -> Unit,
) {
    val counts = ProviderRoutingInventory.counts(
        ProviderRoutingInventory.rows(
            customRefs.map { (name, id) -> ProviderRoutingInventory.CustomProviderRef(name, id) },
            baseUrls,
        ),
        modes,
    )
    SettingsGroup(
        title = stringResource(R.string.provider_entry_title),
        items = listOf {
            SettingsItem(
                modifier = Modifier.iosClickable(onClick = onClick),
                headlineContent = { Text(stringResource(R.string.provider_entry_title)) },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.provider_entry_summary,
                            counts.direct,
                            counts.tunnel,
                            counts.localProxy,
                        ),
                    )
                },
            )
        },
    )
}

@Composable
internal fun bypassSummary(state: ProxyBypassState): String {
    val names = buildList {
        if (ProxyBypassPreset.LOOPBACK in state.presets) add(stringResource(R.string.bypass_loopback_title))
        if (ProxyBypassPreset.LAN in state.presets) add(stringResource(R.string.bypass_lan_title))
        if (ProxyBypassPreset.LOCAL_NAMES in state.presets) add(stringResource(R.string.bypass_local_names_title))
    }
    return if (names.isEmpty()) {
        stringResource(R.string.bypass_summary_all)
    } else {
        stringResource(R.string.bypass_summary, names.joinToString("、"))
    }
}

@Composable
internal fun rejectionText(rejection: BypassRejection): String = when (rejection) {
    BypassRejection.EMPTY -> stringResource(R.string.bypass_reject_empty)
    BypassRejection.ADDRESS_RANGE -> stringResource(R.string.bypass_reject_range)
    BypassRejection.NOT_A_DOMAIN -> stringResource(R.string.bypass_reject_domain)
    BypassRejection.DUPLICATE -> stringResource(R.string.bypass_reject_duplicate)
    BypassRejection.TOO_MANY -> stringResource(R.string.bypass_reject_too_many, ProxyBypassModel.MAX_DOMAINS)
    BypassRejection.TOO_LONG -> stringResource(R.string.bypass_reject_domain)
}
