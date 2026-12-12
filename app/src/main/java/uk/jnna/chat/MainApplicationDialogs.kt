package uk.jnna.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.jnna.chat.data.SettingsManager
import uk.jnna.chat.util.CrashReporter
import uk.jnna.chat.viewmodel.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jnna.chat.ui.theme.AgoraDialog

/**
 * App-level dialogs.
 *
 * Upstream hosted three of them: an update prompt (polled the original author's GitHub releases),
 * an opt-in rating form (POSTed to the original author's server) and an opt-in crash uploader
 * (POSTed to the same server). This build keeps only what works fully offline: a local crash
 * notice whose report never leaves the device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainApplicationDialogs(
    viewModel: ChatViewModel,
    settingsManager: SettingsManager,
    snackbarHostState: SnackbarHostState,
    snackbarVersionState: MutableIntState,
) {
    // Retained so the existing call site keeps a stable signature; the offline build has no
    // snackbar-driven submission feedback any more.
    @Suppress("UNUSED_VARIABLE")
    val snackbarVersion = snackbarVersionState.value

    // Crash report — read locally on the first launch after an unexpected exit. Nothing is sent
    // anywhere: the report stays in app-private storage until the user dismisses it.
    val crashContext = LocalContext.current
    var pendingCrash by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        pendingCrash = withContext(Dispatchers.IO) {
            CrashReporter.pendingReport(crashContext)?.let { report ->
                val trace = runCatching {
                    org.json.JSONObject(report).optString("trace", "")
                }.getOrDefault("")
                report to trace
            }
        }
    }

    fun dismissPendingCrash() {
        pendingCrash = null
        scope.launch(Dispatchers.IO) { CrashReporter.clear(crashContext) }
    }

    pendingCrash?.let { (_, trace) ->
        AgoraDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = ::dismissPendingCrash,
            icon = { Icon(Icons.Default.BugReport, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.crash_title), fontWeight = FontWeight.Bold) },
            text = {
                val clipboard = LocalClipboardManager.current
                Column {
                    Text(
                        stringResource(R.string.crash_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(14.dp))
                    // Privacy reassurance as a distinct fine-print block, not just smaller text.
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                null,
                                modifier = Modifier.size(15.dp).padding(top = 1.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(R.string.crash_local_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (trace.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(R.string.crash_log_label),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(trace)) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    stringResource(R.string.copy),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.heightIn(max = 200.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = viewModel.displayText(trace),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily(Font(R.font.jetbrains_mono_regular)),
                                        lineHeight = 16.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = ::dismissPendingCrash) {
                    Text(stringResource(R.string.ok))
                }
            },
        )
    }

    // 48: the tunnel that was on last time did not come back. A tunnel that is silently missing is
    // worse for the user than one that says why, so this is a real dialog rather than a log line.
    val autoStartFailure by uk.jnna.chat.tunnel.TunnelAutoStartStatus.failure.collectAsState()
    autoStartFailure?.let { reason ->
        AgoraDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { uk.jnna.chat.tunnel.TunnelAutoStartStatus.clear() },
            title = {
                Text(stringResource(R.string.proxy_auto_start_failed_title), fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            confirmButton = {
                TextButton(onClick = { uk.jnna.chat.tunnel.TunnelAutoStartStatus.clear() }) {
                    Text(stringResource(R.string.ok))
                }
            },
        )
    }
}
