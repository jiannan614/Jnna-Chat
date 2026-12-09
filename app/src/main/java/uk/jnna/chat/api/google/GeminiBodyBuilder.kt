package uk.jnna.chat.api.google

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.model.ModelThinkingCapability
import uk.jnna.chat.model.ThinkingResolution

/**
 * Serializes one `generateContent` request body.
 *
 * The thinking shape follows the model's own family, decided by [geminiThinkingForm] and never by a
 * guess: `thinkingLevel` on a 2.5 model is an error and `thinkingBudget` on a Gemini 4 model is a
 * hard 400, so exactly one of the two is ever emitted. The values themselves come from the app's
 * capability table through [ThinkingResolution], which is what keeps the controls the UI offers and
 * the fields this body sends from disagreeing:
 *
 *  - level family → `thinkingLevel` (`LOW` / `MEDIUM` / `HIGH` / `XHIGH` / `MINIMAL`), always on:
 *    these models cannot turn thinking off, and the resolution already clamps a request for "off"
 *    to the model's cheapest accepted level;
 *  - budget family → `thinkingBudget: 0` when thinking is off and the model allows it, the clamped
 *    budget when one is requested, and nothing at all (the model's dynamic default) otherwise.
 *
 * `includeThoughts` is what makes the stream carry thought parts; without it a thinking model
 * answers with no reasoning at all and the UI's thinking section stays empty.
 */
internal fun buildGeminiRequestJson(
    config: ProviderConfig,
    conversation: GeminiConversation,
    capability: ModelThinkingCapability,
): String {
    val resolved = ThinkingResolution.resolve(
        capability = capability,
        requestedEnabled = config.thinkingEnabled,
        requestedEffort = config.thinkingLevel,
        requestedBudgetEnabled = config.thinkingBudgetEnabled,
        requestedBudgetTokens = config.thinkingBudgetTokens,
    )
    val thinkingConfig = when {
        // A family that documents neither parameter (Gemini 1.x) rejects the whole object.
        !capability.supportsThinkingBudget && !capability.supportsEffort -> null

        geminiThinkingForm(config.modelId) == GeminiThinkingForm.LEVEL -> buildJsonObject {
            put("includeThoughts", true)
            (resolved.effort ?: capability.lowestEffort)?.let { put("thinkingLevel", it.uppercase()) }
        }

        !resolved.enabled -> buildJsonObject { put("thinkingBudget", 0) }

        resolved.budgetTokens != null -> buildJsonObject {
            put("thinkingBudget", resolved.budgetTokens)
            put("includeThoughts", true)
        }

        // No budget requested: the model allocates dynamically (up to its own ceiling).
        else -> buildJsonObject { put("includeThoughts", true) }
    }

    val generationConfig = buildJsonObject {
        // Gemini 3.8 removed temperature / top_p / top_k; sending them is a 400.
        if (capability.supportsSamplingParams) {
            config.temperature?.let { put("temperature", it) }
            config.topP?.let { put("topP", it) }
        }
        config.maxTokens?.takeIf { it > 0 }?.let { put("maxOutputTokens", it) }
        thinkingConfig?.let { put("thinkingConfig", it) }
        if (ModelImageCapabilityResolver.isChatInlineImageModel(config.modelId)) {
            // The image tiers answer inside the chat turn: without this the model returns text only,
            // and the reply looks like a refusal to draw. Camel case, per the generateContent schema.
            put(
                "responseModalities",
                buildJsonArray {
                    add(JsonPrimitive("TEXT"))
                    add(JsonPrimitive("IMAGE"))
                },
            )
        }
    }

    val root = buildJsonObject {
        put("contents", conversation.contents)
        conversation.systemInstruction?.let { put("systemInstruction", it) }
        put("generationConfig", generationConfig)
        if (config.deepseekWebSearchEnabled) {
            put(
                "tools",
                buildJsonArray {
                    add(buildJsonObject { put(GEMINI_SEARCH_TOOL_NAME, buildJsonObject { }) })
                },
            )
        }
    }
    return Json.encodeToString(JsonObject.serializer(), root)
}
