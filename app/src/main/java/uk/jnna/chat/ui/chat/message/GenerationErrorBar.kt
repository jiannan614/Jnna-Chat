package uk.jnna.chat.ui.chat.message

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.api.ProviderErrorDiagnostics
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.ui.chat.StreamingTailAnchorHeight
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.util.NoAutoScrollSelectionContainer
import uk.jnna.chat.viewmodel.exitLabel
import uk.jnna.chat.viewmodel.normalizePersistedGenerationErrorText

/** Shared neutral text presentation for terminal generation information. */
@Composable
internal fun GenerationTerminalText(
    text: String,
    modifier: Modifier = Modifier,
    selectable: Boolean = false,
    fillWidth: Boolean = false,
    normalizeError: Boolean = false,
) {
    val context = LocalContext.current
    val displayText = if (normalizeError) {
        normalizePersistedGenerationErrorText(context, text)
    } else {
        text
    }
    val textContent: @Composable () -> Unit = {
        Text(
            text = displayText,
            style = ChatType.body,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
    }
    Box(
        modifier = Modifier
            .heightIn(min = StreamingTailAnchorHeight)
            .then(modifier)
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
    ) {
        if (selectable) {
            NoAutoScrollSelectionContainer {
                textContent()
            }
        } else {
            textContent()
        }
    }
}

/**
 * 49: the failure line, and the way to hand it to support.
 *
 * The sentence is human ([uk.jnna.chat.viewmodel.localizedGenerationError]); the raw status code and
 * the provider's own words live behind 「复制诊断信息」, where a credential-scrubbed copy is built.
 * Both halves matter: a code on screen explains nothing, and a code nobody can report fixes nothing.
 */
@Composable
internal fun GenerationErrorBar(
    errorText: String,
    modifier: Modifier = Modifier,
    precededByCard: Boolean = false,
    topPadding: Dp = if (precededByCard) 12.dp else 8.dp,
    provider: String? = null,
    egress: ProviderRoute? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = topPadding,
                bottom = 4.dp,
            ),
    ) {
        GenerationTerminalText(
            text = errorText,
            selectable = true,
            fillWidth = true,
            normalizeError = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                onClick = {
                    val diagnostics = buildErrorDiagnostics(
                        context = context,
                        provider = provider,
                        egress = egress,
                        errorText = errorText,
                    )
                    clipboard.setText(AnnotatedString(diagnostics))
                    scope.launch {
                        Toast.makeText(context, R.string.generation_error_diag_copied, Toast.LENGTH_SHORT).show()
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.generation_error_copy_diagnostics),
                    style = ChatType.body.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/**
 * The block 「复制诊断信息」 puts on the clipboard: who, which exit, which code, and the provider's
 * own sentence — never a key. Provider and exit can be absent (an old row, a request that never made
 * it to the routing layer); the code is parsed back out of the persisted line.
 */
internal fun buildErrorDiagnostics(
    context: Context,
    provider: String?,
    egress: ProviderRoute?,
    errorText: String,
): String {
    val unknown = context.getString(R.string.generation_error_diag_unknown)
    val statusCode = ProviderErrorDiagnostics.statusCodeOf(errorText)
    return buildString {
        appendLine(context.getString(R.string.generation_error_diag_title))
        appendLine(
            context.getString(
                R.string.generation_error_diag_provider,
                provider?.takeIf(String::isNotBlank) ?: unknown,
            ),
        )
        if (egress != null) {
            appendLine(
                context.getString(
                    R.string.generation_error_diag_exit,
                    exitLabel(context, egress),
                ),
            )
        }
        appendLine(
            context.getString(
                R.string.generation_error_diag_status,
                statusCode?.toString() ?: unknown,
            ),
        )
        appendLine(
            context.getString(
                R.string.generation_error_diag_detail,
                ProviderErrorDiagnostics.scrub(errorText.trim()),
            ),
        )
    }.trimEnd()
}

@Composable
internal fun StoppedGenerationBar(
    precededByCard: Boolean = false,
) {
    GenerationTerminalText(
        text = stringResource(R.string.generation_stopped),
        modifier = Modifier.padding(
            top = if (precededByCard) 12.dp else 8.dp,
        ),
    )
}
