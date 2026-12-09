package uk.jnna.chat.api.anthropic

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uk.jnna.chat.api.util.Base64FileRegistry
import uk.jnna.chat.api.util.buildToolCallId
import uk.jnna.chat.api.util.imageMimeType
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import uk.jnna.chat.util.Constants

/** One Messages request body half: the top-level `system` blocks and the `messages` array. */
internal data class AnthropicConversation(
    val system: JsonArray?,
    val messages: JsonArray,
)

/**
 * Projects app history onto the Anthropic Messages wire form.
 *
 * Differences from the OpenAI-compatible projection that this file has to own:
 *
 *  - the system prompt is a **top-level** `system` block array, not a `system` role message;
 *  - a tool round is an assistant `tool_use` block answered by a user `tool_result` block, both
 *    inside `messages[]`, instead of `tool_calls` + a `tool` role message;
 *  - images are inline `{"type":"image","source":{"type":"base64",…}}` blocks;
 *  - the protocol requires the first message to be `user` and rejects an unanswered `tool_use` or
 *    an orphan `tool_result`, so both are repaired here rather than surfacing a remote 400.
 *
 * Prior assistant thinking is deliberately **not** replayed: Anthropic only accepts a thinking block
 * that carries the signature the server issued for that exact turn, and this app stores no
 * per-turn signature for replay.
 */
internal fun convertToAnthropicMessages(
    messages: List<ChatMessage>,
    systemPrompt: String?,
    includeImages: Boolean,
    base64Files: Base64FileRegistry,
    cacheControl: JsonObject?,
): AnthropicConversation {
    val system = systemPrompt?.takeIf(String::isNotBlank)?.let { prompt ->
        buildJsonArray {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", prompt)
                    cacheControl?.let { put("cache_control", it) }
                },
            )
        }
    }

    val emittedToolUseIds = mutableSetOf<String>()
    val answeredToolUseIds = toolResultIds(messages)
    val turns = mutableListOf<Turn>()

    messages.forEach { message ->
        when {
            message.id.startsWith(Constants.TOOL_MSG_PREFIX) -> {
                toolCallBlocks(message).forEach { call ->
                    // An assistant tool_use the history never answered would be rejected by the API.
                    if (call.id !in answeredToolUseIds) return@forEach
                    emittedToolUseIds += call.id
                    turns.append("assistant") { add(call.toToolUseBlock()) }
                }
            }

            message.id.startsWith(Constants.RESULT_MSG_PREFIX) -> {
                toolResultBlocks(message).forEach { result ->
                    if (result.id !in emittedToolUseIds) return@forEach
                    turns.append("user") { add(result.toToolResultBlock()) }
                }
            }

            else -> {
                val role = if (message.participant == Participant.USER) "user" else "assistant"
                turns.append(role) {
                    if (message.text.isNotEmpty()) {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", message.text)
                            },
                        )
                    }
                    if (includeImages && message.participant == Participant.USER) {
                        message.images.forEach { imagePath ->
                            val placeholder = base64Files.register(imagePath) ?: return@forEach
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put(
                                        "source",
                                        buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", imageMimeType(imagePath))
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

    val usable = turns.filter { it.blocks.isNotEmpty() }.toMutableList()
    if (usable.firstOrNull()?.role == "assistant") {
        // The protocol rejects an assistant-led conversation. Keeping the assistant turn preserves
        // the context; a leading user turn is what the API needs to accept it.
        usable.add(
            0,
            Turn(
                role = "user",
                blocks = mutableListOf(
                    buildJsonObject {
                        put("type", "text")
                        put("text", LEADING_USER_CONTINUATION)
                    },
                ),
            ),
        )
    }

    // The cache breakpoint belongs on the last block of the last message: it then covers the whole
    // prefix, which is the only placement that makes a multi-turn conversation hit the cache.
    cacheControl?.let {
        usable.lastOrNull()?.blocks?.lastOrNull()?.let { last ->
            val index = usable.lastIndex
            val blocks = usable[index].blocks
            blocks[blocks.lastIndex] = JsonObject(last + ("cache_control" to it))
        }
    }

    return AnthropicConversation(
        system = system,
        messages = buildJsonArray { usable.forEach { turn -> add(turn.toMessage()) } },
    )
}

/** Wire text for the synthetic leading user turn. Model-facing, never shown to the user. */
private const val LEADING_USER_CONTINUATION = "[Continue the conversation.]"

private class Turn(val role: String, val blocks: MutableList<JsonObject>) {
    fun toMessage(): JsonObject = buildJsonObject {
        put("role", role)
        put("content", buildJsonArray { blocks.forEach { add(it) } })
    }
}

private inline fun MutableList<Turn>.append(role: String, build: MutableList<JsonObject>.() -> Unit) {
    val blocks = mutableListOf<JsonObject>()
    blocks.build()
    if (blocks.isEmpty()) return
    val last = lastOrNull()
    if (last != null && last.role == role) {
        // Consecutive same-role messages are legal but redundant; merging them keeps the payload
        // minimal and avoids a relay that rejects repeated roles.
        last.blocks += blocks
    } else {
        add(Turn(role, blocks))
    }
}

private data class ToolUseRef(val id: String, val name: String, val arguments: String) {
    fun toToolUseBlock(): JsonObject = buildJsonObject {
        put("type", "tool_use")
        put("id", id)
        put("name", name)
        // `input` must be a JSON object; an argument string that is not one becomes an empty object
        // so the request stays valid and the provider reports the real problem itself.
        put("input", arguments.toJsonObjectOrEmpty())
    }
}

private data class ToolResultRef(val id: String, val result: String) {
    fun toToolResultBlock(): JsonObject = buildJsonObject {
        put("type", "tool_result")
        put("tool_use_id", id)
        put(
            "content",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", result)
                    },
                )
            },
        )
    }
}

private fun toolCallBlocks(message: ChatMessage): List<ToolUseRef> {
    val segments = message.segments?.filter { it.type == "tool" }.orEmpty()
    if (segments.isNotEmpty()) {
        return segments.map { segment ->
            ToolUseRef(
                id = segment.toolCallId
                    ?: buildToolCallId(segment.toolName ?: "", segment.toolArgs ?: "{}"),
                name = segment.toolName ?: "",
                arguments = segment.toolArgs ?: "{}",
            )
        }
    }
    val call = message.toolCall ?: return emptyList()
    return listOf(
        ToolUseRef(
            id = call.toolCallId ?: buildToolCallId(call.toolName, call.arguments),
            name = call.toolName,
            arguments = call.arguments,
        ),
    )
}

private fun toolResultBlocks(message: ChatMessage): List<ToolResultRef> {
    val segments = message.segments?.filter { it.type == "tool" }.orEmpty()
    if (segments.isNotEmpty()) {
        return segments.map { segment ->
            ToolResultRef(
                id = segment.toolCallId
                    ?: buildToolCallId(segment.toolName ?: "", segment.toolArgs ?: "{}"),
                result = segment.toolResult ?: "",
            )
        }
    }
    val call = message.toolCall ?: return emptyList()
    return listOf(
        ToolResultRef(
            id = call.toolCallId ?: buildToolCallId(call.toolName, call.arguments),
            result = call.result,
        ),
    )
}

private fun toolResultIds(messages: List<ChatMessage>): Set<String> =
    messages.filter { it.id.startsWith(Constants.RESULT_MSG_PREFIX) }
        .flatMap(::toolResultBlocks)
        .mapTo(mutableSetOf()) { it.id }

private fun String.toJsonObjectOrEmpty(): JsonObject =
    runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(this) as? JsonObject
    }.getOrNull() ?: JsonObject(emptyMap())
