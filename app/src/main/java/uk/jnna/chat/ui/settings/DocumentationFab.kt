package uk.jnna.chat.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import uk.jnna.chat.R

/**
 * Help affordance for settings pages.
 *
 * Upstream opened a Markdown page on the original author's GitHub Pages site, which documented the
 * upstream feature set rather than this fork, so the button used to explain that no manual shipped.
 * The manual now lives on this project's own site.
 *
 * Each settings page passes its own slug (`provider.md`, `models.md`, `generation.md`, …); the slug
 * without the extension is handed to the site's `/settings/<name>` route, which 302s to the page
 * that actually covers that topic. Keeping the mapping on the server means the app does not have to
 * know how the manual is organised today, or be rebuilt when it is reorganised.
 */
@Composable
fun DocumentationFab(
    docPath: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val slug = docPath.substringBeforeLast('.').ifBlank { "intro" }

    AnimatedActionFab(
        label = stringResource(R.string.documentation),
        icon = Icons.AutoMirrored.Filled.MenuBook,
        onClick = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("${ProjectLinks.WEBSITE}/settings/$slug")),
                )
            }
        },
        modifier = modifier,
    )
}
