package uk.jnna.chat.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.ui.motion.iosClickable

/** Developer credit shown in the info group. A single word, deliberately not localised. */
private const val DEVELOPER_NAME = "Jn"

private const val UPSTREAM_REPO = "https://github.com/newo-ether/Agora"
private const val AUTHOR_WEBSITE = "https://agora.newoether.com"

/**
 * About screen.
 *
 * Two halves, both required:
 *  - the story of this build in five blocks — why it exists, what it is, what was rebuilt, where
 *    the legal boundary sits, and what it is not;
 *  - the GPL-3.0 attribution this derivative work must carry: upstream author, repository and
 *    website, a statement that this is a modified version with the date, and the full licence
 *    text that ships in the APK. Removing that group would be a licence problem, not a design
 *    choice — see NOTICE.md §3.4.
 *
 * The version row still owns the developer-options unlock gesture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAboutPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    var showOpenSourceLicenses by remember { mutableStateOf(false) }
    // 开源许可页是压在关于页之上的第二层：early-return 会让切换瞬切，走设置页统一的
    // GuardedAnimatedContent 才和供应商/提示词/开发者页是同一套过渡。
    GuardedAnimatedContent(
        targetState = showOpenSourceLicenses,
        forward = showOpenSourceLicenses,
    ) { licenses ->
        if (licenses) {
            OpenSourceLicensesPage(onBack = { showOpenSourceLicenses = false })
        } else {
            AboutContent(
                viewModel = viewModel,
                onBack = onBack,
                onOpenLicenses = { showOpenSourceLicenses = true },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutContent(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val context = LocalContext.current
    val packageInfo = remember {
        try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (_: Exception) { null }
    }
    val versionName = packageInfo?.versionName ?: "?"
    @Suppress("DEPRECATION")
    val versionCode = packageInfo?.let {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode
        else it.versionCode.toLong()
    } ?: 0L
    val developerOptionsEnabled by viewModel.settings.developerOptionsEnabled.collectAsState()
    val showDocumentationFab by viewModel.settings.showDocumentationFab.collectAsState()
    var developerTapCount by rememberSaveable { mutableIntStateOf(0) }
    val haptics = LocalAgoraHaptics.current
    val developerTapsRemainingFormat = stringResource(R.string.developer_options_taps_remaining)
    val developerEnabledMessage = stringResource(R.string.developer_options_enabled_message)
    val developerAlreadyEnabledMessage = stringResource(R.string.developer_options_already_enabled_message)

    var showLicenseDialog by remember { mutableStateOf(false) }
    var showUpstreamLicenseDialog by remember { mutableStateOf(false) }

    fun openUrl(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    fun openProjectLink(url: String) {
        if (url.isBlank()) {
            viewModel.emitSnackbar(context.getString(R.string.about_link_pending))
            return
        }
        runCatching { openUrl(url) }
    }

    fun openContactEmail() {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${ProjectLinks.CONTACT_EMAIL}")),
            )
        }
    }

    fun onVersionTapped() {
        val result = DeveloperModeUnlockPolicy.advance(
            currentTapCount = developerTapCount,
            alreadyEnabled = developerOptionsEnabled,
        )
        developerTapCount = result.tapCount
        when (result.feedback) {
            DeveloperUnlockFeedback.NONE -> haptics.selection()
            DeveloperUnlockFeedback.REMAINING_TAPS -> {
                haptics.selection()
                viewModel.emitSnackbar(
                    String.format(developerTapsRemainingFormat, result.remainingTaps),
                )
            }
            DeveloperUnlockFeedback.ENABLED -> {
                haptics.confirm()
                viewModel.settings.setDeveloperOptionsEnabled(true)
                viewModel.emitSnackbar(developerEnabledMessage)
            }
            DeveloperUnlockFeedback.ALREADY_ENABLED -> {
                haptics.selection()
                viewModel.emitSnackbar(developerAlreadyEnabledMessage)
            }
        }
    }

    if (showLicenseDialog) {
        LicenseDialog(onDismiss = { showLicenseDialog = false })
    }

    if (showUpstreamLicenseDialog) {
        UpstreamLicenseDialog(onDismiss = { showUpstreamLicenseDialog = false })
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.about_title),
        onBack = onBack
    ) {
        SettingsGroupColumn {
            // -- App Info --
            SettingsGroup(title = stringResource(R.string.about_info), items = listOf({
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_developer)) },
                    supportingContent = { Text(DEVELOPER_NAME) },
                    leadingContent = { Icon(Icons.Default.Person, contentDescription = null) }
                )
            }, {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_version)) },
                    supportingContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("v$versionName ($versionCode)")
                            Text(
                                text = "·",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // A tappable licence chip that opens the full GPL-3.0 text, not just
                            // a label: the version row says what is licensed, the chip shows the
                            // licence itself.
                            Text(
                                text = stringResource(R.string.about_license_short),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable { showLicenseDialog = true },
                            )
                        }
                    },
                    leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                    modifier = Modifier.clickable(onClick = ::onVersionTapped),
                )
            }, {
                // Project links and a contact route, on their own line under the app info.
                SettingsItem(
                    headlineContent = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AboutLink(stringResource(R.string.about_links_github)) {
                                openProjectLink(ProjectLinks.GITHUB)
                            }
                            AboutLink(stringResource(R.string.about_links_website)) {
                                openProjectLink(ProjectLinks.WEBSITE)
                            }
                            AboutLink(stringResource(R.string.about_links_docs)) {
                                openProjectLink(ProjectLinks.DOCS)
                            }
                        }
                    },
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.about_help_hint),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.clickable(onClick = ::openContactEmail),
                        )
                    },
                    leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                )
            }))

            // -- Open-source licences: fonts, frameworks and libraries with their sources --
            SettingsGroup(title = stringResource(R.string.about_opensource_title), items = listOf({
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_opensource)) },
                    supportingContent = { Text(stringResource(R.string.about_opensource_desc)) },
                    leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
                    trailingContent = {
                        Text(
                            text = "›",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.clickable { onOpenLicenses() },
                )
            }))

            // -- The story: origin, positioning, rebuild, compliance, disclaimer --
            SettingsGroup(
                title = stringResource(R.string.about_story_title),
                items = listOf(
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_origin_title,
                            bodyRes = R.string.about_story_origin_body,
                            icon = Icons.Default.Lightbulb,
                        )
                    },
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_position_title,
                            bodyRes = R.string.about_story_position_body,
                            icon = Icons.Default.Chat,
                        )
                    },
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_rebuild_title,
                            bodyRes = R.string.about_story_rebuild_body,
                            icon = Icons.Default.AutoAwesome,
                        )
                    },
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_compliance_title,
                            bodyRes = R.string.about_story_compliance_body,
                            icon = Icons.Default.VerifiedUser,
                        )
                    },
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_disclaimer_title,
                            bodyRes = R.string.about_story_disclaimer_body,
                            icon = Icons.Default.Warning,
                        )
                    },
                    {
                        StoryBlock(
                            titleRes = R.string.about_story_help_title,
                            bodyRes = R.string.about_story_help_body,
                            icon = Icons.Default.HelpOutline,
                        )
                    },
                ),
            )

            // -- Display preference: hide the "view documentation" affordance across settings --
            SettingsGroup(
                title = stringResource(R.string.about_display_preference),
                items = listOf({
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.hide_documentation)) },
                        supportingContent = { Text(stringResource(R.string.hide_documentation_desc)) },
                        leadingContent = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
                        trailingContent = {
                            Switch(
                                checked = !showDocumentationFab,
                                onCheckedChange = { hide ->
                                    viewModel.settings.setShowDocumentationFab(!hide)
                                },
                            )
                        },
                    )
                }),
            )

            // -- Credits & Origin: GPL-3.0 attribution, kept at the bottom --
            SettingsGroup(title = stringResource(R.string.about_origin_title), items = listOf({
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_origin_statement)) },
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.about_origin_statement_desc),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.Copyright,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }, {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_origin_author)) },
                    supportingContent = { Text("newo-ether") },
                    leadingContent = { Icon(Icons.Default.Person, contentDescription = null) },
                )
            }, {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_origin_repo)) },
                    supportingContent = { Text("github.com/newo-ether/Agora") },
                    leadingContent = { Icon(Icons.Default.Code, contentDescription = null) },
                    trailingContent = {
                        Icon(
                            Icons.Default.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.clickable { openUrl(UPSTREAM_REPO) }
                )
            }, {
                // GPL-3.0 asks a modified version to credit the original author, not just the
                // code repository, so the author's own site is linked alongside the fork source.
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_origin_website)) },
                    supportingContent = { Text("agora.newoether.com") },
                    leadingContent = { Icon(Icons.Default.Language, contentDescription = null) },
                    trailingContent = {
                        Icon(
                            Icons.Default.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.clickable { openUrl(AUTHOR_WEBSITE) }
                )
            }, {
                // GPL-3.0 §5(a): a modified version must state that it was changed and when.
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_origin_changes)) },
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.about_origin_changes_body),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Default.EditNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }, {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.about_license)) },
                    supportingContent = { Text(stringResource(R.string.about_license_desc)) },
                    leadingContent = { Icon(Icons.Default.Policy, contentDescription = null) },
                    trailingContent = {
                        Icon(
                            Icons.Default.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.clickable { showUpstreamLicenseDialog = true }
                )
            }))
        }
    }
}

@Composable
private fun StoryBlock(
    titleRes: Int,
    bodyRes: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    SettingsItem(
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = {
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
    )
}

@Composable
private fun AboutLink(label: String, onClick: () -> Unit) {
    Text(
        text = "$label \u2197",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.iosClickable(onClick = onClick),
    )
}
