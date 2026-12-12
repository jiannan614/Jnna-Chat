package uk.jnna.chat.tunnel

import android.content.Context

/**
 * Diagnostics of the running node, or null when no node is up.
 *
 * Callers that surface a failure which may be the tunnel's fault (a model refresh failing with the
 * proxy's own English text, 2026-12-11 §四) append this to what the user copies out. It is null rather
 * than empty so callers can leave their text untouched when the tunnel is not part of the question.
 */
fun tunnelDiagnosticsIfRunning(context: Context): String? {
    val engine = TunnelEngineProvider.get(context)
    return if (engine.state is TunnelState.Running) engine.diagnosticsText() else null
}
