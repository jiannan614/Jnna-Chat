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
 * (preset-created providers persist one), then from the endpoint host, then from the model id —
 * an unrecognised relay keeps the plain OpenAI behaviour it had before. Sources: the vendor
 * API-difference reference sheet (2026-11 snapshot) and each vendor's own documentation.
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
            MINIMAX -> WebSearchTransport.RESPONSES_API
            KIMI -> WebSearchTransport.CLIENT_SIDE
            // Compatibility mode sends OpenAI's own `web_search_options` field and nothing else,
            // so the switch can be offered for any hand-added endpoint; whether the endpoint
            // honours it is the user's to find out (the settings page says so).
            GENERIC -> WebSearchTransport.CHAT_BODY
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
     * Thinking capability used by the UI (which stops the slider offers) and by effort clamping.
     * The lists are exactly the enums each vendor documents; `nearestEffort` maps the standard
     * levels onto them. `canDisableThinking=false` vendors (Kimi K3, Step) hide the off switch.
     */
    fun thinkingCapability(modelId: String): ModelThinkingCapability = when (this) {
        DEEPSEEK -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = listOf("low", "high", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        HUNYUAN -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = listOf("low", "medium", "high"),
            supportsThinkingBudget = false,
        )
        QWEN -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = listOf("low", "medium", "xhigh"),
            supportsThinkingBudget = true,
            supportsEffortWithBudget = false,
        )
        DOUBAO -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = listOf("minimal", "low", "medium", "high", "xhigh", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        KIMI -> ModelThinkingCapability(
            // K3 always thinks; K2.x still has the object switch and can be turned off.
            canDisableThinking = modelId.contains("k2", ignoreCase = true),
            supportedEfforts = listOf("low", "high", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        GLM -> ModelThinkingCapability(
            // GLM-5.3 and GLM-5.3-Flash force thinking: Zhipu documents that it cannot be
            // disabled, and sending {"type":"disabled"} is rejected. Older GLM (4.5/4.6/5.2)
            // still honours the switch, so only the 5.3 family is locked on.
            canDisableThinking = !modelId.contains("glm-5.3", ignoreCase = true),
            // GLM-5.3 accepts low/high/max only; older GLM-5.2+ also takes the others.
            supportedEfforts = listOf("low", "high", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        ERNIE -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = listOf("low", "medium", "high"),
            supportsThinkingBudget = true,
            supportsEffortWithBudget = false,
        )
        SPARK -> ModelThinkingCapability(
            canDisableThinking = true,
            // X2 exposes only the thinking.type switch; no independent effort levels.
            supportedEfforts = emptyList(),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        MINIMAX -> ModelThinkingCapability(
            // M3.1-Flash rejects disabled thinking (model ids containing "flash"); M3 accepts it.
            canDisableThinking = !modelId.contains("flash", ignoreCase = true),
            supportedEfforts = listOf("low", "medium", "high", "xhigh", "max"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        STEP -> ModelThinkingCapability(
            canDisableThinking = false,
            supportedEfforts = listOf("low", "medium", "high"),
            supportsThinkingBudget = false,
            supportsEffortWithBudget = false,
        )
        else -> ModelThinkingCapability.Permissive
    }

    companion object {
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
 * Resolves the effective flavor: an explicit per-provider choice wins, then the endpoint host
 * pins the vendor (a relay may rename models but not its own domain), then the model id decides.
 * Fall-through is [VendorFlavor.GENERIC] — plain OpenAI behaviour, exactly what unknown endpoints
 * received before flavors existed.
 */
object VendorFlavorResolver {

    fun resolve(explicit: VendorFlavor, baseUrl: String?, modelId: String): VendorFlavor =
        if (explicit != VendorFlavor.AUTO) explicit else infer(baseUrl, modelId)

    fun infer(baseUrl: String?, modelId: String): VendorFlavor {
        val url = baseUrl.orEmpty().lowercase()
        val model = modelId.lowercase()

        // 1) Host wins.
        when {
            url.contains("deepseek") -> return VendorFlavor.DEEPSEEK
            url.contains("tokenhub") || url.contains("tencentmaas") ||
                url.contains("hunyuan") -> return VendorFlavor.HUNYUAN
            url.contains("dashscope") || url.contains("aliyuncs") -> return VendorFlavor.QWEN
            url.contains("volces") || url.contains("volcengine") -> return VendorFlavor.DOUBAO
            url.contains("moonshot") -> return VendorFlavor.KIMI
            url.contains("bigmodel") || url.contains("zhipu") -> return VendorFlavor.GLM
            url.contains("baidubce") || url.contains("qianfan") -> return VendorFlavor.ERNIE
            url.contains("xf-yun") || url.contains("spark-api") -> return VendorFlavor.SPARK
            url.contains("minimax") -> return VendorFlavor.MINIMAX
            url.contains("stepfun") -> return VendorFlavor.STEP
            url.contains("siliconflow") -> return VendorFlavor.SILICONFLOW
        }

        // 2) Model id decides.
        return when {
            model.contains("deepseek") -> VendorFlavor.DEEPSEEK
            model.contains("hunyuan") || Regex("hy[0-9]").containsMatchIn(model) -> VendorFlavor.HUNYUAN
            model.contains("qwen") || model.startsWith("qwq") -> VendorFlavor.QWEN
            model.contains("doubao") || model.contains("seed-") -> VendorFlavor.DOUBAO
            model.contains("kimi") || model.contains("moonshot") -> VendorFlavor.KIMI
            model.contains("glm") -> VendorFlavor.GLM
            model.contains("ernie") -> VendorFlavor.ERNIE
            model.contains("spark") -> VendorFlavor.SPARK
            model.contains("minimax") || model.startsWith("abab") -> VendorFlavor.MINIMAX
            model.contains("step-") -> VendorFlavor.STEP
            else -> VendorFlavor.GENERIC
        }
    }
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
