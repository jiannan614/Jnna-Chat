package uk.jnna.chat.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.ApiKeyEntry
import uk.jnna.chat.data.CustomProviderNamePolicy
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.data.isAnthropicProtocolProvider
import uk.jnna.chat.data.isAnthropicCacheEnabledForProvider
import uk.jnna.chat.data.anthropicCacheTtlForProvider
import uk.jnna.chat.ui.components.clearFocusOnTap
import uk.jnna.chat.util.noOpBringIntoView
import uk.jnna.chat.viewmodel.ChatViewModel
import kotlinx.coroutines.delay
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.components.SecretVisibilityToggle
import uk.jnna.chat.ui.components.rememberSecretVisible
import uk.jnna.chat.ui.components.secretVisualTransformation
import uk.jnna.chat.ui.theme.AgoraDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsProviderDetailPage(
    providerName: String,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
) {
    val apiKeys by viewModel.settings.apiKeys.collectAsState()
    val activeApiKeyIds by viewModel.settings.activeApiKeyIds.collectAsState()
    val providerBaseUrls by viewModel.settings.providerBaseUrls.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val anthropicCacheEnabled by viewModel.settings.anthropicCacheEnabled.collectAsState()
    val anthropicCacheTtl by viewModel.settings.anthropicCacheTtl.collectAsState()
    val showDocFab by viewModel.settings.showDocumentationFab.collectAsState()

    var currentName by rememberSaveable(providerName) { mutableStateOf(providerName) }

    val customConfig = customProviders.firstOrNull { it.name == currentName }
    val isCustom = customConfig != null

    // Dialogs
    var showKeyDialog by remember { mutableStateOf<ApiKeyEntry?>(null) }
    var showDeleteKeyConfirm by remember { mutableStateOf<ApiKeyEntry?>(null) }
    var showRenameProvider by remember { mutableStateOf(false) }
    var showDeleteProvider by remember { mutableStateOf(false) }
    var providerMenuExpanded by remember { mutableStateOf(false) }

    CollapsingSettingsScaffold(
        title = currentName,
        onBack = onBack,
        actions = {
            if (isCustom) {
                Box {
                    IconButton(onClick = { providerMenuExpanded = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.options)) }
                    AgoraDropdownMenu(expanded = providerMenuExpanded, onDismissRequest = { providerMenuExpanded = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 16.dp) {
                        AgoraDropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { providerMenuExpanded = false; showRenameProvider = true })
                        AgoraDropdownMenuItem(text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) }, onClick = { providerMenuExpanded = false; showDeleteProvider = true })
                    }
                }
            }
        },
        floatingActionButton = { if (showDocFab) DocumentationFab("provider.md") },
    ) {
            SettingsGroupColumn {
                // Base URL
                // Nullable: after deleting a custom provider this page recomposes once more
                // before navigation pops it — render with an empty placeholder, don't crash.
                val providerInstance = viewModel.getProviderInstanceOrNull(currentName)
                val savedUrl = providerBaseUrls[currentName]
                val defaultUrl = providerInstance?.defaultBaseUrl.orEmpty()
                val placeholderUrl = providerInstance?.baseUrlPlaceholder.orEmpty()
                val displayedUrl = savedUrl?.takeIf(String::isNotBlank) ?: defaultUrl
                // The dialect actually in effect: an explicit choice wins, otherwise the endpoint
                // host decides. The notes below describe what the request body will really look
                // like, so they follow the resolved value rather than the stored one.
                val effectiveFlavor = VendorFlavorResolver.resolve(
                    customConfig?.vendorFlavor ?: VendorFlavor.AUTO,
                    displayedUrl,
                    "",
                )
                // Don't key remember on savedUrl — that causes TextFieldState to be recreated
                // every time the debounced save writes back to DataStore, overwriting user input.
                val baseUrlState = remember(providerName) { TextFieldState(displayedUrl) }
                // Sync external changes (e.g. import) and a late provider registration back into
                // the field. A missing/blank override visibly resolves to the provider default.
                LaunchedEffect(savedUrl, defaultUrl) {
                    val ext = savedUrl?.takeIf(String::isNotBlank) ?: defaultUrl
                    val cur = baseUrlState.text.toString()
                    if (ext.isNotEmpty() && ext != cur) {
                        baseUrlState.edit { replace(0, length, ext) }
                    }
                }
                // Save user input with 500ms debounce — but only on a *real* edit.
                // On first composition the field is initialized to `savedUrl ?: ""`, and a DataStore
                // cold load can deliver savedUrl=null momentarily; writing that "" back would poison
                // the persisted map (see SettingsManager.saveProviderBaseUrl). Skipping when the text
                // already equals the persisted (or absent) value eliminates that race and also avoids
                // re-writing the same URL the LaunchedEffect(savedUrl) sync just applied.
                LaunchedEffect(baseUrlState.text) {
                    delay(500)
                    val text = baseUrlState.text.toString()
                    val stored = providerBaseUrls[currentName] ?: ""
                    val isUneditedImplicitDefault =
                        stored.isBlank() && text == defaultUrl
                    if (!isUneditedImplicitDefault && text != stored) {
                        viewModel.settings.setProviderBaseUrl(currentName, text)
                    }
                }
                SettingsGroup(
                    title = stringResource(
                        if (customConfig != null) R.string.provider_connection
                        else R.string.provider_base_url
                    ),
                    items = buildList {
                        add {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Icon(painterResource(R.drawable.link_24), null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(stringResource(R.string.provider_base_url), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                                        Box(modifier = Modifier.noOpBringIntoView().padding(top = 8.dp)) {
                                            OutlinedTextField(
                                                state = baseUrlState,
                                                placeholder = { Text(placeholderUrl, style = MaterialTheme.typography.bodyMedium) },
                                                shape = RoundedCornerShape(16.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // Vendor dialect (决定 W, 2026-12-09, supersedes the read-only row of 决定 V).
                        //
                        // The picker is back, and that is the whole point: a stored pin is the user's
                        // data, so the fix for "a pin I cannot change" is a control, never a silent
                        // rewrite to AUTO (which would also change behaviour without being asked —
                        // AUTO re-infers from the host and may land somewhere else). Nothing here
                        // migrates anything: the row shows what is stored, and only a tap writes.
                        //
                        // The list is [VendorFlavor.selectable] — the full enumeration, so a flavor
                        // added later appears without touching this screen.
                        if (customConfig != null) {
                            add {
                                var flavorMenuExpanded by remember { mutableStateOf(false) }
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    SettingsItem(
                                        modifier = Modifier.clickable { flavorMenuExpanded = true },
                                        headlineContent = {
                                            Text(stringResource(R.string.vendor_flavor_label))
                                        },
                                        supportingContent = {
                                            Text(
                                                stringResource(R.string.vendor_flavor_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            Text(
                                                vendorFlavorLabel(effectiveFlavor),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                        leadingContent = {
                                            Icon(
                                                Icons.Default.DataObject,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        },
                                        trailingContent = {
                                            Text(
                                                vendorFlavorLabel(customConfig.vendorFlavor),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(end = 4.dp),
                                            )
                                        },
                                    )
                                    AgoraDropdownMenu(
                                        expanded = flavorMenuExpanded,
                                        onDismissRequest = { flavorMenuExpanded = false },
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        tonalElevation = 16.dp,
                                    ) {
                                        VendorFlavor.selectable.forEach { flavor ->
                                            AgoraDropdownMenuItem(
                                                text = { Text(vendorFlavorLabel(flavor)) },
                                                leadingIcon = {
                                                    if (flavor == customConfig.vendorFlavor) {
                                                        Icon(Icons.Default.Check, null)
                                                    }
                                                },
                                                onClick = {
                                                    flavorMenuExpanded = false
                                                    viewModel.settings.setCustomProviderVendorFlavor(
                                                        currentName,
                                                        flavor,
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // MiniMax has no Chat-side search switch: the request moves to its
                        // official Responses API while the toggle is on. Saying so avoids the
                        // "why is my endpoint different" question.
                        if (customConfig != null && effectiveFlavor == VendorFlavor.MINIMAX) {
                            add {
                                SettingsItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.deepseek_web_search))
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(R.string.provider_minimax_search_note),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    },
                                    leadingContent = {
                                        Icon(
                                            Icons.Default.Public,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                )
                            }
                        }
                        // Compatibility mode note. A hand-added endpoint (and Ollama) that resolves
                        // to GENERIC receives a plain OpenAI body; the app cannot know whether such
                        // an endpoint implements the optional reasoning field, so it says so instead
                        // of silently guessing a vendor dialect. Search is not offered at all.
                        if (customConfig != null && effectiveFlavor == VendorFlavor.GENERIC) {
                            add {
                                SettingsItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.provider_compat_mode))
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(R.string.provider_custom_compat_note),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    },
                                    leadingContent = {
                                        Icon(
                                            Icons.Default.DataObject,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                )
                            }
                        }
                    },
                )
            // API Keys
            ProviderApiKeysSettings(
                    apiKeys = apiKeys,
                    currentName = currentName,
                    activeApiKeyIds = activeApiKeyIds,
                    onActivateKey = viewModel.settings::setActiveApiKey,
                    onEditKey = { showKeyDialog = it },
                    onDeleteKey = { showDeleteKeyConfirm = it },
                )
                if (isAnthropicProtocolProvider(currentName, customProviders)) {
                    val providerId = customConfig?.providerId ?: currentName
                    val cacheEnabled = isAnthropicCacheEnabledForProvider(
                        providerId, anthropicCacheEnabled, customProviders,
                    )
                    val cacheTtl = anthropicCacheTtlForProvider(
                        providerId, anthropicCacheTtl, customProviders,
                    )
                    SettingsGroup(
                        title = stringResource(R.string.advanced_title),
                        items = buildList {
                            add {
                                SettingsItem(
                                    headlineContent = { Text(stringResource(R.string.provider_cache)) },
                                    supportingContent = { Text(stringResource(R.string.provider_cache_desc)) },
                                    leadingContent = {
                                        Icon(
                                            Icons.Default.Cached,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    },
                                    trailingContent = {
                                        Switch(checked = cacheEnabled, onCheckedChange = null)
                                    },
                                    modifier = Modifier.toggleable(
                                        value = cacheEnabled,
                                        role = Role.Switch,
                                        onValueChange = { viewModel.settings.setAnthropicCacheEnabled(providerId, it) },
                                    ),
                                )
                            }
                            if (cacheEnabled) {
                                add {
                                    var expanded by remember(providerId) { mutableStateOf(false) }
                                    SettingsItem(
                                        headlineContent = { Text(stringResource(R.string.provider_cache_duration)) },
                                        supportingContent = { Text(stringResource(R.string.provider_cache_duration_desc)) },
                                        leadingContent = {
                                            Icon(
                                                Icons.Default.Schedule,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp),
                                            )
                                        },
                                        trailingContent = {
                                            Box {
                                                Text(
                                                    cacheTtl,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(end = 4.dp),
                                                )
                                                AgoraDropdownMenu(
                                                    expanded = expanded,
                                                    onDismissRequest = { expanded = false },
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                    tonalElevation = 16.dp,
                                                ) {
                                                    listOf("5m", "1h").forEach { ttl ->
                                                        AgoraDropdownMenuItem(
                                                            text = { Text(ttl) },
                                                            leadingIcon = {
                                                                if (cacheTtl == ttl) {
                                                                    Icon(
                                                                        Icons.Default.Check,
                                                                        contentDescription = null,
                                                                        tint = MaterialTheme.colorScheme.primary,
                                                                    )
                                                                }
                                                            },
                                                            onClick = {
                                                                viewModel.settings.setAnthropicCacheTtl(providerId, ttl)
                                                                expanded = false
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.clickable { expanded = true },
                                    )
                                }
                            }
                        },
                    )
                }
            }
            if (showDocFab) Spacer(modifier = Modifier.height(80.dp))
    }

    // API Key dialog
    showKeyDialog?.let { entry ->
        var name by remember { mutableStateOf(entry.name) }; var key by remember { mutableStateOf(entry.key) }
        val isEdit = apiKeys.any { it.id == entry.id }
        AgoraDialog(modifier = Modifier.clearFocusOnTap(), containerColor = Color.Transparent, onDismissRequest = { showKeyDialog = null }, title = { Text(if (isEdit) stringResource(R.string.provider_edit_key) else stringResource(R.string.provider_add_key_title), fontWeight = FontWeight.Bold) }, text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.provider_key_name_hint)) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().noOpBringIntoView())
                Spacer(modifier = Modifier.height(8.dp))
                var keyVisible by rememberSecretVisible()
                Box(modifier = Modifier.noOpBringIntoView()) { OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("${currentName} API Key") }, visualTransformation = secretVisualTransformation(keyVisible), trailingIcon = { SecretVisibilityToggle(keyVisible) { keyVisible = !keyVisible } }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) }
            }
        }, confirmButton = { TextButton(onClick = { if (name.isNotBlank() && key.isNotBlank()) { if (isEdit) viewModel.settings.updateApiKey(entry.id, name, key) else viewModel.settings.addApiKey(name, key, currentName); showKeyDialog = null } }) { Text(if (isEdit) stringResource(R.string.provider_save) else stringResource(R.string.provider_add)) } }, dismissButton = { TextButton(onClick = { showKeyDialog = null }) { Text(stringResource(R.string.cancel)) } })
    }

    // Delete key confirm
    showDeleteKeyConfirm?.let { entry ->
        AgoraDialog(modifier = Modifier, containerColor = Color.Transparent, onDismissRequest = { showDeleteKeyConfirm = null }, title = { Text(stringResource(R.string.provider_delete_key_title), fontWeight = FontWeight.Bold) }, text = { Text(stringResource(R.string.provider_delete_key_text, entry.name)) }, confirmButton = { TextButton(onClick = { viewModel.settings.deleteApiKey(entry.id); showDeleteKeyConfirm = null }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.provider_delete)) } }, dismissButton = { TextButton(onClick = { showDeleteKeyConfirm = null }) { Text(stringResource(R.string.cancel)) } })
    }

    // Rename custom provider
    if (showRenameProvider) {
        var renameValue by remember(currentName) { mutableStateOf(currentName) }
        var renameError by remember { mutableStateOf(false) }
        AgoraDialog(modifier = Modifier.clearFocusOnTap(), containerColor = Color.Transparent, onDismissRequest = { showRenameProvider = false }, title = { Text(stringResource(R.string.custom_provider_rename_title), fontWeight = FontWeight.Bold) }, text = {
            OutlinedTextField(value = renameValue, onValueChange = { renameValue = it; renameError = false }, label = { Text(stringResource(R.string.custom_provider_name_label)) }, isError = renameError, supportingText = if (renameError) {{ Text(stringResource(R.string.custom_provider_name_error)) }} else null, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(), singleLine = true)
        }, confirmButton = { TextButton(onClick = {
            val trimmed = renameValue.trim()
            renameError = CustomProviderNamePolicy.hasConflict(
                name = trimmed,
                existingNames = customProviders.map { it.name },
                currentName = currentName,
            )
            if (!renameError) {
                viewModel.customModelConfiguration.renameProvider(currentName, trimmed)
                showRenameProvider = false
                if (trimmed != currentName) currentName = trimmed
            }
        }) { Text(stringResource(R.string.custom_provider_rename)) } }, dismissButton = { TextButton(onClick = { showRenameProvider = false }) { Text(stringResource(R.string.cancel)) } })
    }

    // Delete custom provider
    if (showDeleteProvider) {
        AgoraDialog(modifier = Modifier, containerColor = Color.Transparent, onDismissRequest = { showDeleteProvider = false }, title = { Text(stringResource(R.string.custom_provider_delete_title), fontWeight = FontWeight.Bold) }, text = { Text(stringResource(R.string.custom_provider_delete_text, currentName)) }, confirmButton = { TextButton(onClick = { viewModel.customModelConfiguration.deleteProvider(currentName); showDeleteProvider = false; onBack() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.provider_delete)) } }, dismissButton = { TextButton(onClick = { showDeleteProvider = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

/**
 * Picker label: the two non-brand flavors come from localized strings, every vendor from its own
 * brand name plus the localized "official" tag.
 */
@Composable
private fun vendorFlavorLabel(flavor: VendorFlavor): String = when (flavor) {
    VendorFlavor.AUTO -> stringResource(R.string.vendor_flavor_auto)
    VendorFlavor.GENERIC -> stringResource(R.string.vendor_flavor_generic)
    else -> stringResource(R.string.vendor_flavor_official, flavor.displayName)
}
