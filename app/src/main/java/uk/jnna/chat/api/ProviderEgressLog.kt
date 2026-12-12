package uk.jnna.chat.api

import uk.jnna.chat.data.EgressDecision
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy

/**
 * 48: which way each provider's requests actually left, in the order they left.
 *
 * The 47 report could say "the tunnel is up" and nothing else, so a provider set to 直连 that still
 * reached Google looked exactly like a working setting. This is the missing observation: the routing
 * decision is written down at the moment [HttpClient.callFactoryFor] picks a client, with the provider
 * name, the route, whether the route was the user's choice, and the endpoint that will carry it.
 *
 * It is a bounded ring buffer of coarse facts — provider name, route, port — no hostnames of
 * destinations and no payloads, so it can be exported with 「复制诊断信息」 without redaction work.
 */
object ProviderEgressLog {

    const val MAX_ENTRIES = 40

    data class Entry(
        val atMillis: Long,
        val provider: String,
        val route: ProviderRoute,
        val explicit: Boolean,
        val endpoint: String,
        val detail: String,
        /** The routing key the runtime name resolved to — the thing a stored choice is looked up by. */
        val key: String = "",
        /** What is stored under that key, or null when nothing is. */
        val storedMode: ProviderRoute? = null,
        /** False when the name itself is unknown, so no stored choice could ever be found. */
        val identityFound: Boolean = false,
    ) {
        /**
         * `Gemini (Google) → 走隧道（127.0.0.1:41234）· 键 custom:custom-provider-…（登记）· 存储 隧道 · 按这家供应商的选择`
         *
         * Name, key, stored mode and the egress come out in one line so a mismatch is visible without
         * cross-referencing two exports: if 存储 says 隧道 while 出口 says 直连, or the key says
         * `preset:` while the app runs a `custom:` instance, that line is the whole diagnosis.
         */
        fun line(): String {
            val routeText = routeTextOf(route)
            val endpointText = endpoint.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
            val keyText = key.takeIf { it.isNotBlank() } ?: "(空)"
            val registered = if (identityFound) "登记" else "未登记"
            val storedText = storedMode?.let(::routeTextOfShort) ?: "未设置"
            return "$provider → $routeText$endpointText · 键 $keyText（$registered）· 存储 $storedText · $detail"
        }
    }

    private val entries = ArrayDeque<Entry>()

    private fun routeTextOf(route: ProviderRoute): String = when (route) {
        ProviderRoute.DIRECT -> "直连"
        ProviderRoute.TUNNEL -> "走隧道"
        ProviderRoute.LOCAL_PROXY -> "走本地代理"
    }

    private fun routeTextOfShort(route: ProviderRoute): String = when (route) {
        ProviderRoute.DIRECT -> "直连"
        ProviderRoute.TUNNEL -> "隧道"
        ProviderRoute.LOCAL_PROXY -> "本地代理"
    }

    @Synchronized
    fun record(decision: EgressDecision, endpoint: String) {
        entries.addLast(
            Entry(
                atMillis = System.currentTimeMillis(),
                provider = decision.provider,
                route = decision.route,
                explicit = decision.explicit,
                endpoint = endpoint,
                detail = decision.detail,
                key = decision.key,
                storedMode = decision.storedMode,
                identityFound = decision.identityFound,
            ),
        )
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    /** Records a decision that could not be made (an unavailable egress), so the failure is visible. */
    @Synchronized
    fun recordFailure(provider: String, reason: String) {
        entries.addLast(
            Entry(
                atMillis = System.currentTimeMillis(),
                provider = provider.ifBlank { "(未命名请求)" },
                route = ProviderRoute.DIRECT,
                explicit = true,
                endpoint = "",
                detail = "出口不可用：" + reason,
            ),
        )
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    /**
     * 49: the exit the most recent request of [provider] used, or null when it never made one.
     *
     * Used when a failure is turned into a sentence: a timeout through the tunnel and a timeout over
     * a direct connection need different advice, and only the log knows which one happened.
     */
    @Synchronized
    fun lastRouteFor(provider: String?): ProviderRoute? {
        if (provider.isNullOrBlank()) return null
        return entries.lastOrNull { it.provider == provider }?.route
    }

    @Synchronized
    fun lastEndpointFor(provider: String?): String? {
        if (provider.isNullOrBlank()) return null
        return entries.lastOrNull { it.provider == provider }?.endpoint?.takeIf(String::isNotBlank)
    }

    @Synchronized
    fun clear() = entries.clear()

    /** The diagnostics section: newest last, one line each, plus a per-route tally. */
    fun diagnosticsSection(): String {
        val all = snapshot()
        return buildString {
            appendLine("== 路由判定（分流表 · 键 → 存储的出口）==")
            val table = ProviderRoutingPolicy.identityEntries()
            if (table.isEmpty()) {
                appendLine("(还没有登记任何供应商；启动一次模型同步后再导出)")
            } else {
                table.forEach { (name, key) ->
                    val stored = ProviderRoutingPolicy.explicitModeOf(name)
                    appendLine("  $name → $key → ${stored?.let(::routeTextOfShort) ?: "未设置（直连）"}")
                }
            }
            val orphans = ProviderRoutingPolicy.orphanModeKeys()
            if (orphans.isNotEmpty()) {
                appendLine(
                    "  ⚠ 孤儿键（选择存下来了，但没有运行中的供应商读它）：" + orphans.joinToString("、"),
                )
            }
            if (all.any { !it.identityFound }) {
                appendLine(
                    "  ⚠ 有 ${all.count { !it.identityFound }} 条请求的供应商名未登记，" +
                        "这些请求按名字直查分流表，一律直连",
                )
            }
            appendLine()
            appendLine("== 供应商出口记录（最近 ${all.size} 条）==")
            if (all.isEmpty()) {
                appendLine("(还没有请求；刷新一次模型列表或发一条消息后再导出)")
            } else {
                all.forEach { appendLine(it.line()) }
                val counts = all.groupingBy { it.route }.eachCount()
                appendLine(
                    "统计：" + ProviderRoute.entries.joinToString(" · ") { route ->
                        "${routeTextOf(route)} ${counts[route] ?: 0} 条"
                    },
                )
                // The one comparison the export exists for: a stored choice that disagreeed with the
                // egress actually used. Silent before 52, because only the egress was printed.
                val mismatched = all.filter { it.storedMode != null && it.storedMode != it.route }
                if (mismatched.isNotEmpty()) {
                    appendLine(
                        "⚠ 存储的出口与实际出口不一致 ${mismatched.size} 条：" +
                            mismatched.joinToString("、") { it.provider },
                    )
                }
            }
            appendLine("未单独设置的供应商：一律直连（不跟随隧道或本地代理开关）")
            val tunnelText = if (ProviderRoutingPolicy.isTunnelReady()) "在运行" else "未运行"
            val proxyText = if (ProviderRoutingPolicy.isLocalProxyEnabled()) "已开启" else "未开启"
            appendLine("出口状态：隧道$tunnelText · 本地代理$proxyText")
        }.trimEnd()
    }
}
