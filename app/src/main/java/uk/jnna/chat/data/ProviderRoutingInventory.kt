package uk.jnna.chat.data

import uk.jnna.chat.util.Constants

/** One provider as the connection pages see it: a name, a stable key, and whether it is on-device. */
data class ProviderRoutingRow(val name: String, val key: String, val local: Boolean)

/** The three numbers the network page shows at its foot. */
data class ProviderRoutingCounts(val direct: Int, val tunnel: Int, val localProxy: Int) {
    val total: Int get() = direct + tunnel + localProxy
}

/**
 * 45: one place that decides which providers exist and how their choices add up.
 *
 * The same list drives the per-provider page and the "直连 X 家 · 走隧道 Y 家 · 走本地代理 Z 家" line on the
 * network page. Building it twice is how the two pages end up disagreeing about how many providers
 * there are — and the summary is exactly the place where a wrong count is visible to the user.
 */
object ProviderRoutingInventory {

    data class CustomProviderRef(val name: String, val providerId: String)

    fun rows(
        customProviders: List<CustomProviderRef>,
        baseUrls: Map<String, String>,
    ): List<ProviderRoutingRow> {
        val presetNames = ProviderPresets.displayNames + ProtocolProviderPresets.displayNames
        return buildList {
            add(
                ProviderRoutingRow(
                    name = Constants.PROVIDER_DEEPSEEK,
                    key = ProviderRoutingPolicy.presetKey(Constants.PROVIDER_DEEPSEEK),
                    local = false,
                ),
            )
            OpenAiCompatiblePresets.all.forEach { preset ->
                add(
                    ProviderRoutingRow(
                        name = preset.displayName,
                        key = ProviderRoutingPolicy.presetKey(preset.displayName),
                        local = ProviderRoutingPolicy.isLocalBaseUrl(preset.baseUrl),
                    ),
                )
            }
            ProtocolProviderPresets.all.filter { it.available }.forEach { preset ->
                add(
                    ProviderRoutingRow(
                        name = preset.displayName,
                        key = ProviderRoutingPolicy.presetKey(preset.displayName),
                        local = ProviderRoutingPolicy.isLocalBaseUrl(preset.baseUrl),
                    ),
                )
            }
            customProviders.filter { it.name !in presetNames }.forEach { config ->
                add(
                    ProviderRoutingRow(
                        name = config.name,
                        key = ProviderRoutingPolicy.customKey(config.providerId),
                        local = ProviderRoutingPolicy.isLocalBaseUrl(baseUrls[config.name]),
                    ),
                )
            }
            // The three preset lists overlap by display name (a model preset and a protocol preset can
            // be the same provider), and the summary at the foot of the page counts rows. Deduplicating
            // here is what keeps "直连 X 家" equal to the number of providers a person can name.
        }.distinctBy { it.name }
    }

    /**
     * Counts the *effective* route, not the stored one: a provider whose endpoint is on this device is
     * direct whatever its switch says, because [ProviderRoutingPolicy] refuses to send local traffic
     * out. An unset mode is direct — that is the product default, and the summary must match it.
     */
    fun counts(
        rows: List<ProviderRoutingRow>,
        modes: Map<String, ProviderRoute>,
    ): ProviderRoutingCounts {
        var direct = 0
        var tunnel = 0
        var proxy = 0
        rows.forEach { row ->
            when {
                row.local -> direct++
                modes[row.key] == ProviderRoute.TUNNEL -> tunnel++
                modes[row.key] == ProviderRoute.LOCAL_PROXY -> proxy++
                else -> direct++
            }
        }
        return ProviderRoutingCounts(direct = direct, tunnel = tunnel, localProxy = proxy)
    }
}
