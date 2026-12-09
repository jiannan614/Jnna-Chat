package uk.jnna.chat.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import uk.jnna.chat.model.ModelThinkingCapability

/**
 * Per-vendor request dialect for the domestic providers.
 *
 * Chinese vendors all speak "OpenAI compatible" Chat Completions, but the fields that matter for
 * this app are anything but common:
 *
 *  - the reasoning switch has five wire shapes (`thinking.type`, `enable_thinking`,
 *    `reasoning_effort`, MiniMax's `adaptive`, Spark's effort-less switch) and each vendor clamps
 *    effort names to its own enum (`medium` does not exist for DeepSeek; `xhigh` does not exist
 *    for Hunyuan);
 *  - the web-search switch is even less uniform: DeepSeek and Spark declare server tools, GLM
 *    nests a config object inside a tool, Qwen/Hunyuan/ERNIE read top-level body fields, and
 *    Doubao/Kimi/MiniMax/Step do not offer it over Chat Completions at all.
 *
 * A flavor pins both decisions for one vendor. It is resolved from an explicit per-provider choice
 * (preset-created providers persist one) and otherwise from the endpoint host alone: a hand-added
 * endpoint whose host is not a vendor's own domain stays [GENERIC] no matter what the model is
 * called, because a relay may rename models and may not implement a vendor's private fields at
 * all. Sources: the vendor API-difference reference sheet (2026-11 snapshot) and each vendor's own
 * documentation, transcribed per model into [VendorDialectTable].
 */
@Serializable(with = VendorFlavorSerializer::class)
enum class VendorFlavor(val wireValue: String) {
    /** Decide from the endpoint host and model id. */
    AUTO("auto"),

    /** OpenAI-compatible with no vendor-specific rewriting. */
    GENERIC("generic"),

    /** api.deepseek.com — server tools `deepseek_web_search` / `deepseek_read_url`. */
    DEEPSEEK("deepseek"),

    /** TokenHub / Hunyuan — top-level `web_search_options` + `reasoning_effort`. */
    HUNYUAN("hunyuan"),

    /** DashScope compatible-mode — top-level `enable_search` + `search_options`. */
    QWEN("qwen"),

    /** Volcengine Ark — thinking.type + 7-level effort; web search is Responses-only. */
    DOUBAO("doubao"),

    /** Moonshot — reasoning_effort low/high/max; no Chat-side web search switch. */
    KIMI("kimi"),

    /** BigModel — nested `tools[].web_search` object + `thinking.type` + effort. */
    GLM("glm"),

    /** Baidu Qianfan — top-level `web_search` object. */
    ERNIE("ernie"),

    /** iFlytek Spark — nested `tools[].web_search`; effort-less thinking.type switch. */
    SPARK("spark"),

    /** MiniMax — reasoning_effort + adaptive thinking; web search is Responses/Anthropic-only. */
    MINIMAX("minimax"),

    /** StepFun — reasoning_effort; web search needs the independent /v1/search API. */
    STEP("step"),

    /**
     * api.openai.com — `reasoning_effort` with no off value at all, and hosted search only on the
     * Responses transport (`tools: [{"type": "web_search"}]`).
     */
    OPENAI("openai"),

    /**
     * api.x.ai — `reasoning_effort` low/high, and hosted search only on the Responses transport.
     * The retired Live Search `search_parameters` is deliberately never sent.
     */
    XAI("xai"),

    /**
     * api.xiaomimimo.com — Responses `reasoning.effort`, where `none` is the documented off value.
     * Search is declared [WebSearchTransport.NONE] on purpose: the field shape is unverified, and a
     * switch that silently does nothing is worse than no switch.
     */
    MIMO("mimo"),

    /** SiliconFlow aggregator — enable_thinking, no vendor web search. */
    SILICONFLOW("siliconflow");

    /**
     * How this vendor exposes web search — the routing decision, declared once per vendor
     * instead of being re-derived from the model name at every call site.
     *
     * [WebSearchTransport.CHAT_TOOLS]  a hosted tool in `tools[]` on Chat Completions
     * [WebSearchTransport.CHAT_BODY]   a top-level switch on the Chat Completions body
     * [WebSearchTransport.RESPONSES_API] the search only exists on the Responses transport,
     *                                  so the same provider is routed there while it is on
     * [WebSearchTransport.CLIENT_SIDE] the vendor needs a separate search call the client must
     *                                  orchestrate; declaring it keeps the UI honest (hidden)
     */
    val webSearchTransport: WebSearchTransport
        get() = when (this) {
            DEEPSEEK, GLM, SPARK -> WebSearchTransport.CHAT_TOOLS
            HUNYUAN, QWEN, ERNIE -> WebSearchTransport.CHAT_BODY
            // OpenAI and xAI have no Chat-side search field at all: both document search as a
            // hosted tool on /v1/responses, exactly like MiniMax.
            MINIMAX, OPENAI, XAI -> WebSearchTransport.RESPONSES_API
            KIMI -> WebSearchTransport.CLIENT_SIDE
            // MiMo's search field shape is unverified (see the batch §7 blockers), so it fails
            // closed: no switch, no body field.
            MIMO -> WebSearchTransport.NONE
            // A hand-added endpoint gets the OpenAI-standard body and nothing else: no web search
            // is offered, so no `web_search_options` is sent and the composer shows no switch. A
            // relay that happens to implement OpenAI's own search field is not something this app
            // can verify, and a switch that silently does nothing is worse than no switch.
            else -> WebSearchTransport.NONE
        }

    /** Whether a web-search toggle can be offered at all for this vendor. */
    val supportsHostedWebSearch: Boolean
        get() = webSearchTransport == WebSearchTransport.CHAT_TOOLS ||
            webSearchTransport == WebSearchTransport.CHAT_BODY ||
            webSearchTransport == WebSearchTransport.RESPONSES_API

    /** Whether this vendor accepts a web-search switch on plain Chat Completions. */
    val supportsChatWebSearch: Boolean
        get() = supportsHostedWebSearch &&
            webSearchTransport != WebSearchTransport.RESPONSES_API

    /**
     * Whether a Responses-transport request may declare the hosted `web_search` tool.
     *
     * A vendor with a dialect entry answers for itself: search is declared only when its transport
     * is [WebSearchTransport.RESPONSES_API]. MiMo's search field shape is unverified, so its
     * transport is [WebSearchTransport.NONE] and the tool is withheld — a tool the endpoint may
     * reject is worse than no search at all.
     *
     * A flavor with **no** dialect entry cannot answer, and must not be silenced: the built-in
     * OpenAI provider and hand-added relays resolve to [GENERIC] and keep the OpenAI-native switch.
     */
    val supportsResponsesWebSearch: Boolean
        get() = VendorDialectTable.of(this) == null ||
            webSearchTransport == WebSearchTransport.RESPONSES_API

    /**
     * Thinking capability used by the UI (which stops the slider offers) and by effort clamping.
     *
     * A thin entry point into [VendorDialectTable]: the effort enums, the model-level overrides and
     * the "can thinking be turned off at all" answer all live in the table, so the UI and the
     * request body can never disagree about what one model accepts.
     */
    fun thinkingCapability(modelId: String): ModelThinkingCapability =
        VendorDialectTable.capabilityFor(this, modelId)

    /**
     * Brand name shown in the flavor picker.
     *
     * Vendor names are proper nouns and stay untranslated, the same way `ProviderPresets` keeps
     * 通义千问 / 豆包 / 腾讯混元 in code. [AUTO] and [GENERIC] are not brands: the picker renders those
     * two from localized strings instead, so their value here is deliberately empty.
     */
    val displayName: String
        get() = when (this) {
            DEEPSEEK -> "DeepSeek"
            HUNYUAN -> "腾讯混元"
            QWEN -> "通义千问"
            DOUBAO -> "火山方舟"
            KIMI -> "Kimi"
            GLM -> "智谱 GLM"
            ERNIE -> "文心一言"
            SPARK -> "讯飞星火"
            MINIMAX -> "MiniMax"
            STEP -> "阶跃星辰"
            OPENAI -> "OpenAI"
            XAI -> "xAI"
            MIMO -> "小米 MiMo"
            SILICONFLOW -> "SiliconFlow"
            AUTO, GENERIC -> ""
        }

    companion object {
        /**
         * Every flavor, in declaration order.
         *
         * This is the picker's list (design decision, 2026-12-09): the whole enumeration, so a flavor added
         * later shows up without touching the settings screen. It is deliberately not a curated
         * subset — a user whose relay really does speak a vendor dialect needs to be able to say so,
         * and the cost of a wrong pick is a 4xx they can undo from the same row.
         */
        val selectable: List<VendorFlavor> = entries.toList()

        fun fromWireValue(value: String): VendorFlavor =
            entries.firstOrNull { it.wireValue == value.trim().lowercase() } ?: AUTO
    }
}

private object VendorFlavorSerializer : KSerializer<VendorFlavor> {
    override val descriptor: kotlinx.serialization.descriptors.SerialDescriptor =
        PrimitiveSerialDescriptor("VendorFlavor", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): VendorFlavor =
        VendorFlavor.fromWireValue(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: VendorFlavor) {
        encoder.encodeString(value.wireValue)
    }
}

/**
 * Resolves the effective flavor: an explicit per-provider choice wins, otherwise the endpoint host
 * decides. Fall-through is [VendorFlavor.GENERIC] — the OpenAI-standard body, which is the only
 * thing this app can honestly send to an endpoint it does not recognise.
 *
 * **The model id is deliberately not consulted.** A relay can rename models to anything, so
 * `my-qwen-pro` on `relay.example.com` used to be dialected as Qwen and carried
 * `enable_thinking` / `enable_search` — fields that endpoint may not implement, producing either a
 * 400 or a switch that silently does nothing. Host-only resolution also keeps the flip side honest:
 * the vendor's own domain is proof of identity even when the model name is unfamiliar.
 */
object VendorFlavorResolver {

    fun resolve(explicit: VendorFlavor, baseUrl: String?, modelId: String): VendorFlavor =
        if (explicit != VendorFlavor.AUTO) explicit else infer(baseUrl, modelId)

    /**
     * [modelId] is unused and kept only so the call sites that already pass it keep compiling;
     * resolution is host-only on purpose (see the class doc).
     */
    @Suppress("UNUSED_PARAMETER")
    fun infer(baseUrl: String?, modelId: String): VendorFlavor {
        val host = hostOf(baseUrl) ?: return VendorFlavor.GENERIC
        OFFICIAL_HOSTS.forEach { (domain, flavor) ->
            if (host == domain || host.endsWith(".$domain")) return flavor
        }
        OFFICIAL_HOST_PATTERNS.forEach { (pattern, flavor) ->
            if (pattern.matches(host)) return flavor
        }
        return VendorFlavor.GENERIC
    }

    /**
     * The host of a base URL, lower-cased and without a `www.` prefix.
     *
     * Base URLs arrive in every shape a settings field collects: with a scheme, without one, with a
     * path, with a port. Matching on the parsed host instead of a substring of the whole URL is what
     * stops `https://my-deepseek-relay.com/v1` from being read as DeepSeek.
     */
    private fun hostOf(baseUrl: String?): String? {
        val raw = baseUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val withScheme = if (raw.contains("://")) raw else "https://$raw"
        val host = runCatching { java.net.URI(withScheme).host }.getOrNull()
        return host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
    }

    /** Exact vendor API domains. A subdomain of one of these is the same vendor. */
    private val OFFICIAL_HOSTS: List<Pair<String, VendorFlavor>> = listOf(
        "api.deepseek.com" to VendorFlavor.DEEPSEEK,
        "tokenhub.tencentmaas.com" to VendorFlavor.HUNYUAN,
        "tokenhub-intl.tencentcloudmaas.com" to VendorFlavor.HUNYUAN,
        "api.hunyuan.cloud.tencent.com" to VendorFlavor.HUNYUAN,
        "api.moonshot.cn" to VendorFlavor.KIMI,
        "open.bigmodel.cn" to VendorFlavor.GLM,
        "qianfan.baidubce.com" to VendorFlavor.ERNIE,
        "aip.baidubce.com" to VendorFlavor.ERNIE,
        "spark-api-open.xf-yun.com" to VendorFlavor.SPARK,
        "spark-api.xf-yun.com" to VendorFlavor.SPARK,
        "api.minimax.cn" to VendorFlavor.MINIMAX,
        "api.minimaxi.com" to VendorFlavor.MINIMAX,
        "api.stepfun.com" to VendorFlavor.STEP,
        "api.siliconflow.cn" to VendorFlavor.SILICONFLOW,
        // xAI. Without this a bridged image request against Grok would resolve to GENERIC and send
        // the OpenAI `size` field, which xAI rejects outright.
        "api.x.ai" to VendorFlavor.XAI,
    )

    /**
     * Vendor families that serve several regions under one pattern, so a fixed domain list would
     * drop an official endpoint into GENERIC.
     */
    private val OFFICIAL_HOST_PATTERNS: List<Pair<Regex, VendorFlavor>> = listOf(
        // Ark: ark.cn-beijing.volces.com, ark.cn-shanghai.volces.com, ...
        Regex("""^ark\.[a-z0-9-]+\.volces\.com$""") to VendorFlavor.DOUBAO,
        // DashScope: dashscope.aliyuncs.com, dashscope-us.aliyuncs.com, dashscope-intl.aliyuncs.com
        Regex("""^dashscope[a-z0-9-]*\.aliyuncs\.com$""") to VendorFlavor.QWEN,
        // DashScope Token Plan: token-plan.cn-beijing.maas.aliyuncs.com — the region label is its
        // own label, so one or more labels may precede `maas`.
        Regex("""^([a-z0-9-]+\.)+maas\.aliyuncs\.com$""") to VendorFlavor.QWEN,
    )
}

/**
 * The four search protocols a provider can speak. Kept next to [VendorFlavor] because the
 * transport is a property of the endpoint, not of the model: a name-based check such as
 * `model.contains("k2")` is exactly the kind of hard-coding this replaces.
 */
enum class WebSearchTransport {
    NONE,
    CHAT_TOOLS,
    CHAT_BODY,
    RESPONSES_API,
    CLIENT_SIDE,
}
