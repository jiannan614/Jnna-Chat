package uk.jnna.chat.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.motion.iosClickable

/**
 * Open-source licences, reachable from About.
 *
 * Hand-maintained on purpose: the list is short, every entry is a deliberate inclusion, and the
 * licence *obligations* (attribution for OFL fonts, the MiSans notice requirement) are
 * compliance statements — not something a generated dependency dump should silently reorder.
 * This list covers third-party components only: the app's own GPL-3.0 full text lives behind
 * the licence entry on the About page, so there is no "this application" row here. When a
 * dependency with a copyleft or attribution requirement is added, add it here and to
 * `NOTICE.md` §5 in the same change.
 *
 * Reconciled against `app/build.gradle.kts` + `gradle/libs.versions.toml` on 2026-12-11: every
 * `implementation(...)` runtime dependency is represented here, including the `libs/libbox.aar`
 * tunnel engine (GPL-3.0, full text in `assets/licenses/LICENSE-GPL-3.0.txt`) and the copyleft
 * JLaTeXMath (GPL-2.0-or-later).
 */
internal data class OpenSourceComponent(
    val name: String,
    val scopeRes: Int,
    val license: String,
    val url: String,
    val icon: ImageVector,
)

private val components = listOf(
    OpenSourceComponent(
        name = "Inter",
        scopeRes = R.string.licenses_scope_typeface,
        license = "SIL Open Font License 1.1",
        url = "https://github.com/rsms/inter",
        icon = Icons.Default.Palette,
    ),
    OpenSourceComponent(
        name = "MiSans",
        scopeRes = R.string.licenses_scope_typeface,
        license = "MiSans Font License (Xiaomi, free commercial use)",
        url = "https://hyperos.mi.com/font",
        icon = Icons.Default.Palette,
    ),
    OpenSourceComponent(
        name = "JetBrains Mono",
        scopeRes = R.string.licenses_scope_typeface,
        license = "SIL Open Font License 1.1",
        url = "https://github.com/JetBrains/JetBrainsMono",
        icon = Icons.Default.Palette,
    ),
    OpenSourceComponent(
        name = "Great Vibes",
        scopeRes = R.string.licenses_scope_typeface,
        license = "SIL Open Font License 1.1",
        url = "https://github.com/googlefonts/great-vibes",
        icon = Icons.Default.Palette,
    ),
    OpenSourceComponent(
        name = "AndroidX · Jetpack Compose · Material 3",
        scopeRes = R.string.licenses_scope_ui,
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack",
        icon = Icons.Default.Widgets,
    ),
    OpenSourceComponent(
        name = "Kotlin · Coroutines · Serialization",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://kotlinlang.org",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Room",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://developer.android.com/room",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "OkHttp · Okio",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://square.github.io/okhttp",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Coil",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://github.com/coil-kt/coil",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "BouncyCastle",
        scopeRes = R.string.licenses_scope_library,
        license = "MIT License",
        url = "https://www.bouncycastle.org",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Lobe Icons",
        scopeRes = R.string.licenses_scope_icons,
        license = "MIT License",
        url = "https://github.com/lobehub/lobe-icons",
        icon = Icons.Default.Widgets,
    ),
    OpenSourceComponent(
        name = "sing-box / libbox",
        scopeRes = R.string.licenses_scope_library,
        license = "GNU GPL-3.0 (built from source at tag v1.12.9; full text shipped in assets/licenses)",
        url = "https://github.com/SagerNet/sing-box",
        icon = Icons.Default.Widgets,
    ),
    OpenSourceComponent(
        name = "Media3 · ExoPlayer",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://github.com/androidx/media",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "CameraX",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://developer.android.com/media/camera/camerax",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "WorkManager · DataStore · Navigation",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://developer.android.com/jetpack/androidx",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Ktor (server)",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://ktor.io",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Lottie",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://github.com/airbnb/lottie-android",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "multiplatform-markdown-renderer · JetBrains markdown",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://github.com/mikepenz/multiplatform-markdown-renderer",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Material Color Utilities (MaterialKolor)",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://github.com/jordond/materialkolor",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "JSch (mwiede fork)",
        scopeRes = R.string.licenses_scope_library,
        license = "BSD 3-Clause",
        url = "https://github.com/mwiede/jsch",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "Apache Commons Compress",
        scopeRes = R.string.licenses_scope_library,
        license = "Apache License 2.0",
        url = "https://commons.apache.org/proper/commons-compress/",
        icon = Icons.Default.Code,
    ),
    OpenSourceComponent(
        name = "JLaTeXMath",
        scopeRes = R.string.licenses_scope_library,
        license = "GNU GPL-2.0-or-later",
        url = "https://github.com/opencollab/jlatexmath",
        icon = Icons.Default.Code,
    ),
)

@Composable
internal fun OpenSourceLicensesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    CollapsingSettingsScaffold(
        title = stringResource(R.string.licenses_title),
        onBack = onBack,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.licenses_title),
                items = listOf({
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.licenses_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.licenses_full_text_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                }),
            )
            SettingsGroup(
                title = stringResource(R.string.about_opensource_title),
                items = components.map { component ->
                    {
                        SettingsItem(
                            headlineContent = {
                                Text(
                                    text = component.name,
                                    fontWeight = FontWeight.Medium,
                                )
                            },
                            supportingContent = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(component.scopeRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "·",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = component.license,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            leadingContent = {
                                Icon(
                                    component.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                )
                            },
                            trailingContent = {
                                Text(
                                    text = "↗",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            modifier = Modifier.clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(component.url)))
                                }
                            },
                        )
                    }
                },
            )
        }
    }
}
