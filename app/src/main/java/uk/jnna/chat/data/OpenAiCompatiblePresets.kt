package uk.jnna.chat.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * How a vendor expects the reasoning switch on an OpenAI-compatible Chat Completions request.
 *
 * Chinese providers all speak "OpenAI compatible" but disagree on this one field, and sending the
 * wrong shape is either silently ignored (the model never thinks) or rejected with 400. Upstream
 * only ever implemented the OpenAI `reasoning_effort` form, which is why Qwen-style endpoints lost
 * their thinking toggle entirely.
 */
@Serializable(with = ThinkingDialectSerializer::class)
enum class ThinkingDialect(val wireValue: String) {
    /** Let [ThinkingDialectResolver] decide from the endpoint and model id. */
    AUTO("auto"),

    /** `{"thinking": {"type": "enabled" | "disabled"}}` — DeepSeek, Kimi, GLM, Doubao, Hunyuan. */
    THINKING_OBJECT("thinking_object"),

    /** `{"enable_thinking": true, "thinking_budget": N}` — Qwen/DashScope, Baidu Qianfan. */
    ENABLE_THINKING("enable_thinking"),

    /** `{"reasoning_effort": "..."}` — the OpenAI form, also accepted by MiniMax and StepFun. */
    REASONING_EFFORT("reasoning_effort"),

    /** Send no reasoning field at all; the model keeps its own default. */
    NONE("none");

    companion object {
        val selectable: List<ThinkingDialect> =
            listOf(AUTO, THINKING_OBJECT, ENABLE_THINKING, REASONING_EFFORT, NONE)

        fun fromWireValue(value: String): ThinkingDialect =
            entries.firstOrNull { it.wireValue == value.trim().lowercase() } ?: AUTO
    }
}

private object ThinkingDialectSerializer : KSerializer<ThinkingDialect> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ThinkingDialect", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): ThinkingDialect =
        ThinkingDialect.fromWireValue(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: ThinkingDialect) {
        encoder.encodeString(value.wireValue)
    }
}

/**
 * One-click presets for the domestic vendors this build targets.
 *
 * A preset is deliberately *not* a new provider class: choosing one creates a regular custom
 * provider whose base URL, thinking dialect and vendor flavor are pre-filled, so model sync,
 * API-key storage and per-model overrides all keep working through the existing custom-provider
 * path. That also means a user can edit or delete a preset-derived provider like any other.
 *
 * [flavor] encodes the vendor's private request dialects (reasoning switch shape, effort enum,
 * web-search switch). [defaultModels] lists the vendor's current TEXT models per the vendor API
 * reference (2026-12-08 snapshot) — image and video generation models are deliberately excluded,
 * this app is a chat client. They seed the provider's model list so the picker is usable before
 * a `/models` sync succeeds; a successful sync replaces them with the endpoint's live list.
 */
data class OpenAiCompatiblePreset(
    /** Stable key; also the default display name source. */
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val thinkingDialect: ThinkingDialect,
    /** Vendor request dialect; drives thinking/effort wire forms and the web-search switch. */
    val flavor: VendorFlavor,
    /** Text-only starter models shown before the first successful `/models` sync. */
    val defaultModels: List<String> = emptyList(),
    /** Optional hint shown in the picker; models are fetched from the endpoint when possible. */
    val note: String = "",
)

object OpenAiCompatiblePresets {

    /**
     * Every vendor whose official API this build has a verified request dialect for.
     *
     * DeepSeek is not in this list on purpose: it is a real built-in adapter
     * (`Constants.PROVIDER_DEEPSEEK`), not a preset-derived custom provider. The
     * others are one-click custom providers with the vendor's base URL, dialect and flavor
     * pre-filled — [VendorDialectTable] is what makes their requests correct, so a preset never has
     * to teach the request builder anything.
     *
     * SiliconFlow is deliberately absent: it is an aggregator with no dialect entry of its own, so a
     * preset for it could only ever send the compatibility-mode body.
     */
    val all: List<OpenAiCompatiblePreset> = listOf(
        OpenAiCompatiblePreset(
            id = "qwen",
            displayName = "通义千问",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            thinkingDialect = ThinkingDialect.ENABLE_THINKING,
            flavor = VendorFlavor.QWEN,
            defaultModels = listOf("qwen-plus", "qwen4-max"),
            note = "联网走 enable_search 顶层开关；思考强度 xhigh/medium/low",
        ),
        OpenAiCompatiblePreset(
            id = "doubao",
            displayName = "豆包",
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            thinkingDialect = ThinkingDialect.THINKING_OBJECT,
            flavor = VendorFlavor.DOUBAO,
            defaultModels = listOf("doubao-seed-2-1-pro-260628"),
            note = "思考 7 档；应用内暂不支持联网（厂商联网仅 Responses API）",
        ),
        OpenAiCompatiblePreset(
            id = "hunyuan",
            displayName = "腾讯混元",
            baseUrl = "https://tokenhub.tencentmaas.com/v1",
            thinkingDialect = ThinkingDialect.REASONING_EFFORT,
            flavor = VendorFlavor.HUNYUAN,
            defaultModels = listOf("hy4", "hy3"),
            note = "联网走顶层 web_search_options；需先在厂商控制台开通联网插件（QPS 5）",
        ),
        OpenAiCompatiblePreset(
            id = "glm",
            displayName = "智谱 GLM",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            thinkingDialect = ThinkingDialect.THINKING_OBJECT,
            flavor = VendorFlavor.GLM,
            defaultModels = listOf("glm-5.4", "glm-5.3", "glm-5.3-flash", "glm-5.2"),
            note = "联网走 tools 内嵌 web_search；5.3/5.4 不支持关闭思考，5.2 起才有推理强度档位",
        ),
        OpenAiCompatiblePreset(
            id = "kimi",
            displayName = "Kimi",
            baseUrl = "https://api.moonshot.cn/v1",
            thinkingDialect = ThinkingDialect.THINKING_OBJECT,
            flavor = VendorFlavor.KIMI,
            defaultModels = listOf("kimi-k3", "kimi-k3.1-pro", "kimi-k2.7-code", "kimi-k2.6"),
            note = "K3 只认 reasoning_effort（low/high/max），K2.x 只认 thinking 开关；采样参数被厂商固定，不发送",
        ),
        OpenAiCompatiblePreset(
            id = "ernie",
            displayName = "文心一言",
            baseUrl = "https://qianfan.baidubce.com/v2",
            thinkingDialect = ThinkingDialect.THINKING_OBJECT,
            flavor = VendorFlavor.ERNIE,
            defaultModels = listOf("ernie-5.1", "ernie-light-dt-1.0", "ernie-5.5-flash-preview"),
            note = "ernie-5.1 走 enable_thinking + thinking_budget，其余走 thinking 开关 + reasoning_effort；联网走顶层 web_search",
        ),
        OpenAiCompatiblePreset(
            id = "spark",
            displayName = "讯飞星火",
            baseUrl = "https://spark-api-open.xf-yun.com/x2",
            thinkingDialect = ThinkingDialect.NONE,
            flavor = VendorFlavor.SPARK,
            defaultModels = listOf("spark-x"),
            note = "X2 走 /x2、X1.5 走 /v2，model 都是 spark-x；鉴权填 APIpassword；思考走 thinking 字段，联网走 tools 内嵌 web_search",
        ),
        OpenAiCompatiblePreset(
            id = "minimax",
            displayName = "MiniMax",
            baseUrl = "https://api.minimax.cn/v1",
            thinkingDialect = ThinkingDialect.REASONING_EFFORT,
            flavor = VendorFlavor.MINIMAX,
            defaultModels = listOf("MiniMax-M3", "MiniMax-M2.7", "MiniMax-M2.5"),
            note = "M3 可用 thinking 开关（disabled/adaptive），M2.x 无法关闭；联网仅 Responses API，应用内不提供",
        ),
        OpenAiCompatiblePreset(
            id = "step",
            displayName = "阶跃星辰",
            baseUrl = "https://api.stepfun.com/v1",
            thinkingDialect = ThinkingDialect.REASONING_EFFORT,
            flavor = VendorFlavor.STEP,
            defaultModels = listOf("step-5", "step-3.7-flash", "step-3.5-flash"),
            note = "推理强度走 output_config.effort（low/medium/high），没有关闭开关；无 Chat 侧联网",
        ),
    )

    fun byId(id: String): OpenAiCompatiblePreset? = all.firstOrNull { it.id == id }

    /** True when a provider with this display name already exists, built-in or custom. */
    fun conflictsWith(displayName: String, existingNames: Collection<String>): Boolean =
        existingNames.any { it.equals(displayName, ignoreCase = true) }
}

/**
 * Local endpoints that are not cloud vendors.
 *
 * Ollama is offered again since 0.5.4, but only through its OpenAI-compatible `/v1` surface and
 * with [VendorFlavor.GENERIC]: the app sends a plain OpenAI body and never speaks Ollama's native
 * `/api/chat` dialect. No model list is seeded — the local server's `/models` reply is the only
 * truthful source, and a stale hard-coded list would let the picker offer models that are not
 * pulled yet.
 */
object LocalProviderPresets {

    val ollama = OpenAiCompatiblePreset(
        id = "ollama",
        // Not plain "Ollama": that name is reserved for the legacy provider marker
        // (Constants.PROVIDER_OLLAMA), so CustomProviderNamePolicy would reject the record.
        displayName = "Ollama 本地",
        baseUrl = "http://127.0.0.1:11434/v1",
        // Ollama ignores reasoning fields; a plain body keeps every model loadable.
        thinkingDialect = ThinkingDialect.NONE,
        flavor = VendorFlavor.GENERIC,
        note = "本机服务，兼容模式；模型以 /models 同步结果为准，不需要 API Key",
    )

    val all: List<OpenAiCompatiblePreset> = listOf(ollama)
}

/**
 * Every provider preset this build can offer as an OpenAI-compatible custom provider: the domestic
 * cloud vendors and the local Ollama endpoint. The settings screen and onboarding both read this
 * list, so a new vendor only has to be declared once.
 *
 * The protocol-native batch is deliberately **not** mixed in: [ProtocolProviderPresets] is its own list
 * with its own type, and a preset that needs a native protocol or a Responses transport must not
 * change what this list asserts.
 */
object ProviderPresets {

    val all: List<OpenAiCompatiblePreset> =
        OpenAiCompatiblePresets.all + LocalProviderPresets.all

    fun byId(id: String): OpenAiCompatiblePreset? = all.firstOrNull { it.id == id }

    fun byDisplayName(name: String): OpenAiCompatiblePreset? =
        all.firstOrNull { it.displayName.equals(name.trim(), ignoreCase = true) }

    /** Display names of every preset, used to tell preset rows apart from hand-added providers. */
    val displayNames: Set<String> = all.mapTo(mutableSetOf()) { it.displayName }
}

/**
 * Chooses the wire form for the reasoning switch.
 *
 * Order matters: an explicit per-provider choice always wins, then the endpoint host is trusted
 * over the model id (a relay may rename models but not its own domain), and only then does the
 * model id decide. Falling through returns [ThinkingDialect.REASONING_EFFORT], which is exactly
 * what every OpenAI-compatible endpoint received before this build, so unknown relays keep the
 * behaviour they already had.
 */
object ThinkingDialectResolver {

    fun resolve(explicit: ThinkingDialect, baseUrl: String?, modelId: String): ThinkingDialect =
        if (explicit != ThinkingDialect.AUTO) explicit else infer(baseUrl, modelId)

    fun infer(baseUrl: String?, modelId: String): ThinkingDialect {
        val url = baseUrl.orEmpty().lowercase()
        val model = modelId.lowercase()

        // 1) Host wins: these domains pin a single vendor regardless of the model label.
        when {
            url.contains("dashscope") || url.contains("aliyuncs") -> return ThinkingDialect.ENABLE_THINKING
            url.contains("baidubce") || url.contains("qianfan") -> return ThinkingDialect.ENABLE_THINKING
            url.contains("xf-yun") || url.contains("spark-api") -> return ThinkingDialect.NONE
            url.contains("deepseek") -> return ThinkingDialect.THINKING_OBJECT
            url.contains("moonshot") -> return ThinkingDialect.THINKING_OBJECT
            url.contains("bigmodel") || url.contains("zhipu") -> return ThinkingDialect.THINKING_OBJECT
            url.contains("volces") || url.contains("volcengine") -> return ThinkingDialect.THINKING_OBJECT
            url.contains("hunyuan") -> return ThinkingDialect.THINKING_OBJECT
            url.contains("minimax") -> return ThinkingDialect.REASONING_EFFORT
            url.contains("stepfun") -> return ThinkingDialect.REASONING_EFFORT
            url.contains("siliconflow") -> return ThinkingDialect.ENABLE_THINKING
        }

        // 2) No decisive host (relay, LAN box, or a bare domain): the model id decides.
        return when {
            model.contains("deepseek") -> ThinkingDialect.THINKING_OBJECT
            model.contains("kimi") || model.contains("moonshot") -> ThinkingDialect.THINKING_OBJECT
            model.contains("glm") -> ThinkingDialect.THINKING_OBJECT
            model.contains("doubao") || model.contains("seed-") -> ThinkingDialect.THINKING_OBJECT
            model.contains("hunyuan") -> ThinkingDialect.THINKING_OBJECT
            model.contains("qwen") || model.startsWith("qwq") -> ThinkingDialect.ENABLE_THINKING
            model.contains("ernie") -> ThinkingDialect.ENABLE_THINKING
            model.contains("minimax") || model.startsWith("abab") -> ThinkingDialect.REASONING_EFFORT
            model.contains("step-") -> ThinkingDialect.REASONING_EFFORT
            else -> ThinkingDialect.REASONING_EFFORT
        }
    }
}
