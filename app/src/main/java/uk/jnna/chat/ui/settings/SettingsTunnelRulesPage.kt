package uk.jnna.chat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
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
import uk.jnna.chat.data.RoutingAction
import uk.jnna.chat.data.RoutingMatchKind
import uk.jnna.chat.data.TunnelRuleStore
import uk.jnna.chat.data.TunnelRoutingRule
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.motion.iosClickable
import uk.jnna.chat.ui.theme.AgoraDialog

/**
 * T-E5/T-E6: 设置 → 网络与代理 → 分流规则.
 *
 * The list is read top to bottom and the first match wins, which is why the rows carry up/down
 * buttons instead of a drag handle: on a list this short, "which rule beats which" has to be
 * unmistakable, and reordering by dragging is exactly the interaction that gets it wrong.
 *
 * The built-in rules at the bottom can be switched off but not deleted or moved. They are the
 * endpoints this app has already adapted, and a user who "deletes" one and then finds a vendor
 * unreachable has no way back.
 */
@Composable
fun SettingsTunnelRulesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { TunnelRuleStore(context) }
    val rules by store.rules.collectAsState(initial = emptyList())
    var showAdd by remember { mutableStateOf(false) }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.tunnel_rules_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            Text(
                text = stringResource(R.string.tunnel_rules_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            SettingsGroup(
                title = stringResource(R.string.tunnel_rules_title),
                items = buildList {
                    add {
                        SettingsItem(
                            modifier = Modifier.iosClickable { showAdd = true },
                            headlineContent = { Text(stringResource(R.string.tunnel_rule_add)) },
                            supportingContent = { Text(stringResource(R.string.tunnel_rule_add_summary)) },
                        )
                    }
                    rules.forEach { rule ->
                        add {
                            RuleRow(
                                rule = rule,
                                onToggle = { enabled -> scope.launch { store.setEnabled(rule.id, enabled) } },
                                onMove = { delta -> scope.launch { store.move(rule.id, delta) } },
                                onDelete = { scope.launch { store.remove(rule.id) } },
                            )
                        }
                    }
                },
            )
        }
    }

    if (showAdd) {
        AddRuleDialog(
            onDismiss = { showAdd = false },
            onAdd = { kind, value, action ->
                showAdd = false
                scope.launch { store.add(kind, value, action) }
            },
        )
    }
}

@Composable
private fun RuleRow(
    rule: TunnelRoutingRule,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(kindLabel(rule.kind)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = rule.value,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                modifier = Modifier.weight(1f),
            )
            Switch(checked = rule.enabled, onCheckedChange = onToggle)
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = stringResource(actionLabel(rule.action)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!rule.locked) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onMove(-1) }) {
                    Icon(Icons.Default.ArrowUpward, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.template_move_up))
                }
                TextButton(onClick = { onMove(1) }) {
                    Icon(Icons.Default.ArrowDownward, null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.template_move_down))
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
        } else {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.tunnel_rule_builtin),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AddRuleDialog(
    onDismiss: () -> Unit,
    onAdd: (RoutingMatchKind, String, RoutingAction) -> Unit,
) {
    var kind by remember { mutableStateOf(RoutingMatchKind.DOMAIN_SUFFIX) }
    var action by remember { mutableStateOf(RoutingAction.PROXY) }
    var value by remember { mutableStateOf("") }
    var kindMenu by remember { mutableStateOf(false) }
    var actionMenu by remember { mutableStateOf(false) }

    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tunnel_rule_add), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        SettingsItem(
                            modifier = Modifier.iosClickable { kindMenu = true },
                            headlineContent = { Text(stringResource(kindLabel(kind))) },
                        )
                        AgoraDropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) {
                            RoutingMatchKind.entries.forEach { choice ->
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(kindLabel(choice))) },
                                    onClick = { kind = choice; kindMenu = false },
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        SettingsItem(
                            modifier = Modifier.iosClickable { actionMenu = true },
                            headlineContent = { Text(stringResource(actionLabel(action))) },
                        )
                        AgoraDropdownMenu(
                            expanded = actionMenu,
                            onDismissRequest = { actionMenu = false },
                        ) {
                            RoutingAction.entries.forEach { choice ->
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(actionLabel(choice))) },
                                    onClick = { action = choice; actionMenu = false },
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.tunnel_rule_value_hint)) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(kind, value, action) },
                enabled = value.isNotBlank(),
            ) {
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

private fun kindLabel(kind: RoutingMatchKind): Int = when (kind) {
    RoutingMatchKind.DOMAIN_SUFFIX -> R.string.tunnel_rule_kind_suffix
    RoutingMatchKind.DOMAIN_KEYWORD -> R.string.tunnel_rule_kind_keyword
    RoutingMatchKind.IP_CIDR -> R.string.tunnel_rule_kind_cidr
    RoutingMatchKind.PORT -> R.string.tunnel_rule_kind_port
}

private fun actionLabel(action: RoutingAction): Int = when (action) {
    RoutingAction.PROXY -> R.string.tunnel_rule_action_proxy
    RoutingAction.DIRECT -> R.string.tunnel_rule_action_direct
    RoutingAction.BLOCK -> R.string.tunnel_rule_action_block
}
