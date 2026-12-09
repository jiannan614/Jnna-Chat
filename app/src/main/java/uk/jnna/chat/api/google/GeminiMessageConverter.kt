package uk.jnna.chat.api.google

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.api.util.Base64FileRegistry
import uk.jnna.chat.api.util.imageMimeType
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import uk.jnna.chat.util.Constants

/** One `generateContent` request body half: the top-level system instruction and `contents`. */
internal data class GeminiConversation(
    val systemInstruction: JsonObject?,
    val contents: JsonArray,
)

/**
 * Projects app history onto the Gemini `contents[]` / `parts[]` wire form.
 *
 * Differences from the OpenAI-compatible projection that this file has to own:
 *
 *  - the system prompt is a **top-level** `systemInstruction` object, never a `system` role turn;
 *  - an assistant turn is `role: "model"`, not `assistant`;
 *  - images are inline `{"inlineData": {"mimeType": …, "data": …}}` parts;
 *  - a tool round has no text role on this protocol. `functionCall` / `functionResponse` parts are
 *    only valid when the same request declares those functions, and this app never advertises a
 *    client callable, so a stored tool round is replayed as plain text instead of as parts the API
 *    would reject.
 *
 * Prior assistant thinking is deliberately **not** replayed: Gemini returns thought parts with a
 * per-turn `thoughtSignature` that this app does not store, and a thought part without it is
 * rejected on the next turn.
 */
internal fun convertToGeminiContents(
    messages: List<ChatMessage>,
    systemPrompt: String?,
    includeImages: Boolean,
    base64Files: Base64FileRegistry,
): GeminiConversation {
    val system = systemPrompt?.takeIf(String::isNotBlank)?.let { prompt ->
        buildJsonObject {
            put(
                "parts",
                buildJsonArray {
                    add(buildJsonObject { put("text", prompt) })
                },
            )
        }
    }

    val turns = mutableListOf<Turn>()
    messages.forEach { message ->
        when {
            message.id.startsWith(Constants.TOOL_MSG_PREFIX) -> {
                val text = toolCallText(message)
                if (text.isNotBlank()) turns.append("model") { addText(text) }
            }

            message.id.startsWith(Constants.RESULT_MSG_PREFIX) -> {
                val text = toolResultText(message)
                if (text.isNotBlank()) turns.append("user") { addText(text) }
            }

            else -> {
                val role = if (message.participant == Participant.USER) "user" else "model"
                turns.append(role) {
                    if (message.text.isNotEmpty()) addText(message.text)
                    if (includeImages && message.participant == Participant.USER) {
                        message.images.forEach { imagePath ->
                            val placeholder = base64Files.register(imagePath) ?: return@forEach
                            add(
                                buildJsonObject {
                                    put(
                                        "inlineData",
                                        buildJsonObject {
                                            put("mimeType", imageMimeType(imagePath))
                                            put("data", placeholder)
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    val usable = turns.filter { it.parts.isNotEmpty() }.toMutableList()
    if (usable.firstOrNull()?.role == "model") {
        // A model-led conversation is rejected. Keeping the model turn preserves the context; a
        // leading user turn is what the API needs to accept it.
        usable.add(
            0,
            Turn(
                role = "user",
                parts = mutableListOf(
                    buildJsonObject { put("text", LEADING_USER_CONTINUATION) },
                ),
            ),
        )
    }

    return GeminiConversation(
        systemInstruction = system,
        contents = buildJsonArray { usable.forEach { turn -> add(turn.toContent()) } },
    )
}

/** Wire text for the synthetic leading user turn. Model-facing, never shown to the user. */
private const val LEADING_USER_CONTINUATION = "[Continue the conversation.]"

private class Turn(val role: String, val parts: MutableList<JsonObject>) {
    fun toContent(): JsonObject = buildJsonObject {
        put("role", role)
        put("parts", buildJsonArray { parts.forEach { add(it) } })
    }
}

private fun MutableList<JsonObject>.addText(text: String) {
    add(buildJsonObject { put("text", text) })
}

private inline fun MutableList<Turn>.append(role: String, build: MutableList<JsonObject>.() -> Unit) {
    val parts = mutableListOf<JsonObject>()
    parts.build()
    if (parts.isEmpty()) return
    val last = lastOrNull()
    if (last != null && last.role == role) {
        // Consecutive same-role turns are legal but redundant; merging keeps the payload minimal
        // and avoids a relay that insists on strict alternation.
        last.parts += parts
    } else {
        add(Turn(role, parts))
    }
}

private fun toolCallText(message: ChatMessage): String {
    val segments = message.segments?.filter { it.type == "tool" }.orEmpty()
    if (segments.isNotEmpty()) {
        return segments.joinToString("\n") { segment ->
            "[tool call] ${segment.toolName.orEmpty()} ${segment.toolArgs.orEmpty()}"
        }
    }
    val call = message.toolCall ?: return ""
    return "[tool call] ${call.toolName} ${call.arguments}"
}

private fun toolResultText(message: ChatMessage): String {
    val segments = message.segments?.filter { it.type == "tool" }.orEmpty()
    if (segments.isNotEmpty()) {
        return segments.joinToString("\n") { segment ->
            "[tool result] ${segment.toolName.orEmpty()}: ${segment.toolResult.orEmpty()}"
        }
    }
    val call = message.toolCall ?: return ""
    return "[tool result] ${call.toolName}: ${call.result}"
}
