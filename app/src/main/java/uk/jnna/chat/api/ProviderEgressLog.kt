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
    ) {
        /** `DeepSeek → 走隧道（127.0.0.1:41234）· 按这家供应商的选择` */
        fun line(): String {
            val routeText = when (route) {
                ProviderRoute.DIRECT -> "直连"
                ProviderRoute.TUNNEL -> "走隧道"
                ProviderRoute.LOCAL_PROXY -> "走本地代理"
            }
            val endpointText = endpoint.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
            return "$provider → $routeText$endpointText · $detail"
        }
    }

    private val entries = ArrayDeque<Entry>()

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
            appendLine("== 供应商出口记录（最近 ${all.size} 条）==")
            if (all.isEmpty()) {
                appendLine("(还没有请求；刷新一次模型列表或发一条消息后再导出)")
            } else {
                all.forEach { appendLine(it.line()) }
                val counts = all.groupingBy { it.route }.eachCount()
                appendLine(
                    "统计：" + ProviderRoute.entries.joinToString(" · ") { route ->
                        val label = when (route) {
                            ProviderRoute.DIRECT -> "直连"
                            ProviderRoute.TUNNEL -> "走隧道"
                            ProviderRoute.LOCAL_PROXY -> "走本地代理"
                        }
                        "$label ${counts[route] ?: 0} 条"
                    },
                )
            }
            appendLine("默认出口：" + when (val route = ProviderRoutingPolicy.defaultRoute()) {
                ProviderRoute.DIRECT -> "直连（未单独设置的供应商）"
                ProviderRoute.TUNNEL -> "走隧道（未单独设置的供应商）"
                ProviderRoute.LOCAL_PROXY -> "走本地代理（未单独设置的供应商）"
            })
        }.trimEnd()
    }
}
