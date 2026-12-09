package uk.jnna.chat.api

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.data.BodySearchField
import uk.jnna.chat.data.EffortField
import uk.jnna.chat.data.SamplingField
import uk.jnna.chat.data.SamplingSpec
import uk.jnna.chat.data.SearchSpec
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.ThinkingSpec
import uk.jnna.chat.data.TokenField
import uk.jnna.chat.data.VendorDialect
import uk.jnna.chat.data.VendorDialectTable
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.api.util.resolvedThinking
import uk.jnna.chat.model.ResolvedThinking

/**
 * Projects the user's thinking toggle, web-search switch and sampling sliders onto one domestic
 * vendor's wire dialect.
 *
 * Chat Completions is "OpenAI compatible" only up to the message envelope — the reasoning switch
 * has five shapes, the search switch is vendor-private, and the length-limit and sampling fields
 * differ per vendor (see [VendorDialectTable] for the transcribed table). This adapter holds no
 * vendor knowledge of its own: it reads one [VendorDialect] and projects it, so a vendor change is
 * a table edit rather than a new branch here.
 *
 * [VendorFlavor.GENERIC] / [VendorFlavor.AUTO] have no dialect and return `null`: the caller keeps
 * the pre-flavor OpenAI-standard path, which is all this app can honestly send to an endpoint it
 * does not recognise.
 *
 * Web-search notes per flavor:
 *  - DEEPSEEK / GLM / SPARK declare provider-hosted tools; the tool objects are built by
 *    [uk.jnna.chat.api.resolveHostedSearchTools] because they ride in `ProviderConfig.tools`, so
 *    this adapter leaves the request untouched for them.
 *  - HUNYUAN / QWEN / ERNIE read top-level body fields, which only this adapter can add. QWEN also
 *    covers the models DashScope hosts: they search through the same `enable_search` body switch
 *    (and think through `enable_thinking`), never through the official endpoint's hosted tool.
 *  - DOUBAO / KIMI / MINIMAX / STEP have no Chat-side search switch (Responses-only or an
 *    independent search API), so their toggle stays off in the UI and nothing is injected.
 */
internal object DomesticRequestAdapter {

    /** True when [modelId] is one the vendor documents as accepting its web-search switch. */
    fun webSearchModelSupported(flavor: VendorFlavor, modelId: String): Boolean {
        val model = modelId.lowercase()
        return when (flavor) {
            VendorFlavor.DEEPSEEK -> model.contains("flash")
            VendorFlavor.HUNYUAN -> model.contains("hy3") || model.contains("hy4")
            // DashScope hosts other vendors' models too: its own DeepSeek deployment searches with
            // the same body switch as Qwen, and is *not* the official endpoint's hosted tool.
            VendorFlavor.QWEN -> model.contains("qwen") || model.startsWith("qwq") ||
                isDashScopeDeepSeekModel(model)
            VendorFlavor.GLM -> model.contains("glm")
            VendorFlavor.ERNIE -> model.contains("ernie")
            VendorFlavor.SPARK -> model.contains("spark")
            // MiniMax searches through the Responses transport, which every M-series model speaks.
            VendorFlavor.MINIMAX -> true
            // A hand-added endpoint is not offered search at all (see VendorFlavor.GENERIC), so
            // there is no model gate to pass.
            else -> false
        }
    }

    /**
     * DeepSeek families Bailian documents as supporting `enable_search`.
     *
     * This is a positive list on purpose. Bailian ships new model ids at its own pace, and a
     * permissive rule ("anything containing `deepseek`") would send `enable_search` to the
     * `deepseek-r1-distill-*` line, which does not search — the endpoint would then answer from
     * memory while the UI showed the switch as on. **A new search-capable model id needs a line
     * here**; until then it fails closed (switch visible, disabled, explained).
     */
    private fun isDashScopeDeepSeekModel(modelId: String): Boolean {
        val model = modelId.lowercase().trim()
        if (!model.startsWith("deepseek-")) return false
        // Bailian's support list excludes the distilled R1 line explicitly.
        if (model.contains("distill") || model.startsWith("deepseek-r1")) return false
        val family = model.removePrefix("deepseek-")
        // v4 pro/flash (including point releases such as v4.1-flash) and the v3.2 line.
        return DASH_SCOPE_DEEPSEEK_FAMILY.matches(family) || DASH_SCOPE_DEEPSEEK_V3.matches(family)
    }

    private val DASH_SCOPE_DEEPSEEK_FAMILY = Regex("""^v4(?:\.\d+)*-(?:pro|flash)(?:-[a-z0-9.]+)*$""")

    private val DASH_SCOPE_DEEPSEEK_V3 = Regex("""^v3\.2(?:\.\d+)*$""")

    /** Convenience overload for the UI, which knows a model id but not the resolved flavor. */
    fun webSearchModelSupported(
        explicit: VendorFlavor,
        baseUrl: String?,
        modelId: String,
    ): Boolean {
        val flavor = VendorFlavorResolver.resolve(explicit, baseUrl, modelId)
        return flavor.supportsChatWebSearch && webSearchModelSupported(flavor, modelId)
    }

    /**
     * Returns the adapted request for a domestic flavor, or `null` when the flavor has no dialect
     * ([VendorFlavor.GENERIC] / [VendorFlavor.AUTO] / SiliconFlow) and the caller should keep its
     * legacy path.
     */
    fun apply(
        request: OpenAiChatRequest,
        config: ProviderConfig,
        flavor: VendorFlavor,
    ): OpenAiChatRequest? {
        val dialect = VendorDialectTable.of(flavor) ?: return null
        val resolved = config.resolvedThinking(dialect.thinkingCapability(config.modelId))
        val disabled = resolved.disabled
        // A vendor that publishes its own mapping table wins over nearest-effort clamping.
        val effort = when {
            disabled -> null
            dialect.effortOverride != null -> dialect.effortOverride.invoke(config.thinkingLevel)
            else -> resolved.effort
        }
        return request.projectThinking(config, dialect, resolved, disabled, effort)
            .withWebSearchExtras(config, dialect)
            .withLengthField(dialect)
            .withSamplingPolicy(dialect.sampling(config.modelId), disabled)
    }

    /**
     * Writes the reasoning switch and the effort level in the shape this vendor reads.
     *
     * The five shapes are the whole point of the table: an object switch, a boolean plus a budget,
     * an effort-only field whose off value means "off", a nested output config, and nothing at all.
     *
     * `internal` rather than `private` so a test can project a hand-built dialect: the defensive
     * branches of [ThinkingSpec.EffortPlain] ("off omits the field", "no effort omits the field")
     * are unreachable through the shipped entries, whose capabilities forbid disabling thinking and
     * always resolve an effort.
     */
    internal fun OpenAiChatRequest.projectThinking(
        config: ProviderConfig,
        dialect: VendorDialect,
        resolved: ResolvedThinking,
        disabled: Boolean,
        effort: String?,
    ): OpenAiChatRequest = when (val spec = dialect.thinking(config.modelId)) {
        is ThinkingSpec.ObjectSwitch -> {
            // "auto" is only ever sent when the user asked for it by name: it is a third state of
            // the switch, not an effort level, so no effort is sent alongside it.
            val wantsAuto = !disabled && spec.auto != null &&
                config.thinkingLevel.trim().lowercase() == "auto"
            val type = when {
                disabled -> spec.disabled
                wantsAuto -> spec.auto.orEmpty()
                else -> spec.enabled
            }
            val effortToSend = if (disabled || wantsAuto) null else effort
            val withSwitch = copy(thinking = OpenAiThinking(type = type))
            if (effortToSend != null && spec.effortField == EffortField.REASONING_EFFORT) {
                withSwitch.copy(reasoningEffort = effortToSend)
            } else {
                withSwitch
            }
        }
        is ThinkingSpec.EnableThinking -> {
            // `thinking_budget` and `reasoning_effort` are mutually exclusive per vendor docs: an
            // explicit budget request wins, otherwise the effort names are sent.
            val budget = if (disabled) null else resolved.budgetTokens
            val withSwitch = copy(enableThinking = !disabled)
            when {
                budget != null -> withSwitch.copy(thinkingBudget = budget)
                effort != null && spec.effortField == EffortField.REASONING_EFFORT ->
                    withSwitch.copy(reasoningEffort = effort)
                else -> withSwitch
            }
        }
        is ThinkingSpec.EffortOnly -> {
            val value = if (disabled) {
                spec.offValueFor?.invoke(config.modelId) ?: spec.offValue
            } else {
                effort
            }
            if (value == null) this else withEffort(spec.effortField, value)
        }
        // No off value exists: "thinking off" and "no effort selected" both omit the field, so the
        // vendor default stands. OpenAI's reasoning models reject an invented off string.
        is ThinkingSpec.EffortPlain ->
            if (disabled || effort == null) this else withEffort(EffortField.REASONING_EFFORT, effort)
        is ThinkingSpec.OutputConfig -> copy(
            outputConfig = buildJsonObject { put(spec.key, effort ?: "low") },
        )
        ThinkingSpec.None -> this
    }

    private fun OpenAiChatRequest.withEffort(field: EffortField?, value: String): OpenAiChatRequest =
        when (field) {
            EffortField.REASONING_EFFORT -> copy(reasoningEffort = value)
            EffortField.OUTPUT_CONFIG_EFFORT -> copy(
                outputConfig = buildJsonObject { put("effort", value) },
            )
            EffortField.NONE, null -> this
        }

    /** Adds the top-level body fields a body-switch vendor reads. */
    private fun OpenAiChatRequest.withWebSearchExtras(
        config: ProviderConfig,
        dialect: VendorDialect,
    ): OpenAiChatRequest {
        if (!config.deepseekWebSearchEnabled) return this
        if (!webSearchModelSupported(dialect.flavor, config.modelId)) return this
        val spec = dialect.search
        if (spec !is SearchSpec.ChatBody) return this
        val payload = spec.payload(true) ?: return this
        return when (spec.field) {
            BodySearchField.WEB_SEARCH_OPTIONS -> copy(webSearchOptions = payload)
            BodySearchField.ENABLE_SEARCH -> copy(enableSearch = true, searchOptions = payload)
            BodySearchField.TOP_WEB_SEARCH -> copy(topWebSearch = payload)
        }
    }

    /**
     * Emits exactly one length-limit field.
     *
     * Ark rejects a request carrying both `max_tokens` and `max_completion_tokens` outright, and
     * DashScope / MiniMax only mark the older one deprecated — so the newer field replaces it
     * rather than joining it.
     */
    private fun OpenAiChatRequest.withLengthField(dialect: VendorDialect): OpenAiChatRequest {
        val tokens = maxTokens ?: return this
        return when (dialect.token.field) {
            TokenField.MAX_TOKENS -> this
            TokenField.MAX_COMPLETION_TOKENS -> copy(
                maxTokens = null,
                maxCompletionTokens = tokens,
            )
        }
    }

    /**
     * Drops or clamps the sampling fields this endpoint pins or ignores.
     *
     * A slider that cannot change the answer must not reach the wire: DeepSeek ignores
     * `temperature` while thinking, Moonshot rejects anything but its pinned values, and Ark pins
     * both on a couple of specific models. Sending them anyway is how a UI control ends up lying.
     */
    private fun OpenAiChatRequest.withSamplingPolicy(
        spec: SamplingSpec,
        disabled: Boolean,
    ): OpenAiChatRequest {
        val drop = spec.dropAlways + if (disabled) emptySet() else spec.dropWhenThinking
        var result = this
        if (SamplingField.TEMPERATURE in drop) result = result.copy(temperature = null)
        if (SamplingField.PRESENCE_PENALTY in drop) result = result.copy(presencePenalty = null)
        if (SamplingField.FREQUENCY_PENALTY in drop) result = result.copy(frequencyPenalty = null)
        val topPRange = if (disabled) null else spec.topPWhenThinking
        return when {
            SamplingField.TOP_P in drop -> result.copy(topP = null)
            topPRange != null && result.topP != null ->
                result.copy(topP = result.topP!!.coerceIn(topPRange))
            else -> result
        }
    }

    /**
     * The sampling policy of one flavor, shared with the built-in DeepSeek provider.
     *
     * The built-in provider builds its own body and never reaches [apply], so without this it would
     * keep sending `temperature` on a thinking request — the exact case DeepSeek documents as "no
     * effect". One implementation, two call sites, no drift.
     */
    internal fun stripThinkingUnsafeSampling(
        request: OpenAiChatRequest,
        flavor: VendorFlavor,
        modelId: String,
        thinkingEnabled: Boolean,
    ): OpenAiChatRequest {
        val spec = VendorDialectTable.of(flavor)?.sampling?.invoke(modelId) ?: return request
        return request.withSamplingPolicy(spec, disabled = !thinkingEnabled)
    }

    /**
     * Compatibility mode: the request a hand-added endpoint receives.
     *
     * Only the field the OpenAI Chat Completions reference actually defines for reasoning is ever
     * emitted — `reasoning_effort`. Nothing vendor-private is guessed: no `thinking.type`, no
     * `enable_thinking`, no `thinking_budget`, no `enable_search`, no hosted tool declarations, and
     * no `web_search_options` either, because a hand-added endpoint is not offered search at all
     * ([VendorFlavor.GENERIC] has no search transport). An endpoint that does not implement
     * `reasoning_effort` rejects the request, which is why the settings page tells the user to
     * switch thinking off and try again.
     *
     * `thinkingDialect = NONE` suppresses even `reasoning_effort`; the Ollama preset uses it so a
     * local model never receives a field its template does not know.
     */
    fun applyCompatibilityMode(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest = request.copy(
        reasoningEffort = compatibilityReasoningEffort(config),
    )

    /** Maps the app's six effort levels onto the four the OpenAI reference defines. */
    internal fun compatibilityReasoningEffort(config: ProviderConfig): String? {
        if (!config.thinkingEnabled) return null
        if (config.thinkingDialect == ThinkingDialect.NONE) return null
        return when (config.thinkingLevel.trim().lowercase()) {
            "minimal" -> "minimal"
            "low" -> "low"
            "high", "xhigh", "max" -> "high"
            else -> "medium"
        }
    }
}
