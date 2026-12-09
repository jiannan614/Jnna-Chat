package uk.jnna.chat.model

/**
 * Wire families that need different thinking parameters. A family is decided by the endpoint
 * protocol, never by the provider's display name.
 */
enum class ThinkingProviderFamily {
    ANTHROPIC,
    OPENAI,
    OPENAI_COMPATIBLE,
    OPENROUTER,
    DEEPSEEK,
    QWEN,
    GROQ,
    GEMINI,
}

/**
 * Built-in capability defaults.
 *
 * Every entry below is taken from the provider's official API documentation; see
 * `.harness/runtime-logs/2026-09-26/provider-field-audit.md` for the source URL of each value. A
 * model id without an entry uses its family default, and an unknown family uses
 * [ModelThinkingCapability.Permissive]. Nothing here can reject a request.
 */
object ModelThinkingCapabilityDefaults {

    private val allEfforts = ThinkingLevels.effortValues

    // Anthropic: output_config.effort accepts low/medium/high/xhigh/max (no "minimal"), thinking
    // accepts enabled{budget_tokens >= 1024} / disabled / adaptive, and temperature/top_k/top_p are
    // deprecated and rejected by models released after Claude Opus 4.6.
    private val anthropic = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "high", "xhigh", "max"),
        supportsThinkingBudget = true,
        minBudgetTokens = 1024,
        supportsEffortWithBudget = false,
        supportsSamplingParams = false,
    )

    // An Anthropic-protocol id with no public documentation: every option stays open. Only the
    // protocol-wide budget floor (budget_tokens >= 1024) is kept.
    private val anthropicUndocumented = ModelThinkingCapability(minBudgetTokens = 1024)

    // OpenAI: ReasoningEffort = none/minimal/low/medium/high/xhigh/max. "none" is expressed by
    // turning thinking off. No token budget parameter exists.
    private val openAi = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = allEfforts,
        supportsThinkingBudget = false,
    )
    private val gpt6Astra = openAi.copy(
        canDisableThinking = false,
        supportedEfforts = listOf("low", "medium", "high", "xhigh", "max"),
    )
    private val gpt6SolLuna = openAi.copy(
        supportedEfforts = listOf("none", "low", "medium", "high", "xhigh", "max"),
    )

    // OpenRouter: reasoning.effort accepts minimal..max plus none; reasoning.max_tokens is the
    // budget form. Per-model limits are published by GET /api/v1/models.
    private val openRouter = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = allEfforts,
        supportsThinkingBudget = true,
        supportsEffortWithBudget = false,
    )

    // DeepSeek: reasoning_effort accepts none/low/high/max; thinking.type toggles thinking.
    private val deepSeek = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "high", "max"),
        supportsThinkingBudget = false,
    )

    // Qwen/DashScope hybrid models: enable_thinking toggles thinking and thinking_budget caps the
    // chain; no effort selector.
    private val qwenHybrid = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        maxBudgetTokens = 32768,
    )

    // Qwen3.8 effort group: reasoning_effort accepts low/medium/xhigh, "none" disables thinking, and
    // reasoning_effort with thinking_budget in the same request is rejected.
    private val qwen38Effort = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "xhigh"),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        maxBudgetTokens = 32768,
        supportsEffortWithBudget = false,
    )

    // Groq: reasoning_effort accepts low/medium/high for GPT-OSS and Qwen 3.8 27B; none/default are
    // Qwen-only. No token budget parameter exists.
    private val groq = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = listOf("low", "medium", "high"),
        supportsThinkingBudget = false,
    )

    // Gemini 2.5 and older: thinking_budget only (thinking_level is an error on these models), and
    // `0` turns thinking off on Flash / Flash-Lite.
    private val geminiBudget = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = true,
        minBudgetTokens = 1,
        maxBudgetTokens = 24576,
        supportsEffortWithBudget = false,
    )
    // 2.5 Pro documents a 128-token floor and cannot disable thinking at all: budget 0 is a 400.
    private val gemini25Pro = geminiBudget.copy(
        canDisableThinking = false,
        minBudgetTokens = 128,
        maxBudgetTokens = 32768,
    )
    private val gemini25FlashLite = geminiBudget.copy(minBudgetTokens = 512)

    // Gemini 1.x predates the thinking parameters entirely; sending a thinkingConfig is rejected.
    private val geminiNoThinking = ModelThinkingCapability(
        canDisableThinking = true,
        supportedEfforts = emptyList(),
        supportsThinkingBudget = false,
    )

    // Gemini 3 and 4: thinking_level only. thinking_budget is deprecated (intermittent 400 on 3,
    // hard 400 on 4), MINIMAL is absent on 4 and on the 3.x ids that document it away, and none of
    // these models can turn thinking off — the cheapest accepted level is what "off" resolves to.
    private val geminiLevel = ModelThinkingCapability(
        canDisableThinking = false,
        supportedEfforts = listOf("minimal", "low", "medium", "high"),
        supportsThinkingBudget = false,
        supportsEffortWithBudget = false,
    )
    private val geminiLevelNoMinimal = geminiLevel.copy(
        supportedEfforts = listOf("low", "medium", "high"),
    )
    private val gemini4XHighModels = setOf("neon", "hydrogen")

    fun familyDefault(family: ThinkingProviderFamily): ModelThinkingCapability = when (family) {
        ThinkingProviderFamily.ANTHROPIC -> anthropic
        ThinkingProviderFamily.OPENAI -> openAi
        ThinkingProviderFamily.OPENAI_COMPATIBLE -> ModelThinkingCapability.Permissive
        ThinkingProviderFamily.OPENROUTER -> openRouter
        ThinkingProviderFamily.DEEPSEEK -> deepSeek
        ThinkingProviderFamily.QWEN -> qwenHybrid
        ThinkingProviderFamily.GROQ -> groq
        ThinkingProviderFamily.GEMINI -> geminiBudget
    }

    /**
     * Documented per-model refinements. Only ids whose behaviour is stated by the provider's own
     * documentation appear here; everything else keeps the family default.
     */
    fun forModel(family: ThinkingProviderFamily, modelId: String): ModelThinkingCapability {
        val model = modelId.trim().lowercase()
        return when (family) {
            ThinkingProviderFamily.ANTHROPIC -> anthropicCapability(model)
            ThinkingProviderFamily.OPENAI -> when (model) {
                "gpt-6-astra" -> gpt6Astra
                "gpt-6-sol", "gpt-6-luna" -> gpt6SolLuna
                else -> openAi
            }
            ThinkingProviderFamily.QWEN -> qwenCapability(model)
            ThinkingProviderFamily.GROQ -> groqCapability(model)
            ThinkingProviderFamily.GEMINI -> geminiCapability(model)
            else -> familyDefault(family)
        }
    }

    /**
     * Gemini generations disagree on which thinking parameter exists at all:
     *  - 1.x predates thinking and rejects a `thinkingConfig`;
     *  - 2.5 takes `thinking_budget` (0 disables it on Flash / Flash-Lite, Pro has a 128 floor and
     *    cannot disable it) and rejects `thinking_level`;
     *  - 3.x takes `thinking_level`, where MINIMAL exists on Flash but not on the Pro ids or 3.8;
     *  - 4.x takes `thinking_level` with LOW/MEDIUM/HIGH (XHIGH on the ids that document it) and
     *    rejects both MINIMAL and `thinking_budget`.
     * The level families also cannot turn thinking off, and 3.8 removed temperature / top_p / top_k.
     */
    private fun geminiCapability(model: String): ModelThinkingCapability {
        if (model.startsWith("gemini-1") || model.contains("/gemini-1")) return geminiNoThinking
        val isLevelFamily = model.startsWith("gemini-3") || model.startsWith("gemini-4") ||
            model.contains("/gemini-3") || model.contains("/gemini-4")
        if (!isLevelFamily) {
            return when {
                model.contains("2.5-pro") -> gemini25Pro
                model.contains("2.5-flash-lite") -> gemini25FlashLite
                else -> geminiBudget
            }
        }
        val isGemini4 = model.startsWith("gemini-4") || model.contains("/gemini-4")
        val withoutMinimal = isGemini4 ||
            model.contains("3.8") ||
            model.contains("3.9") ||
            model.contains("3-pro") ||
            model.contains("3.1-pro")
        val base = if (withoutMinimal) geminiLevelNoMinimal else geminiLevel
        val withXHigh = if (isGemini4 && gemini4XHighModels.any { model.contains(it) }) {
            base.copy(supportedEfforts = base.supportedEfforts + "xhigh")
        } else {
            base
        }
        return if (model.contains("3.8")) {
            withXHigh.copy(supportsSamplingParams = false)
        } else {
            withXHigh
        }
    }

    /**
     * Claude generations differ in which thinking parameters exist at all:
     *  - 3.0/3.5 predate extended thinking and still accept temperature/top_p;
     *  - 3.7 through 4.5 take `thinking.enabled` with `budget_tokens` and no effort selector;
     *  - 4.6 adds `output_config.effort` while still accepting the sampling parameters;
     *  - later models take effort and reject temperature/top_k/top_p.
     * An id Agora has no documentation for gets every option.
     */
    private fun anthropicCapability(model: String): ModelThinkingCapability = when {
        !model.startsWith("claude") -> anthropicUndocumented

        listOf("claude-3-opus", "claude-3-sonnet", "claude-3-haiku", "claude-3-5-")
            .any { model.startsWith(it) } -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = emptyList(),
            supportsThinkingBudget = false,
            supportsSamplingParams = true,
        )

        // Checked before the dated 4.x markers so a dated 4.6 id cannot fall into the budget list.
        model.contains("4-6") || model.contains("4.6") ->
            anthropic.copy(supportsSamplingParams = true)

        listOf("claude-3-7", "-4-0", "-4-1", "-4-5", "4.0", "4.1", "4.5", "-4-2025")
            .any { model.contains(it) } -> ModelThinkingCapability(
            canDisableThinking = true,
            supportedEfforts = emptyList(),
            supportsThinkingBudget = true,
            minBudgetTokens = 1024,
            supportsEffortWithBudget = false,
            supportsSamplingParams = true,
        )

        // No public reference documents this id (for example claude-opus-5 or claude-mythos-5), so
        // every option stays available and the user decides what the endpoint accepts.
        else -> anthropicUndocumented
    }

    private fun qwenCapability(model: String): ModelThinkingCapability = when {
        // Effort group documented together in the compatible-mode reference.
        model == "qwen3.8-max" || model.startsWith("qwen3.8-max-") ||
            model == "qwen3.8-flash" || model.startsWith("qwen3.8-flash-") ||
            model == "qwen3.8-27b" || model == "qwen3.8-2.4t-a95b" -> qwen38Effort

        // glm-5.3 always thinks (enable_thinking must be true) and ignores thinking_budget;
        // reasoning_effort accepts low/high/max with max as the default.
        model.startsWith("glm-5.3") || model.startsWith("zhipu/glm-5.3") ->
            ModelThinkingCapability(
                canDisableThinking = false,
                supportedEfforts = listOf("low", "high", "max"),
                supportsThinkingBudget = false,
            )

        // DeepSeek and Kimi models served through DashScope expose the DeepSeek effort set.
        model.startsWith("deepseek-v4") || model.startsWith("kimi/kimi-k3") ||
            model == "kimi-k3" ->
            deepSeek.copy(supportsThinkingBudget = true, maxBudgetTokens = 32768)

        // Documented thinking-only Qwen snapshots: enable_thinking cannot be false.
        model in qwenThinkingOnlyModels || model.startsWith("qwq-plus-") ->
            qwenHybrid.copy(canDisableThinking = false)

        // Qwen hybrid series (qwen-plus, qwen3.6-plus, ...): documented enable_thinking toggle
        // plus thinking_budget.
        model.startsWith("qwen") -> qwenHybrid

        // A third-party id served through DashScope with no documentation: offer every option
        // and let the user decide.
        else -> ModelThinkingCapability.Permissive
    }

    private val qwenThinkingOnlyModels = setOf(
        "qwen3.7-max-preview", "qwen3.7-max-2026-05-17", "qwen3-next-80b-a3b-thinking",
        "qwen3-235b-a22b-thinking-2507", "qwen3-30b-a3b-thinking-2507", "qwq-plus",
    )

    private fun groqCapability(model: String): ModelThinkingCapability = when {
        // GPT-OSS does not accept reasoning_effort "none"; reasoning is hidden with
        // include_reasoning=false instead of being turned off.
        model.startsWith("openai/gpt-oss") -> groq.copy(canDisableThinking = false)

        // Qwen 3.6 27B documents exactly one enabled value, "default", plus "none" to turn
        // reasoning off.
        model == "qwen/qwen3.6-27b" -> groq.copy(supportedEfforts = listOf("default"))

        // Qwen 3.8 27B documents low/medium/high plus "none".
        model == "qwen/qwen3.8-27b" -> groq

        // Undocumented id: every effort level and the off switch stay available. Groq has no
        // token-budget parameter at all, so a budget control would send nothing.
        else -> ModelThinkingCapability.Permissive.copy(supportsThinkingBudget = false)
    }
}
