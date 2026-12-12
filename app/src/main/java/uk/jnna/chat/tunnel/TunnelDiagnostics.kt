package uk.jnna.chat.tunnel

import android.content.Context

/**
 * Diagnostics to append when a failure may be the tunnel's fault, or null when there is nothing to say.
 *
 * Callers that surface a failure which may be the tunnel's fault (a model refresh failing with the
 * proxy's own English text, 2026-12-11 §四) append this to what the user copies out.
 *
 * **51: a running node is no longer a precondition.** The routing log is built from the routing table
 * and the per-request egress ring buffer, and the question it answers — 这家的请求到底按哪条路走，
 * 我选的那个出口为什么没生效 — is asked most often when no node is up: the tunnel failed to start, or
 * the provider was left unset and the request went direct. Gating the whole section on
 * [TunnelState.Running] meant the one export that could answer it came back empty.
 */
fun tunnelDiagnosticsIfRunning(context: Context): String? {
    val engine = TunnelEngineProvider.get(context)
    if (engine.state is TunnelState.Running) return engine.diagnosticsText()
    val routing = runCatching { uk.jnna.chat.api.ProviderEgressLog.diagnosticsSection() }.getOrNull()
    return routing?.takeIf { it.isNotBlank() }
}
