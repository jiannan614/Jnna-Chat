package uk.jnna.chat.api

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.api.util.resolvedThinking
import uk.jnna.chat.model.ModelId

/**
 * Projects the user's thinking toggle and web-search switch onto one domestic vendor's wire
 * dialect. Chat Completions is "OpenAI compatible" only up to the message envelope — the reasoning
 * switch has five shapes and the web-search switch is vendor-private (see the vendor API
 * difference sheet, 2026-11 snapshot). This adapter is the single place where a [VendorFlavor]
 * turns those two toggles into the exact fields its endpoint reads.
 *
 * [GENERIC]/[AUTO] flavors return `null`: the caller keeps the pre-flavor behaviour (the
 * `ThinkingDialectResolver` path), so unknown relays are untouched.
 *
 * Web-search notes per flavor:
 *  - DEEPSEEK / GLM / SPARK declare provider-hosted tools; the tool objects are built by the
 *    request path builder ([uk.jnna.chat.viewmodel.GenerationApiPathBuilder]) because they ride in
 *    `ProviderConfig.tools`, so this adapter leaves the request untouched for them.
 *  - HUNYUAN / QWEN / ERNIE read top-level body fields, which only this adapter can add. QWEN
 *    also covers the DeepSeek models DashScope hosts: they search through the same
 *    `enable_search` body switch (and think through `enable_thinking`), never through the official
 *    endpoint's `deepseek_web_search` tool.
 *  - DOUBAO / KIMI / MINIMAX / STEP have no Chat-side search switch (Responses-only or an
 *    independent search API), so their toggle stays off in the UI and nothing is injected.
 */
internal object DomesticRequestAdapter {

    /** True when [modelId] is one the vendor documents as accepting its web-search switch. */
    fun webSearchModelSupported(flavor: VendorFlavor, modelId: String): Boolean {
        val model = modelId.lowercase()
        return when (flavor) {
            VendorFlavor.DEEPSEEK -> model.contains("flash")
            VendorFlavor.HUNYUAN -> model.contains("hunyuan") || Regex("hy\\d").containsMatchIn(model)
            // DashScope hosts other vendors' models too: its own DeepSeek deployment searches with
            // the same body switch as Qwen, and is *not* the official endpoint's hosted tool.
            VendorFlavor.QWEN -> model.contains("qwen") || model.startsWith("qwq") ||
                isDashScopeDeepSeekModel(model)
            VendorFlavor.GLM -> model.contains("glm")
            VendorFlavor.ERNIE -> model.contains("ernie")
            VendorFlavor.SPARK -> model.contains("spark")
            // MiniMax searches through the Responses transport, which every M-series model speaks.
            VendorFlavor.MINIMAX -> true
            // Compatibility mode: the field is OpenAI's own, so no model-name gate applies.
            VendorFlavor.GENERIC -> true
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
     * Returns the adapted request for a domestic flavor, or `null` when the flavor is
     * [VendorFlavor.GENERIC]/[VendorFlavor.AUTO] and the caller should keep its legacy path.
     */
    fun apply(
        request: OpenAiChatRequest,
        config: ProviderConfig,
        flavor: VendorFlavor,
    ): OpenAiChatRequest? {
        if (flavor == VendorFlavor.AUTO || flavor == VendorFlavor.GENERIC) return null
        val resolved = config.resolvedThinking(flavor.thinkingCapability(config.modelId))
        val disabled = resolved.disabled
        val effort = if (disabled) null else resolved.effort

        val thinkingAdapted = when (flavor) {
            VendorFlavor.DEEPSEEK, VendorFlavor.GLM, VendorFlavor.ERNIE, VendorFlavor.DOUBAO ->
                request.copy(thinking = OpenAiThinking(type = if (disabled) "disabled" else "enabled"))
                    .let { if (effort != null) it.copy(reasoningEffort = effort) else it }
            VendorFlavor.HUNYUAN ->
                // Hunyuan clamps effort by itself; `none` (as a string) is its documented off value.
                request.copy(reasoningEffort = if (disabled) "none" else resolved.effort)
            VendorFlavor.QWEN ->
                // `thinking_budget` and `reasoning_effort` are mutually exclusive per vendor docs:
                // an explicit budget request wins, otherwise the effort names are sent.
                if (config.thinkingBudgetEnabled && resolved.budgetTokens != null) {
                    request.copy(
                        enableThinking = !disabled,
                        thinkingBudget = resolved.budgetTokens,
                    )
                } else {
                    request.copy(enableThinking = !disabled, reasoningEffort = effort)
                }
            VendorFlavor.KIMI ->
                if (config.modelId.contains("k2", ignoreCase = true)) {
                    // K2.x exposes the object switch, not an effort enum (K3 is the reverse).
                    request.copy(
                        thinking = OpenAiThinking(type = if (disabled) "disabled" else "enabled"),
                    )
                } else {
                    // K3 always thinks (canDisableThinking=false upstream): effort is always sent.
                    request.copy(reasoningEffort = resolved.effort)
                }
            VendorFlavor.SPARK ->
                // X2 reads only the thinking.type switch; it has no effort enum.
                request.copy(thinking = OpenAiThinking(type = if (disabled) "disabled" else "enabled"))
            VendorFlavor.MINIMAX ->
                request.copy(
                    thinking = OpenAiThinking(type = if (disabled) "disabled" else "adaptive"),
                ).let { if (effort != null) it.copy(reasoningEffort = effort) else it }
            VendorFlavor.STEP ->
                request.copy(
                    outputConfig = buildJsonObject { put("effort", effort ?: "low") },
                )
            else -> return null
        }

        return thinkingAdapted.withWebSearchExtras(config, flavor)
    }

    private fun OpenAiChatRequest.withWebSearchExtras(
        config: ProviderConfig,
        flavor: VendorFlavor,
    ): OpenAiChatRequest {
        if (!config.deepseekWebSearchEnabled) return this
        if (!webSearchModelSupported(flavor, config.modelId)) return this
        return when (flavor) {
            VendorFlavor.HUNYUAN -> copy(
                webSearchOptions = buildJsonObject {
                    put("enable", true)
                    put("search_source", "lite")
                },
            )
            VendorFlavor.QWEN -> copy(
                enableSearch = true,
                searchOptions = buildJsonObject {
                    put("search_strategy", "max")
                    // Documented source plumbing: without these two the endpoint searches but
                    // returns neither the result list nor the [1] markers the citation strip and
                    // the inline anchors are built from. DashScope-native requests honour them;
                    // a compatible-mode relay that ignores them simply keeps the old behaviour.
                    put("enable_source", true)
                    put("enable_citation", true)
                },
            )
            VendorFlavor.ERNIE -> copy(
                topWebSearch = buildJsonObject {
                    put("enable", true)
                    put("enable_citation", true)
                },
            )
            // DEEPSEEK/GLM/SPARK carry their switches inside provider-hosted tools instead.
            else -> this
        }
    }

    /**
     * Compatibility mode: the request a hand-added endpoint receives.
     *
     * Only fields that the OpenAI Chat Completions reference actually defines are ever emitted —
     * `reasoning_effort` for the thinking toggle and `web_search_options` for the search toggle.
     * Nothing vendor-private is guessed: no `thinking.type`, no `enable_thinking`, no
     * `thinking_budget`, no `enable_search`, no hosted tool declarations. An endpoint that does
     * not implement one of those two fields rejects the request, which is why the settings page
     * tells the user to switch thinking or search off and try again.
     *
     * `thinkingDialect = NONE` suppresses even `reasoning_effort`; the Ollama preset uses it so a
     * local model never receives a field its template does not know.
     */
    fun applyCompatibilityMode(
        request: OpenAiChatRequest,
        config: ProviderConfig,
    ): OpenAiChatRequest = request.copy(
        reasoningEffort = compatibilityReasoningEffort(config),
        webSearchOptions = if (config.deepseekWebSearchEnabled) EMPTY_JSON_OBJECT else null,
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

    private val EMPTY_JSON_OBJECT: JsonObject = buildJsonObject { }
}
