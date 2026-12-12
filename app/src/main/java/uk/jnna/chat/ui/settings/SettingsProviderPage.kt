package uk.jnna.chat.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.data.CustomEndpointProtocol
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.CustomProviderNamePolicy
import uk.jnna.chat.data.OpenAiCompatiblePreset
import uk.jnna.chat.data.OpenAiCompatiblePresets
import uk.jnna.chat.data.LocalProviderPresets
import uk.jnna.chat.data.ProtocolProviderPreset
import uk.jnna.chat.data.ProtocolProviderPresets
import uk.jnna.chat.data.ProviderPresets
import uk.jnna.chat.data.providerRequiresApiKey
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.ui.components.AgoraDropdownMenu
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.components.providerIcon
import uk.jnna.chat.util.Constants
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.ui.theme.AgoraDialog
import uk.jnna.chat.ui.motion.iosClickable

/**
 * Provider list.
 *
 * Three groups, one row design: built-in providers (DeepSeek plus the domestic vendor presets),
 * local models (Ollama), and hand-added OpenAI-compatible endpoints. Every row shows the same two
 * pieces of information — name and configured state — because the base URL is an implementation
 * detail the user edits on the detail page, not something to scan in a list. Tapping any row lands
 * on the same detail editor, whether the provider record already exists or is about to be created.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsProviderPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val apiKeys by viewModel.settings.apiKeys.collectAsState()
    val providerBaseUrls by viewModel.settings.providerBaseUrls.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val showDocFab by viewModel.settings.showDocumentationFab.collectAsState()

    var selectedProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var showAddCustom by rememberSaveable { mutableStateOf(false) }
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) { androidx.compose.foundation.ScrollState(0) }

    BackHandler {
        if (selectedProvider != null) {
            selectedProvider = null
        } else {
            onBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GuardedAnimatedContent(
            targetState = selectedProvider,
            forward = selectedProvider != null
        ) { provider ->
            if (provider != null) {
                SettingsSecondaryPane {
                    SettingsProviderDetailPage(
                        providerName = provider,
                        viewModel = viewModel,
                        onBack = { selectedProvider = null },
                    )
                }
            } else {
                // Built-ins are limited to the endpoints this build actually registers. Every
                // other vendor is covered by a preset, each of which creates an ordinary custom
                // provider with its base URL, reasoning dialect and vendor flavor filled in.
                val presetNames = ProviderPresets.displayNames + ProtocolProviderPresets.displayNames
                // Hand-added endpoints: custom records that no preset owns.
                val manualProviders = customProviders.filter { it.name !in presetNames }

                fun keyCountFor(name: String): Int = apiKeys.count { it.provider == name }

                fun configuredFor(name: String, baseUrl: String, existing: CustomProviderConfig?): Boolean =
                    existing != null &&
                        !providerBaseUrls[name].isNullOrBlank() &&
                        (keyCountFor(name) > 0 || !providerRequiresApiKey(
                            name,
                            providerBaseUrls[name] ?: baseUrl,
                        ))

                fun openPreset(preset: OpenAiCompatiblePreset, existing: CustomProviderConfig?) {
                    if (existing == null) {
                        // Every domestic preset is OpenAI-compatible Chat Completions: the protocol
                        // and Responses defaults of `addProvider` are exactly that.
                        viewModel.customModelConfiguration.addProvider(
                            name = preset.displayName,
                            baseUrl = preset.baseUrl,
                            thinkingDialect = preset.thinkingDialect,
                            vendorFlavor = preset.flavor,
                        )
                        viewModel.viewModelScope.launch {
                            viewModel.customModelConfiguration
                                .seedDefaultModels(preset.displayName, preset.defaultModels)
                        }
                    }
                    // One tap gets the user to the key field, exactly like the DeepSeek row.
                    selectedProvider = preset.displayName
                }

                fun openProtocolNativePreset(
                    preset: ProtocolProviderPreset,
                    existing: CustomProviderConfig?,
                ) {
                    // A preset whose protocol has no provider class yet must not create a record:
                    // `createCustomProvider` returns null and the row would silently do nothing.
                    if (!preset.available) return
                    if (existing == null) {
                        viewModel.customModelConfiguration.addProvider(
                            name = preset.displayName,
                            baseUrl = preset.baseUrl,
                            protocol = preset.protocol,
                            thinkingDialect = preset.thinkingDialect,
                            vendorFlavor = preset.flavor,
                            responsesApiEnabled = preset.responsesApiEnabled,
                        )
                        viewModel.viewModelScope.launch {
                            viewModel.customModelConfiguration
                                .seedDefaultModels(preset.displayName, preset.defaultModels)
                        }
                    }
                    selectedProvider = preset.displayName
                }

                CollapsingSettingsScaffold(
                    title = stringResource(R.string.settings_provider),
                    onBack = onBack,
                    scrollState = scrollState,
                    floatingActionButton = { if (showDocFab) DocumentationFab("provider.md") },
                ) {
                        SettingsGroupColumn {
                            // Cloud providers: the one built-in adapter plus every vendor preset.
                            // One flat list (决定 V, 2026-12-09): the app ships to a global audience,
                            // so splitting vendors by region told users nothing they needed and made
                            // a preset look like a different kind of thing from its neighbours. Every
                            // preset here creates the same kind of record and behaves the same way.
                            SettingsGroup(
                                title = stringResource(R.string.provider_built_in),
                                items = buildList {
                                    add {
                                        val keyCount = keyCountFor(Constants.PROVIDER_DEEPSEEK)
                                        ProviderRow(
                                            name = Constants.PROVIDER_DEEPSEEK,
                                            configured = keyCount > 0,
                                            keyCount = keyCount,
                                            onClick = { selectedProvider = Constants.PROVIDER_DEEPSEEK },
                                        )
                                    }
                                    OpenAiCompatiblePresets.all
                                        .forEach { preset ->
                                        add {
                                            val existing = customProviders.firstOrNull {
                                                it.name == preset.displayName
                                            }
                                            val keyCount = keyCountFor(preset.displayName)
                                            ProviderRow(
                                                name = preset.displayName,
                                                configured = configuredFor(
                                                    preset.displayName,
                                                    preset.baseUrl,
                                                    existing,
                                                ),
                                                keyCount = keyCount,
                                                onClick = { openPreset(preset, existing) },
                                            )
                                        }
                                    }
                                    // The five presets that carry their own protocol / transport.
                                    // Same group, same row design; a preset whose protocol has no
                                    // provider class yet stays visible but non-tappable, with the
                                    // reason, and must never create a record that cannot answer.
                                    ProtocolProviderPresets.all.forEach { preset ->
                                        add {
                                            val existing = customProviders.firstOrNull {
                                                it.name == preset.displayName
                                            }
                                            val keyCount = keyCountFor(preset.displayName)
                                            ProviderRow(
                                                name = preset.displayName,
                                                configured = configuredFor(
                                                    preset.displayName,
                                                    preset.baseUrl,
                                                    existing,
                                                ),
                                                keyCount = keyCount,
                                                enabled = preset.available,
                                                disabledNote = if (preset.available) {
                                                    null
                                                } else {
                                                    stringResource(R.string.provider_preset_native_pending)
                                                },
                                                // P0-3: the five protocol-carrying presets were
                                                // written against documentation snapshots; README
                                                // says exactly this, so the row says it too.
                                                documentationOnly = true,
                                                onClick = { openProtocolNativePreset(preset, existing) },
                                            )
                                        }
                                    }
                                },
                            )

                            // P0-3: one sentence, three places — this footnote, README and the
                            // project site. The badge above means exactly what this says.
                            Text(
                                text = stringResource(R.string.provider_preset_documentation_only_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )

                            // Local endpoints. Ollama is not a cloud vendor and needs no key, so it
                            // gets its own group instead of sitting in the cloud list.
                            SettingsGroup(
                                title = stringResource(R.string.provider_local_section),
                                items = LocalProviderPresets.all.map { preset ->
                                    @Composable {
                                        val existing = customProviders.firstOrNull {
                                            it.name == preset.displayName
                                        }
                                        val keyCount = keyCountFor(preset.displayName)
                                        val configured = existing != null &&
                                            !providerBaseUrls[preset.displayName].isNullOrBlank() &&
                                            (keyCount > 0 || !providerRequiresApiKey(
                                                preset.displayName,
                                                providerBaseUrls[preset.displayName] ?: preset.baseUrl,
                                            ))
                                        ProviderRow(
                                            name = preset.displayName,
                                            configured = configured,
                                            keyCount = keyCount,
                                            onClick = { openPreset(preset, existing) },
                                        )
                                    }
                                },
                            )

                            // Hand-added OpenAI-compatible endpoints, always in compatibility mode.
                            SettingsGroup(
                                title = stringResource(R.string.provider_custom_section),
                                items = buildList {
                                    manualProviders.forEach { config ->
                                        add {
                                            val keyCount = keyCountFor(config.name)
                                            val url = providerBaseUrls[config.name]
                                            val configured = !url.isNullOrBlank() &&
                                                (keyCount > 0 || !providerRequiresApiKey(config.name, url))
                                            ProviderRow(
                                                name = config.name,
                                                configured = configured,
                                                keyCount = keyCount,
                                                onClick = { selectedProvider = config.name },
                                            )
                                        }
                                    }
                                    add {
                                        SettingsItem(
                                            headlineContent = {
                                                Text(stringResource(R.string.provider_custom_add))
                                            },
                                            supportingContent = {
                                                Text(stringResource(R.string.provider_custom_add_desc))
                                            },
                                            leadingContent = {
                                                Icon(
                                                    Icons.Default.Add,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp),
                                                )
                                            },
                                            modifier = Modifier.clickable { showAddCustom = true },
                                        )
                                    }
                                },
                            )
                        }

                }
            }
        }
    }

    if (showAddCustom) {
        AddCustomProviderDialog(
            existingNames = customProviders.map { it.name },
            onDismiss = { showAddCustom = false },
            onAdd = { name, baseUrl, protocol ->
                viewModel.customModelConfiguration.addProvider(
                    name = name,
                    baseUrl = baseUrl,
                    protocol = protocol,
                    thinkingDialect = ThinkingDialect.AUTO,
                    // AUTO, not a pinned GENERIC: the resolver decides from the endpoint host alone, so
                    // a hand-added endpoint that really is a vendor's own API gets that vendor's
                    // private fields, while an unrecognised relay host falls back to the plain OpenAI
                    // body. The detail page exposes the choice for when the user disagrees.
                    vendorFlavor = VendorFlavor.AUTO,
                )
                showAddCustom = false
                selectedProvider = name
            },
        )
    }
}

/** One provider row: brand mark, name, and the same configured state DeepSeek shows. */
@Composable
private fun ProviderRow(
    name: String,
    configured: Boolean,
    keyCount: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
    disabledNote: String? = null,
    /**
     * P0-3: the preset exists only against the vendor's documentation snapshot — no real key has
     * exercised it end to end. One wording for the badge, the README and the project site, so the
     * app never claims more than the docs do.
     */
    documentationOnly: Boolean = false,
) {
    val tint = if (configured && enabled) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    SettingsItem(
        headlineContent = {
            Text(
                name,
                color = if (enabled) {
                    Color.Unspecified
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
            )
        },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    disabledNote ?: when {
                        !configured -> stringResource(R.string.not_configured)
                        keyCount > 0 -> stringResource(R.string.provider_keys_summary, keyCount)
                        // A custom record can be usable without a key (Ollama, a LAN box), so
                        // "configured" is not the same question as "has a key".
                        else -> stringResource(R.string.provider_configured)
                    }
                )
                if (documentationOnly) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.provider_preset_documentation_only),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        leadingContent = {
            Icon(
                painterResource(providerIcon(name)),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        },
        modifier = Modifier.iosClickable(enabled = enabled, onClick = onClick),
    )
}

/**
 * Creates a hand-added provider.
 *
 * The protocol picker offers every protocol in [CustomEndpointProtocol.selectable]; the default is
 * OpenAI-compatible, which is what almost every relay and every adapted vendor speaks. The dialog
 * states the compatibility contract up front so the caveat is not a surprise when a vendor rejects
 * an optional field.
 */
@Composable
private fun AddCustomProviderDialog(
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onAdd: (name: String, baseUrl: String, protocol: CustomEndpointProtocol) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf(false) }
    var protocol by remember { mutableStateOf(CustomEndpointProtocol.OPENAI) }
    var protocolMenuExpanded by remember { mutableStateOf(false) }

    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.provider_custom_add),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; nameError = false },
                    label = { Text(stringResource(R.string.custom_provider_name_label)) },
                    isError = nameError,
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it; urlError = false },
                    label = { Text(stringResource(R.string.provider_custom_base_url_label)) },
                    placeholder = { Text("https://api.example.com/v1") },
                    isError = urlError,
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.provider_protocol_label),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        Text(
                            text = stringResource(protocolLabel(protocol)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { protocolMenuExpanded = true }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                        )
                        AgoraDropdownMenu(
                            expanded = protocolMenuExpanded,
                            onDismissRequest = { protocolMenuExpanded = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 16.dp,
                        ) {
                            CustomEndpointProtocol.selectable.forEach { candidate ->
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(protocolLabel(candidate))) },
                                    leadingIcon = {
                                        if (candidate == protocol) {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    },
                                    onClick = {
                                        protocol = candidate
                                        protocolMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 决定 X (2026-12-09): the protocol stays a user choice. It is a fact about the
                // endpoint — what language it speaks — not a preference, and a relay that proxies
                // Anthropic behind a host the app cannot recognise is exactly the case where guessing
                // wrong breaks every request with no way for the user to fix it. What is added here
                // is the sentence that makes the choice safe for someone who does not know: when in
                // doubt, pick OPENAI, because that is what almost every compatible endpoint speaks.
                Text(
                    text = stringResource(R.string.provider_protocol_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.vendor_flavor_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmedName = name.trim()
                val trimmedUrl = baseUrl.trim()
                nameError = CustomProviderNamePolicy.hasConflict(
                    name = trimmedName,
                    existingNames = existingNames,
                )
                urlError = !trimmedUrl.startsWith("http://") &&
                    !trimmedUrl.startsWith("https://")
                if (!nameError && !urlError) {
                    onAdd(trimmedName, trimmedUrl, protocol)
                }
            }) {
                Text(stringResource(R.string.provider_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private fun protocolLabel(protocol: CustomEndpointProtocol): Int = when (protocol) {
    CustomEndpointProtocol.OPENAI -> R.string.provider_protocol_openai
    CustomEndpointProtocol.GOOGLE -> R.string.provider_protocol_google
    CustomEndpointProtocol.ANTHROPIC -> R.string.provider_protocol_anthropic
    CustomEndpointProtocol.UNKNOWN -> R.string.provider_protocol_openai
}
