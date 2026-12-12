package uk.jnna.chat.tunnel

import android.content.Context
import kotlinx.coroutines.flow.first
import uk.jnna.chat.data.StartupAutoEnableStore
import uk.jnna.chat.data.TunnelNodeStore
import uk.jnna.chat.data.TunnelSelectionStore
import uk.jnna.chat.util.CrashReporter
import uk.jnna.chat.util.DebugLog

/**
 * 48: "上次开着，这次也要开着" — without the user having to press the node again.
 *
 * The remembered state is [TunnelSelectionStore.selectedKey], which is written when a node starts and
 * cleared when the tunnel is turned off, so it means exactly "the tunnel was on when this process
 * died" and never "a node is merely selected".
 *
 * Two rules:
 *
 *  - **Nothing silent.** A start that fails leaves its reason in [TunnelAutoStartStatus], which the
 *    first screen shows as a dialog and the diagnostics export prints. A tunnel that quietly is not
 *    there is worse than one that says why.
 *  - **Never during a first run.** No remembered node and no switch means nothing happens at all.
 */
object TunnelAutoStartStatus {

    /** Set when an automatic start was attempted and failed; shown once, then cleared by the UI. */
    val failure = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Set when an automatic start succeeded, so the UI can say so instead of looking idle. */
    val startedNode = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun clear() {
        failure.value = null
        startedNode.value = null
    }
}

class TunnelAutoStart(
    private val context: Context,
    private val autoEnable: StartupAutoEnableStore,
    private val nodes: TunnelNodeStore,
    private val selection: TunnelSelectionStore,
    private val controller: TunnelEngineController,
) {

    /**
     * Runs once per process. Safe to call from a background scope: the engine start already happens
     * off the main thread, and every failure is turned into a sentence rather than an exception.
     */
    suspend fun runIfNeeded() {
        val enabled = runCatching { autoEnable.enabledNow() }.getOrDefault(true)
        if (!enabled) {
            TunnelLogBuffer.record("auto-start: off by setting")
            return
        }
        // Already running (e.g. the user opened the page while this was queueing): do nothing.
        if (controller.state is TunnelState.Running) return
        val key = runCatching { selection.selectedKeyNow() }.getOrNull()
        if (key.isNullOrBlank()) {
            TunnelLogBuffer.record("auto-start: no tunnel was on last time")
            return
        }
        val node = runCatching { nodes.nodesNow() }.getOrNull()?.firstOrNull { it.dedupeKey == key }
        if (node == null) {
            // The node was deleted between runs: say so instead of pretending the tunnel is starting.
            TunnelAutoStartStatus.failure.value = "上次用的节点已经不在了，重新选一个节点即可。"
            TunnelLogBuffer.record("auto-start: remembered node missing")
            return
        }
        CrashReporter.note("tunnel:auto-start ${node.name}")
        TunnelLogBuffer.record("auto-start: starting ${node.name}")
        val result = runCatching { controller.enable(node, emptyList()) }
            .getOrElse { failure ->
                DebugLog.e("TunnelAutoStart", "auto start threw", failure)
                TunnelState.Failed(failure.message ?: "自动开启失败")
            }
        when (result) {
            is TunnelState.Running -> {
                TunnelAutoStartStatus.startedNode.value = node.name
                TunnelLogBuffer.record("auto-start: running on port ${result.port}")
            }
            is TunnelState.Failed -> {
                // 48: never silent. The reason is kept for the dialog and for the export.
                val reason = when (result.reason) {
                    TunnelFailure.UNSUPPORTED_ABI -> "这台设备无法运行内置隧道（缺少 arm64 支持）。"
                    else -> result.reason
                }
                TunnelAutoStartStatus.failure.value = "上次用着的隧道这次没连上：$reason"
                TunnelLogBuffer.record("auto-start: failed $reason")
                CrashReporter.note("tunnel:auto-start failed $reason")
            }
            else -> Unit
        }
    }
}
