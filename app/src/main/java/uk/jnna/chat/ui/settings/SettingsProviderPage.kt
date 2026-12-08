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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import uk.jnna.chat.data.DomesticProviderPreset
import uk.jnna.chat.data.DomesticProviderPresets
import uk.jnna.chat.data.LocalProviderPresets
import uk.jnna.chat.data.ProviderPresets
import uk.jnna.chat.data.providerRequiresApiKey
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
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
                val presetNames = ProviderPresets.displayNames
                // Hand-added endpoints: custom records that no preset owns.
                val manualProviders = customProviders.filter { it.name !in presetNames }

                fun keyCountFor(name: String): Int = apiKeys.count { it.provider == name }

                fun openPreset(preset: DomesticProviderPreset, existing: CustomProviderConfig?) {
                    if (existing == null) {
                        viewModel.customModelConfiguration.addProvider(
                            name = preset.displayName,
                            baseUrl = preset.baseUrl,
                            protocol = CustomEndpointProtocol.OPENAI,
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

                CollapsingSettingsScaffold(
                    title = stringResource(R.string.settings_provider),
                    onBack = onBack,
                    scrollState = scrollState,
                    floatingActionButton = { if (showDocFab) DocumentationFab("provider.md") },
                ) {
                        SettingsGroupColumn {
                            // Cloud providers: the one built-in adapter plus every vendor preset.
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
                                    DomesticProviderPresets.all.forEach { preset ->
                                        add {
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
                                    }
                                },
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
            onAdd = { name, baseUrl ->
                viewModel.customModelConfiguration.addProvider(
                    name = name,
                    baseUrl = baseUrl,
                    protocol = CustomEndpointProtocol.OPENAI,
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
) {
    val tint = if (configured) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    SettingsItem(
        headlineContent = { Text(name) },
        supportingContent = {
            Text(
                when {
                    !configured -> stringResource(R.string.not_configured)
                    keyCount > 0 -> stringResource(R.string.provider_keys_summary, keyCount)
                    // A custom record can be usable without a key (Ollama, a LAN box), so
                    // "configured" is not the same question as "has a key".
                    else -> stringResource(R.string.provider_configured)
                }
            )
        },
        leadingContent = {
            Icon(
                painterResource(providerIcon(name)),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
        },
        modifier = Modifier.iosClickable(onClick = onClick),
    )
}

/**
 * Creates a hand-added OpenAI-compatible provider.
 *
 * There is no protocol picker: the OpenAI-compatible adapter is the only one this build
 * implements. The dialog states the compatibility contract up front so the caveat is not a
 * surprise when a vendor rejects an optional field.
 */
@Composable
private fun AddCustomProviderDialog(
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onAdd: (name: String, baseUrl: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf(false) }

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
                    onAdd(trimmedName, trimmedUrl)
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
