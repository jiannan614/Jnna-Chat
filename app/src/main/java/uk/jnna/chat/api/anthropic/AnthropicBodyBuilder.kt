package uk.jnna.chat.api.anthropic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.ToolParameters
import uk.jnna.chat.api.ToolProperty
import uk.jnna.chat.model.ModelThinkingCapability
import uk.jnna.chat.model.ThinkingResolution

/**
 * `cache_control` for one block, or null when prompt caching is off for this request.
 *
 * Only the two documented TTLs are emitted; anything else falls back to the protocol default by
 * omitting `ttl` entirely, because an unknown TTL string is a 400.
 */
internal fun anthropicCacheControl(config: ProviderConfig): JsonObject? {
    if (!config.anthropicCacheEnabled) return null
    val ttl = config.anthropicCacheTtl.trim().lowercase()
    return buildJsonObject {
        put("type", "ephemeral")
        if (ttl == "5m" || ttl == "1h") put("ttl", ttl)
    }
}

/**
 * Serializes one Messages request body.
 *
 * Every thinking shape here follows the app's own Anthropic capability table
 * ([uk.jnna.chat.model.ModelThinkingCapabilityDefaults]) through [ThinkingResolution], so the
 * controls the UI offers and the fields this body sends can never disagree:
 *
 *  - thinking off          → `thinking: {"type": "disabled"}` (only when the model allows it);
 *  - budget requested      → `thinking: {"type": "enabled", "budget_tokens": N}`;
 *  - effort selector model → `output_config: {"effort": …}` and **no** `thinking` object.
 *
 * Budget and effort are never sent together even when a capability claims both are allowed: the
 * protocol rejects the combination, and an undocumented model id gets the permissive capability.
 */
internal fun buildAnthropicRequestJson(
    config: ProviderConfig,
    conversation: AnthropicConversation,
    capability: ModelThinkingCapability,
): String {
    val resolved = ThinkingResolution.resolve(
        capability = capability,
        requestedEnabled = config.thinkingEnabled,
        requestedEffort = config.thinkingLevel,
        requestedBudgetEnabled = config.thinkingBudgetEnabled,
        requestedBudgetTokens = config.thinkingBudgetTokens,
    )
    val budgetTokens = resolved.budgetTokens
        ?.takeIf { resolved.enabled }
        ?.coerceAtLeast(ANTHROPIC_MIN_BUDGET_TOKENS)
    // A model that documents neither a budget nor an effort selector predates extended thinking and
    // rejects the whole `thinking` object, so the field is omitted rather than sent and refused.
    val supportsThinkingWire = capability.supportsThinkingBudget || capability.supportsEffort
    val thinking = when {
        !supportsThinkingWire -> null
        !resolved.enabled -> buildJsonObject { put("type", "disabled") }
        budgetTokens != null -> buildJsonObject {
            put("type", "enabled")
            put("budget_tokens", budgetTokens)
        }
        // An effort-only model states its depth in output_config; the thinking object would then be
        // redundant, and a budget-only model still needs an explicit enabled budget.
        resolved.effort != null -> null
        else -> buildJsonObject {
            put("type", "enabled")
            put("budget_tokens", config.thinkingBudgetTokens.coerceAtLeast(ANTHROPIC_MIN_BUDGET_TOKENS))
        }
    }
    val outputConfig = resolved.effort
        ?.takeIf { resolved.enabled && budgetTokens == null && capability.supportsEffort }
        ?.let { effort -> buildJsonObject { put("effort", effort) } }

    // `max_tokens` is mandatory, counts thinking tokens too, and must exceed the thinking budget.
    val effectiveBudget = budgetTokens
        ?: if (thinking?.get("type")?.let { (it as? JsonPrimitive)?.content } == "enabled") {
            config.thinkingBudgetTokens.coerceAtLeast(ANTHROPIC_MIN_BUDGET_TOKENS)
        } else {
            null
        }
    val requestedMaxTokens = config.maxTokens?.takeIf { it > 0 } ?: ANTHROPIC_DEFAULT_MAX_TOKENS
    val maxTokens = if (effectiveBudget != null) {
        maxOf(requestedMaxTokens, effectiveBudget + ANTHROPIC_MIN_BUDGET_TOKENS)
    } else {
        requestedMaxTokens
    }

    val tools = anthropicTools(config)

    val root = buildJsonObject {
        put("model", config.modelId)
        put("messages", conversation.messages)
        conversation.system?.let { put("system", it) }
        put("max_tokens", maxTokens)
        put("stream", true)
        // temperature / top_p are rejected by models released after Claude Opus 4.6, so they are
        // gated on the capability table instead of being sent and turned into a 400.
        if (capability.supportsSamplingParams) {
            config.temperature?.let { put("temperature", it) }
            config.topP?.let { put("top_p", it) }
        }
        thinking?.let { put("thinking", it) }
        outputConfig?.let { put("output_config", it) }
        if (tools.isNotEmpty()) put("tools", buildJsonArray { tools.forEach { add(it) } })
    }
    return Json.encodeToString(JsonObject.serializer(), root)
}

/**
 * Tool declarations for one request.
 *
 * Hosted search is declared from the request's own switch: the server runs it, so no client tool
 * round exists. A `function` tool that reaches this provider (this app never advertises one) is
 * translated to Anthropic's `input_schema` form; any other hosted tool is passed through with its
 * vendor config, which is exactly the shape the server-tool declaration uses.
 */
internal fun anthropicTools(config: ProviderConfig): List<JsonObject> = buildList {
    if (config.deepseekWebSearchEnabled) {
        add(
            buildJsonObject {
                put("type", ANTHROPIC_WEB_SEARCH_TOOL_TYPE)
                put("name", ANTHROPIC_WEB_SEARCH_TOOL_NAME)
                put("max_uses", ANTHROPIC_WEB_SEARCH_MAX_USES)
            },
        )
    }
    config.tools.orEmpty().forEach { tool ->
        val function = tool.function
        if (tool.type == "function" && function != null) {
            add(
                buildJsonObject {
                    put("name", function.name)
                    put("description", function.description)
                    put("input_schema", toolInputSchema(function.parameters))
                },
            )
        } else if (tool.type != "function") {
            add(
                buildJsonObject {
                    put("type", tool.type)
                    tool.vendorConfig?.forEach { (key, value) -> put(key, value) }
                },
            )
        }
    }
}

/**
 * `input_schema` for one function tool.
 *
 * The shared [ToolParametersSerializer] writes the declared schema verbatim but, like every
 * serializer under the default `Json`, drops a field that equals its default — and `type` is the
 * one field Anthropic requires. So the schema is written here with `type` guaranteed.
 */
internal fun toolInputSchema(parameters: ToolParameters): JsonObject {
    val declared = parameters.schema
    if (declared != null) {
        return if (declared.containsKey("type")) {
            declared
        } else {
            JsonObject(declared + ("type" to JsonPrimitive("object")))
        }
    }
    return buildJsonObject {
        put("type", parameters.type.ifBlank { "object" })
        put(
            "properties",
            JsonObject(
                parameters.properties.mapValues { (_, property) ->
                    Json.encodeToJsonElement(ToolProperty.serializer(), property)
                },
            ),
        )
        if (parameters.required.isNotEmpty()) {
            put("required", JsonArray(parameters.required.map { JsonPrimitive(it) }))
        }
    }
}
