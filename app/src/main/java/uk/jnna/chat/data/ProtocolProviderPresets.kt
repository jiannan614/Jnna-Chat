package uk.jnna.chat.data

/**
 * One preset for a vendor outside the curated domestic list.
 *
 * This is a separate type from [OpenAiCompatiblePreset] on purpose, for two reasons:
 *
 *  1. `OpenAiCompatiblePresets.all` is a *claim* — "every vendor here has an entry in
 *  `VendorDialectTable`" — and `ProviderPresetsTest` asserts that list verbatim. The protocol-native
 *  batch must never be able to change what the domestic list asserts.
 *  2. These presets carry two fields the domestic ones never need: the wire [protocol] and whether
 *  the Responses transport is opened. A domestic vendor is always OpenAI-compatible Chat
 *  Completions, so those fields would be dead weight there.
 *
 * Choosing a preset creates an ordinary custom provider, exactly like a domestic one: model sync,
 * API-key storage and per-model overrides keep working through the existing custom-provider path,
 * and the user can edit or delete it like any other.
 */
data class ProtocolProviderPreset(
    /** Stable key; also the default display name source. */
    val id: String,
    val displayName: String,
    val baseUrl: String,
    /** Wire protocol the provider is created with. */
    val protocol: CustomEndpointProtocol,
    /**
     * Open the Responses transport for this endpoint.
     *
     * Only an OpenAI-compatible endpoint has a Responses transport to switch to; `ProviderRegistry`
     * closes this for any other protocol, so a preset cannot half-open it.
     */
    val responsesApiEnabled: Boolean,
    val thinkingDialect: ThinkingDialect,
    /** Vendor request dialect; drives thinking/effort wire forms and the web-search switch. */
    val flavor: VendorFlavor,
    /** Text-only starter models shown before the first successful `/models` sync. */
    val defaultModels: List<String> = emptyList(),
    /** Optional hint shown in the picker; models are fetched from the endpoint when possible. */
    val note: String = "",
    /**
     * False while the provider class for this preset's protocol does not exist yet.
     *
     * A disabled preset is rendered as a non-tappable row with an explanation. It must never create
     * a provider record: `createCustomProvider` returns null for a protocol with no implementation,
     * and a record that exists but cannot answer is worse than a row that says "not yet".
     */
    val available: Boolean = true,
)

/**
 * The protocol-native vendors, plus the one OpenAI-compatible vendor that joined this batch.
 *
 * Every entry here pins a [VendorFlavor] that has its own [VendorDialectTable] entry, so the request
 * body is built from the vendor's documented fields instead of the OpenAI-standard compatibility
 * body. Where a capability is a documentation snapshot rather than a verified live call, the preset's
 * [ProtocolProviderPreset.note] says so.
 */
object ProtocolProviderPresets {

    /**
     * OpenAI. Hosted search exists only on the Responses transport
     * (`tools: [{"type": "web_search"}]`, developers.openai.com/api/docs/guides/tools-web-search),
     * which is why the transport is opened and the Chat-side switch stays hidden.
     *
     * Thinking is `reasoning_effort` with no off value: an unknown enum is a 400, so "off" omits
     * the field. Image-generation models are rejected by OpenAI for keys whose organization has not
     * been verified; that error is surfaced verbatim rather than swallowed.
     */
    val openAi = ProtocolProviderPreset(
        id = "openai",
        displayName = "GPT",
        baseUrl = "https://api.openai.com/v1",
        protocol = CustomEndpointProtocol.OPENAI,
        responsesApiEnabled = true,
        thinkingDialect = ThinkingDialect.REASONING_EFFORT,
        flavor = VendorFlavor.OPENAI,
        defaultModels = listOf("gpt-6.2-astra", "gpt-6-astra", "gpt-5-search-api"),
        note = "Responses 传输；联网走 tools 内嵌 web_search；思考走 reasoning_effort（minimal/low/medium/high，无关闭值）。" +
            "生图模型需组织验证，未验证的 key 会被官方拒绝并原样透出错误",
    )

    /**
     * xAI Grok. Search is Responses-only (`tools: [{"type": "web_search"}]`,
     * docs.x.ai/developers/tools/web-search); the retired Live Search `search_parameters` is
     * deliberately never sent.
     *
     * `reasoning_effort` model coverage is a documentation snapshot, not a verified call: the two
     * documented levels are offered and nothing is invented. A `/models` sync replaces the starter
     * list with what the endpoint actually serves.
     */
    val grok = ProtocolProviderPreset(
        id = "grok",
        displayName = "Grok",
        baseUrl = "https://api.x.ai/v1",
        protocol = CustomEndpointProtocol.OPENAI,
        responsesApiEnabled = true,
        thinkingDialect = ThinkingDialect.REASONING_EFFORT,
        flavor = VendorFlavor.XAI,
        defaultModels = listOf("grok-4.7", "grok-4.6"),
        note = "Responses 传输；联网走 tools 内嵌 web_search（旧 search_parameters 已淘汰，不发送）。" +
            "思考档位 low/high 按文档快照，未真机核实；模型以 /models 同步结果为准",
    )

    /**
     * Google Gemini — native `generateContent` protocol, served by
     * [uk.jnna.chat.api.google.GeminiGenerateContentProvider] (batch).
     *
     * No [VendorFlavor] is claimed: a native protocol builds its own body, so the OpenAI-shaped
     * dialect table has nothing to say here. Thinking comes from the model's own family (2.5 takes
     * `thinkingBudget`, 3 / 4 take `thinkingLevel`) and search is the `googleSearch` grounding tool.
     */
    val gemini = ProtocolProviderPreset(
        id = "gemini",
        displayName = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com",
        protocol = CustomEndpointProtocol.GOOGLE,
        responsesApiEnabled = false,
        thinkingDialect = ThinkingDialect.NONE,
        // No dialect entry exists for a native-protocol vendor, so nothing may be claimed here.
        flavor = VendorFlavor.GENERIC,
        defaultModels = listOf("gemini-3.8-flash"),
        note = "原生协议（generateContent）；2.5 系思考走 thinkingBudget（0 关闭），3/4 系走 thinkingLevel（不可关）；" +
            "联网走 googleSearch 接地工具并透出引用与搜索词；模型以 /v1beta/models 同步结果为准",
    )

    /**
     * Anthropic Claude — native `/v1/messages` protocol, served by
     * [uk.jnna.chat.api.anthropic.AnthropicMessagesProvider] (batch).
     *
     * No [VendorFlavor] is claimed: a native protocol builds its own body, so the OpenAI-shaped
     * dialect table has nothing to say here. Thinking, hosted search and prompt caching all come
     * from the provider itself.
     */
    val claude = ProtocolProviderPreset(
        id = "claude",
        displayName = "Claude",
        baseUrl = "https://api.anthropic.com",
        protocol = CustomEndpointProtocol.ANTHROPIC,
        responsesApiEnabled = false,
        thinkingDialect = ThinkingDialect.NONE,
        flavor = VendorFlavor.GENERIC,
        defaultModels = listOf("claude-opus-5-5"),
        note = "原生协议（/v1/messages）；思考走 thinking.budget_tokens / output_config.effort，" +
            "联网走服务端 web_search 工具，提示缓存按设置注入 cache_control",
    )

    /**
     * Xiaomi MiMo — a domestic vendor that joined this batch because its OpenAI-compatible endpoint
     * needs no protocol work. It sits in the same flat built-in list as every other preset
     * (2026-12-09): the settings page no longer splits vendors by region.
     *
     * The Responses transport is opened because MiMo documents `reasoning.effort` and
     * `max_completion_tokens` on its Responses endpoint (mimo.mi.com/docs/zh-CN/api/chat/responses-post).
     * Search stays off: the switch field's shape was not found in the documentation, so the flavor
     * declares no search transport and the composer shows no switch.
     */
    val mimo = ProtocolProviderPreset(
        id = "mimo",
        displayName = "小米 MiMo",
        baseUrl = "https://api.xiaomimimo.com/v1",
        protocol = CustomEndpointProtocol.OPENAI,
        responsesApiEnabled = true,
        thinkingDialect = ThinkingDialect.REASONING_EFFORT,
        flavor = VendorFlavor.MIMO,
        // v2.6 only: the v2.5 family was retired on 2026-10-21.
        defaultModels = listOf("mimo-v2.6-flash", "mimo-v2.6-pro", "mimo-v2.6-pro-ultraspeed"),
        note = "Responses 传输；思考走 reasoning.effort（none 关闭）。" +
            "联网字段形状未见于官方文档，暂不提供开关；模型为 v2.6 三款（v2.5 系已下线）",
    )

    val all: List<ProtocolProviderPreset> = listOf(openAi, grok, gemini, claude, mimo)

    /** Display names of every preset here, used to tell preset rows apart from hand-added providers. */
    val displayNames: Set<String> = all.mapTo(mutableSetOf()) { it.displayName }

    /**
     * Preset names an earlier build shipped, keyed by the name this build uses.
     *
     * A preset's display name is not just a label: choosing a preset stores a custom provider under
     * that name, and the keys, model list and base URL are all saved against it. When the rows were
     * shortened from `Gemini (Google)` to `Gemini`, an install that had already added the preset
     * would otherwise be left with a record the row no longer recognises. The old name is therefore
     * renamed in place on startup ([uk.jnna.chat.data.SettingsModelPreferenceStore.retireLegacyPresetNames])
     * and an exported archive carrying it is mapped onto the new one on import.
     */
    val legacyNamesByDisplayName: Map<String, Set<String>> = mapOf(
        openAi.displayName to setOf("OpenAI GPT"),
        grok.displayName to setOf("Grok (xAI)"),
        gemini.displayName to setOf("Gemini (Google)"),
        claude.displayName to setOf("Claude (Anthropic)"),
    )

    /** Every preset name this build no longer uses, with the name that replaced it. */
    val renamedFrom: Map<String, String> = buildMap {
        legacyNamesByDisplayName.forEach { (current, legacyNames) ->
            legacyNames.forEach { put(it, current) }
        }
    }.toMap()
}
