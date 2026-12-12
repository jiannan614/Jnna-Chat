package uk.jnna.chat.tunnel

import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.data.TunnelCompatCombo
import uk.jnna.chat.data.TunnelCompatDiagnosis
import uk.jnna.chat.data.TunnelConfigBuilder
import uk.jnna.chat.data.TunnelNode
import uk.jnna.chat.data.TunnelRoutingRule
import uk.jnna.chat.di.ProxySettingsSynchronizer
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** 45: what one compatibility combination produced, kept so the diagnostics export can list all six. */
data class ComboOutcome(val reachable: Boolean, val detail: String)

/**
 * T-E4: start a node, point this app's HTTP client at it, and get out of the way.
 *
 * The contract is **fail to direct**: every failure path ends with the engine stopped and the proxy
 * slot handed back to the manual settings, so a node that cannot connect leaves the app exactly as
 * it was before the user tapped "enable". The alternative — leaving a dead SOCKS listener in place —
 * turns "my node is wrong" into "the app cannot reach the internet", which is the one failure users
 * cannot diagnose.
 *
 * There is no `VpnService` and no TUN device anywhere in this path (决定 Z, §10.6 R3): the engine
 * only opens a loopback SOCKS listener and this app's own requests are pointed at it. No other app's
 * traffic is touched and no permission beyond the network is needed.
 *
 * Nothing here logs: the state carries the reason the UI shows, and a log line that only exists in
 * debug builds would be the only record of a failure on a release device.
 */
class TunnelEngineController(
    private val engineFactory: () -> TunnelEngine,
    /**
     * 48: the tunnel endpoint is handed to the per-provider router, not to a global proxy slot.
     *
     * Until 47 this hook wrote into `HttpClient`'s single proxy configuration, which the base client
     * read for every request — so a provider set to 直连 still left through the tunnel. The slot is
     * gone; `ProviderRoutingPolicy.defaultRoute()` and the explicit per-provider choice are what put
     * traffic on the tunnel now.
     */
    private val applyProxy: (HttpClient.ProxyConfig?) -> Unit = HttpClient::setTunnelProxy,
    /** Kept so a caller can react to the tunnel ending; no proxy slot is handed back any more. */
    private val restoreProxy: () -> Unit = { applyProxy(null) },
    /**
     * 47: the on-disk crash and stage evidence, as a ready-made section.
     *
     * A lambda rather than a directory because this class is deliberately Android-free — its unit
     * tests build it with two lambdas and no `Context`. The default produces nothing, so an export
     * from a test or from a build without the evidence files reads exactly as it did in 46.
     */
    private val crashEvidence: () -> String = { "" },
) {

    @Volatile
    private var engine: TunnelEngine? = null

    @Volatile
    var state: TunnelState = TunnelState.Off
        private set

    /** The exact config handed to the engine, kept for the redacted export (2026-12-11, 43). */
    @Volatile
    private var lastConfig: String? = null

    @Volatile
    private var lastPort: Int? = null

    /** 45: what the running (or last attempted) tunnel was asked to do, so a self-test can rebuild it. */
    @Volatile
    private var activeNode: TunnelNode? = null

    @Volatile
    private var activeRules: List<TunnelRoutingRule> = emptyList()

    @Volatile
    private var activeCompat: TunnelCompatCombo? = null

    @Volatile
    private var activeDirectDomains: List<String> = emptyList()

    /** One row per combination tried; the export prints them in matrix order. */
    private val comboOutcomes = ConcurrentHashMap<String, ComboOutcome>()

    /**
     * Latest self-test, so the page can show it without running the probe again on recomposition.
     */
    @Volatile
    var lastProbe: TunnelProbe.Outcome? = null
        private set

    /** Runs the SOCKS self-test against the running listener; null when nothing is running. */
    fun probe(timeoutMillis: Int = 8_000): TunnelProbe.Outcome? {
        val port = (state as? TunnelState.Running)?.port ?: lastPort ?: return null
        val outcome = TunnelProbe.run(localPort = port, timeoutMillis = timeoutMillis)
        TunnelLogBuffer.record("probe: " + describeProbe(outcome))
        lastProbe = outcome
        return outcome
    }

    /** The six results so far, keyed by [TunnelCompatCombo.id]; a recomposition reads this. */
    fun comboOutcomes(): Map<String, ComboOutcome> = comboOutcomes.toMap()

    /** One sentence for the whole matrix, from [TunnelCompatDiagnosis]. */
    fun comboVerdict(): String = TunnelCompatDiagnosis.verdict(
        comboOutcomes.mapValues { (_, outcome) -> outcome.reachable },
    )

    /**
     * 45: dials [node] once with one combination and reports what happened.
     *
     * This starts a **separate** engine on its own port rather than reconfiguring the live one: the
     * running tunnel may be carrying a conversation, and a diagnostic must not be able to end it. If
     * one was running it is stopped for the duration and then restored with the exact node, rules and
     * combination it had — a self-test must never cost the user their session.
     */
    fun selfTestCombo(
        node: TunnelNode,
        combo: TunnelCompatCombo,
        rules: List<TunnelRoutingRule> = emptyList(),
        directDomains: List<String> = emptyList(),
    ): ComboOutcome {
        val wasRunning = state is TunnelState.Running
        val previousNode = activeNode
        val previousCompat = activeCompat
        val previousRules = activeRules
        val previousDirect = activeDirectDomains
        stopEngine()
        val outcome = runComboOnce(node, rules, combo, directDomains)
        comboOutcomes[combo.id] = outcome
        if (wasRunning && previousNode != null) {
            enable(previousNode, previousRules, previousCompat, previousDirect)
        } else {
            runCatching { restoreProxy() }
            state = TunnelState.Off
        }
        return outcome
    }

    private fun runComboOnce(
        node: TunnelNode,
        rules: List<TunnelRoutingRule>,
        combo: TunnelCompatCombo,
        directDomains: List<String>,
    ): ComboOutcome {
        val port = freePort() ?: return ComboOutcome(false, "本地端口不可用")
        val config = runCatching {
            TunnelConfigBuilder.build(node, port, rules, combo, directDomains)
        }.getOrElse { return ComboOutcome(false, "配置生成失败：" + (it.message ?: "未知")) }
        TunnelLogBuffer.clear()
        TunnelLogBuffer.setSecrets(listOf(node.host, node.credential, node.publicKey, node.shortId))
        val started = runCatching {
            engineFactory().also { it.start(config) }
        }.getOrElse { return ComboOutcome(false, "引擎启动失败：" + (it.message ?: "未知")) }
        val outcome = try {
            val probe = TunnelProbe.run(localPort = port, timeoutMillis = 12_000)
            ComboOutcome(probe is TunnelProbe.Outcome.Reachable, describeProbe(probe))
        } finally {
            runCatching { started.stop() }
        }
        // `reality verification failed` only ever appears in the engine's own log, never in the SOCKS
        // reply, so the last handshake-shaped line is folded into the row the user reads.
        val engineLine = TunnelLogBuffer.snapshot().lastOrNull { line ->
            line.contains("reality", ignoreCase = true) ||
                line.contains("handshake", ignoreCase = true) ||
                line.contains("tls", ignoreCase = true)
        }
        return if (engineLine.isNullOrBlank()) {
            outcome
        } else {
            outcome.copy(detail = outcome.detail + "；引擎：" + engineLine.trim())
        }
    }

    /**
     * The text behind "复制诊断信息": state, the redacted config the engine was actually given, and     * the engine's own last log lines. Redaction happens in [TunnelLogBuffer] and
     * [TunnelConfigRedactor], so this method never has to know what a secret looks like.
     *
     * The whole document goes through the redactor one last time on the way out (44). The first
     * version printed `state=$state`, and a `Running` state carries the node key — which is the
     * server address plus the uuid — straight into the first line of an "已脱敏" export. Composition
     * is exactly where that class of leak reappears, so every line, including the ones this file
     * writes itself, passes the same filter instead of being trusted by origin.
     */
    fun diagnosticsText(): String = buildString {
        appendLine("Jnna 隧道诊断信息")
        appendLine("state=" + describeState())
        appendLine("port=${(state as? TunnelState.Running)?.port ?: lastPort ?: "-"}")
        // 44: which platform-side combination this build actually ran, so a device log identifies the
        // arm of the bind experiment it belongs to without anyone having to read the source.
        appendLine("platform=control:noop monitor:default-network auto-binding:off")
        // 48: whether the "was on last time" restoration ran, and how it ended. Without this line a
        // user reporting "it does not come back by itself" gives support nothing to look at.
        appendLine("auto-start=" + uk.jnna.chat.tunnel.TunnelAutoStartStatus.failure.value.orEmpty()
            .ifBlank { "ok(无失败记录)" })
        appendLine("compat=" + (activeCompat?.let { it.display } ?: "node-default"))
        lastProbe?.let { appendLine("probe=" + describeProbe(it)) }
        appendLine()
        appendLine("== 兼容组合自检（6 种）==")
        val outcomes = comboOutcomes
        if (outcomes.isEmpty()) {
            appendLine("(尚未自检)")
        } else {
            TunnelCompatCombo.matrix().forEach { combo ->
                val outcome = outcomes[combo.id]
                appendLine("${combo.display} → " + (outcome?.detail ?: "(未试)"))
            }
            appendLine("结论：" + comboVerdict())
        }
        appendLine()
        appendLine("== 实际下发的配置（已脱敏）==")
        appendLine(lastConfig?.let(TunnelConfigRedactor::redact) ?: "(尚未生成配置)")
        appendLine()
        appendLine("== 引擎日志（已脱敏，最近 ${TunnelLogBuffer.size()} 行）==")
        val lines = TunnelLogBuffer.snapshot()
        if (lines.isEmpty()) appendLine("(无日志)") else lines.forEach(::appendLine)
        // 48: the observation this batch was asked for — every provider request with the exit it really used,
        // so "设了直连却还能连上" can be checked against the log instead of argued about.
        appendLine()
        appendLine(runCatching { uk.jnna.chat.api.ProviderEgressLog.diagnosticsSection() }.getOrDefault(""))
        // 47: appended last, and only when there is something to say. A native abort leaves no
        // controller state at all — this section is what survives it.
        val evidence = runCatching { crashEvidence() }.getOrDefault("")
        if (evidence.isNotBlank()) {
            appendLine()
            appendLine(evidence)
        }
    }.trimEnd().let(TunnelLogBuffer::redactForExport)

    /**
     * The state without its identifying payload: [TunnelState.Running] holds the node key and the
     * display name, neither of which belongs in a paste-ready failure report.
     */
    private fun describeState(): String = when (val current = state) {
        TunnelState.Off -> "off"
        TunnelState.Starting -> "starting"
        is TunnelState.Running -> "running port=${current.port}"
        is TunnelState.Failed -> "failed: ${current.reason}"
    }

    private fun describeProbe(outcome: TunnelProbe.Outcome): String = when (outcome) {
        is TunnelProbe.Outcome.Reachable ->
            "成功 ${outcome.host}:${outcome.port}（${outcome.elapsedMs}ms）"
        is TunnelProbe.Outcome.SocksReply ->
            "失败 reply=${outcome.code} ${outcome.description}"
        is TunnelProbe.Outcome.ListenerUnavailable ->
            "本地端口不可用：${outcome.reason}"
    }

    /**
     * Starts [node] with [rules] and switches this app's requests onto it.
     *
     * @return the running state, or the failure that left the app on its previous route.
     */
    fun enable(
        node: TunnelNode,
        rules: List<TunnelRoutingRule>,
        compat: TunnelCompatCombo? = null,
        directDomains: List<String> = emptyList(),
    ): TunnelState {
        // One node at a time: two engines would fight over the single proxy slot in HttpClient, and
        // "which node am I actually on" is not a question the UI could answer afterwards. The
        // previous engine is stopped without restoring the manual proxy, because the next few lines
        // either apply the new one or restore it themselves.
        stopEngine()
        state = TunnelState.Starting
        // A fresh attempt starts from a fresh log: the previous node's failures would otherwise be
        // read as this node's, which is worse than no log at all.
        TunnelLogBuffer.clear()
        TunnelLogBuffer.setSecrets(
            listOf(node.host, node.credential, node.publicKey, node.shortId),
        )
        TunnelLogBuffer.record("controller: starting ${node.name} type=${node.type} port=${node.port}")

        val port = freePort() ?: return fail("No free local port")
        // A transport this build cannot carry is refused out loud (P0-2). Generating the config
        // anyway drops the transport block and dials plain TCP, so the engine starts, the UI says
        // "running", and every request through it fails — a silent downgrade that reads as "the
        // node is broken" instead of "this build cannot do QUIC".
        if (!TunnelConfigBuilder.carriesTransport(node.transport)) {
            return fail("This build does not include ${node.transport} transport")
        }
        val config = runCatching { TunnelConfigBuilder.build(node, port, rules, compat, directDomains) }
            .getOrElse { return fail("Config error: ${it.message}") }
        lastConfig = config
        lastPort = port
        lastProbe = null
        activeNode = node
        activeRules = rules
        activeCompat = compat
        activeDirectDomains = directDomains

        val started = runCatching {
            val instance = engineFactory()
            instance.start(config)
            instance
        }.getOrElse { failure ->
            // The one failure the user cannot act on is "this device cannot run the engine at all";
            // everything else is shown as the engine reported it.
            if (failure is TunnelUnavailableException) return fail(TunnelFailure.UNSUPPORTED_ABI)
            return fail(failure.message ?: "Engine failed to start")
        }

        // The engine is up but nothing is routed through it yet; if that hand-off fails the engine
        // must be rolled back rather than left listening for nobody. 48: this publishes the loopback
        // SOCKS endpoint the tunnel egress dials — it does not touch any global proxy setting.
        val applied = runCatching {
            applyProxy(
                HttpClient.ProxyConfig(
                    type = HttpClient.ProxyType.SOCKS,
                    host = "127.0.0.1",
                    port = port,
                    bypass = ProxySettingsSynchronizer.MANDATORY_BYPASS,
                ),
            )
        }
        if (applied.isFailure) {
            runCatching { started.stop() }
            return fail("Could not route requests through the tunnel")
        }

        uk.jnna.chat.data.ProviderRoutingPolicy.updateTunnelReady(true)

        engine = started
        state = TunnelState.Running(node.dedupeKey, node.name, port)
        TunnelLogBuffer.record("controller: running port=$port")
        return state
    }

    /** Stops the engine and hands the proxy slot back to the manual settings. */
    fun disable() {
        stopEngine()
        runCatching { restoreProxy() }
        state = TunnelState.Off
    }

    private fun stopEngine() {
        engine?.let { runCatching { it.stop() } }
        engine = null
        // No engine means no tunnel: clear the routing endpoint and mark the tunnel down, so a
        // switched-on provider fails loudly instead of quietly going direct.
        HttpClient.setTunnelProxy(null)
        uk.jnna.chat.data.ProviderRoutingPolicy.updateTunnelReady(false)
    }

    private fun fail(reason: String): TunnelState {
        TunnelLogBuffer.record("controller: failed $reason")
        stopEngine()
        runCatching { restoreProxy() }
        return TunnelState.Failed(reason).also { state = it }
    }

    private companion object {
        /**
         * Asks the OS for a free port by binding one and letting go.
         *
         * There is a race here in principle (the port could be taken between closing and the engine
         * binding it), and it is accepted deliberately: a fixed port would collide with whatever the
         * user already runs — including a real proxy client on 7890 — and failing to *start* is
         * visible, whereas failing to *connect later* is not.
         */
        fun freePort(): Int? = runCatching {
            ServerSocket(0).use { it.localPort }
        }.getOrNull()
    }
}
