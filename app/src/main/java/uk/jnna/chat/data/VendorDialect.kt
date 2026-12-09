package uk.jnna.chat.data

import kotlinx.serialization.json.JsonObject
import uk.jnna.chat.model.ModelThinkingCapability

/**
 * One vendor's request-body dialect, as data rather than as a `when (flavor)` branch.
 *
 * The domestic vendors all speak OpenAI-compatible Chat Completions, but the fields that matter
 * differ in five independent layers (see [VendorDialectTable] for the whole table). Each layer is a
 * separate spec here, so adding a vendor is a table entry and not a new branch:
 *
 *  - [thinking]: the shape of the reasoning switch and the field carrying effort levels;
 *  - [thinkingCapability]: which efforts the model accepts — **model-level**, because the same
 *    vendor documents different enums per model;
 *  - [search]: how web search is declared;
 *  - [token]: which length-limit field the endpoint reads;
 *  - [sampling]: which sampling parameters the endpoint pins or silently ignores.
 *
 * Three of the five are functions of the model id on purpose: one endpoint routinely serves models
 * with different enums (TokenHub hosts Hy3, Hy4, DeepSeek and GLM; Ark hosts Doubao, DeepSeek and
 * GLM; Moonshot ships K2.x with an object switch and K3 with an effort enum only). A vendor-level
 * constant would have to guess, and guessing is what produces the 400s this table exists to remove.
 *
 * Nothing here performs IO or touches Android types; projection lives in `DomesticRequestAdapter`.
 */
internal data class VendorDialect(
    val flavor: VendorFlavor,
    val thinking: (String) -> ThinkingSpec,
    val thinkingCapability: (String) -> ModelThinkingCapability,
    val search: SearchSpec,
    val token: TokenSpec,
    val sampling: (String) -> SamplingSpec,
    /**
     * Replaces the capability-clamped effort with the vendor's own documented mapping table.
     *
     * DeepSeek publishes an explicit many-to-one table (minimal→low, medium/xhigh→high, ultra→max)
     * that `nearestEffort` cannot reproduce — nearest-effort sends `xhigh` as `max` and `ultra` as
     * `high`, both wrong. When a dialect declares this, the raw user level goes through the table
     * instead of through [ModelThinkingCapability.nearestEffort].
     */
    val effortOverride: ((String) -> String?)? = null,
)

/**
 * The shape of the reasoning switch, plus the field that carries effort levels.
 *
 * Switch and effort are deliberately separate: DeepSeek toggles through `thinking.type` while
 * levelling through a top-level `reasoning_effort`, and Hunyuan has no switch field at all — its
 * "off" is an effort value. Collapsing the two into one spec would lose exactly that distinction.
 */
internal sealed interface ThinkingSpec {

    /**
     * `{"thinking": {"type": <enabled|disabled|auto>}}` plus a top-level effort field.
     * DeepSeek / Doubao / GLM / ERNIE / Spark / Kimi-K2.x / MiniMax.
     */
    data class ObjectSwitch(
        val enabled: String = "enabled",
        val disabled: String = "disabled",
        /** Doubao documents a third state; null for vendors that only accept two. */
        val auto: String? = null,
        /** Top-level field carrying the effort level, or null when the vendor has none. */
        val effortField: EffortField? = EffortField.REASONING_EFFORT,
    ) : ThinkingSpec

    /**
     * `enable_thinking: true|false` plus an effort field, with an explicit token budget that is
     * **mutually exclusive** with the effort enum (Qwen documents that sending both errors).
     */
    data class EnableThinking(
        val field: String = "enable_thinking",
        val budgetField: String = "thinking_budget",
        val effortField: EffortField = EffortField.REASONING_EFFORT,
    ) : ThinkingSpec

    /**
     * No switch field: the effort field alone carries on/off, with the off value meaning "off".
     * Kimi K3 (always thinks, no off value) and Hunyuan (off is an effort value).
     */
    data class EffortOnly(
        val offValue: String?,
        val effortField: EffortField = EffortField.REASONING_EFFORT,
        /**
         * Per-model off value for endpoints that serve models with different off enums.
         *
         * TokenHub is the reason this exists: Hy3/Hy4 turn thinking off with `no_think`, while the
         * DeepSeek models on the same host use `none`, and a GLM model has no effort-level off at
         * all. Returning null means "do not send the field", which keeps the vendor default instead
         * of a guaranteed 400.
         */
        val offValueFor: ((String) -> String?)? = null,
    ) : ThinkingSpec

    /** StepFun: `output_config: {"effort": ...}`; there is no separate switch. */
    data class OutputConfig(val key: String = "effort") : ThinkingSpec

    /**
     * The effort field alone, with **no off value at all**: an enabled request with an effort sends
     * it, and both "thinking off" and "no effort selected" send nothing, leaving the vendor default
     * in charge.
     *
     * This is the difference from [EffortOnly], which writes an `offValue` string to turn thinking
     * off. OpenAI's reasoning models document no such value — an unknown effort string is a 400 —
     * so "off" has to mean "omit the field".
     *
     * [field] names the wire field the projection writes. Only the OpenAI-standard
     * `reasoning_effort` exists today; the projection is keyed on it, and a future vendor that
     * needs another name must add its branch there.
     */
    data class EffortPlain(val field: String = "reasoning_effort") : ThinkingSpec

    /** The vendor exposes no reasoning control at all. */
    data object None : ThinkingSpec
}

/** Which request field carries the effort level. */
internal enum class EffortField {
    /** Top-level `reasoning_effort`. */
    REASONING_EFFORT,

    /** Nested `output_config.effort` (StepFun). */
    OUTPUT_CONFIG_EFFORT,

    /** No effort field; the switch alone is the whole control. */
    NONE,
}

/** How web search is declared on this vendor's endpoint. */
internal sealed interface SearchSpec {

    /**
     * A provider-hosted tool in `tools[]`.
     *
     * The tool object is built by [uk.jnna.chat.api.resolveHostedSearchTools] because it rides in
     * `ProviderConfig.tools` and carries a model gate (DeepSeek serves `deepseek_web_search` on the
     * Flash family only) plus an endpoint-identity check. This entry records which tool type the
     * dialect declares so the table stays the readable index of every vendor's search shape.
     *
     * @param toolType the wire `type`, e.g. `deepseek_web_search` or `web_search`.
     */
    data class ChatTools(val toolType: String) : SearchSpec

    /**
     * Top-level body fields, which only the request adapter can add.
     *
     * @param field which request field(s) carry the switch.
     * @param payload builds the exact body fragment for the switch state.
     */
    data class ChatBody(
        val field: BodySearchField,
        val payload: (enabled: Boolean) -> JsonObject?,
    ) : SearchSpec

    /** The search exists only on the Responses transport, so the request is routed there. */
    data object ResponsesApi : SearchSpec

    /** The vendor needs a separate search call the client would have to orchestrate. */
    data object ClientSide : SearchSpec

    /** No Chat-side search at all. */
    data object None : SearchSpec
}

/** The request field(s) a body-switch vendor reads. */
internal enum class BodySearchField {
    /** Hunyuan / TokenHub: `web_search_options`. */
    WEB_SEARCH_OPTIONS,

    /** DashScope compatible-mode: `enable_search` + `search_options`. */
    ENABLE_SEARCH,

    /** Baidu Qianfan: top-level `web_search`. */
    TOP_WEB_SEARCH,
}

/** Which length-limit field the endpoint reads. */
internal data class TokenSpec(
    val field: TokenField,
    /**
     * True when the vendor rejects a request carrying both length fields.
     *
     * Ark documents that `max_tokens` and `max_completion_tokens` must not both be set ("会直接
     * 报错"). DashScope and MiniMax mark `max_tokens` deprecated rather than rejecting it, but the
     * adapter still emits exactly one field for them, so a reader never has to know which vendor
     * is strict and which is merely dated.
     */
    val exclusive: Boolean = false,
)

internal enum class TokenField {
    /** Legacy `max_tokens`. */
    MAX_TOKENS,

    /** `max_completion_tokens` — counts thinking tokens too; DashScope / Ark / MiniMax. */
    MAX_COMPLETION_TOKENS,
}

/**
 * Which sampling parameters the endpoint pins or silently ignores.
 *
 * Two different vendor behaviours are modelled separately because they need different treatment:
 *
 *  - [dropWhenThinking]: the endpoint accepts the field and ignores it while thinking is on
 *    (DeepSeek: "will not trigger an error but will also have no effect"). Sending it makes a UI
 *    control look effective when it is not, so the adapter drops it.
 *  - [dropAlways]: the endpoint pins the value and **rejects** anything else (Moonshot: temperature
 *    fixed at 1.0, top_p at 0.95, penalties at 0 — "passing any other value returns an error, so do
 *    not pass it explicitly"). Here the field must never reach the wire at all.
 */
internal data class SamplingSpec(
    /** Request fields to omit while thinking is on. */
    val dropWhenThinking: Set<String> = emptySet(),
    /** Request fields to omit unconditionally. */
    val dropAlways: Set<String> = emptySet(),
    /**
     * Effective `top_p` range while thinking, or null to pass it through.
     * DeepSeek flash documents 0.95–1.0, treating anything lower as 0.95.
     */
    val topPWhenThinking: ClosedFloatingPointRange<Float>? = null,
) {
    companion object {
        /** Nothing is dropped: the default for an endpoint with no documented restriction. */
        val Unrestricted = SamplingSpec()
    }
}

/** Wire names of the sampling fields the specs above refer to. */
internal object SamplingField {
    const val TEMPERATURE = "temperature"
    const val TOP_P = "top_p"
    const val FREQUENCY_PENALTY = "frequency_penalty"
    const val PRESENCE_PENALTY = "presence_penalty"
}

/**
 * DeepSeek's documented effort mapping, verbatim from the thinking-mode guide
 * (api-docs.deepseek.com/zh-cn/guides/thinking_mode): the API accepts `low` / `high` / `max` and
 * maps the compatibility aliases itself.
 *
 * | requested | sent |
 * | --- | --- |
 * | minimal, low | low |
 * | medium, high, xhigh | high |
 * | max, ultra | max |
 *
 * This is the single source for both request paths — the built-in provider and the
 * hand-configured DeepSeek endpoint — so the two cannot drift apart. An unrecognised level returns
 * null and no field is sent, which leaves DeepSeek's own default (`high`) in charge.
 */
internal fun deepSeekOfficialEffort(level: String): String? = when (level.trim().lowercase()) {
    "minimal", "low" -> "low"
    "medium", "high", "xhigh" -> "high"
    "max", "ultra" -> "max"
    else -> null
}
