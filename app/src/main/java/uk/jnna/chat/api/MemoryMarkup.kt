package uk.jnna.chat.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uk.jnna.chat.data.local.UserProfileKeys

/** One memory operation the model wrote into its reply. */
internal sealed interface MemoryOp {
    /** Upsert one whitelisted profile field; the key set is closed (validated by the executor). */
    data class Set(val key: String, val content: String) : MemoryOp

    /**
     * Append one memory. [global] targets the shared `user:local` bucket, otherwise the current
     * conversation. [kind] is the global-layer classification; null keeps the executor's default.
     */
    data class Save(
        val content: String,
        val global: Boolean = false,
        val kind: String? = null,
    ) : MemoryOp

    /**
     * [ref] is the编号 the model saw: `"g1"`-style for global events, plain digits for conversation
     * memories. Which map it resolves against decides the scope — never the model's own claim.
     */
    data class Update(val ref: String, val content: String) : MemoryOp

    data class Delete(val ref: String) : MemoryOp
}

/** Clean prose plus whatever operations the reply carried. */
internal data class MemoryExtraction(
    val text: String,
    val ops: List<MemoryOp>,
    /** Ops that were present but unparseable — audited, never fatal. */
    val dropped: Int = 0,
)

/**
 * The one parser for `<memory_ops>` — the write half of the memory protocol.
 *
 * Same shape as [ServerToolMarkup] and for the same reason: the model writes the block as ordinary
 * text, so it streams into the bubble before anyone can act on it. Stripping is asymmetric —
 * a complete block disappears with its trailing blank lines, and an *unterminated* block is dropped
 * to the end of the string, because that is what a block looks like mid-stream. A tag never flashes
 * on screen, and the same text can be re-parsed at the terminal step to execute the operations.
 *
 * Parsing is per-op tolerant: one malformed entry (bad JSON, missing field, unknown op) is counted
 * in [MemoryExtraction.dropped] and discarded; the rest of the batch still runs. A model that
 * half-understands the protocol must never lose a whole reply's worth of valid memories.
 */
internal object MemoryMarkup {
    const val OPEN = "<memory_ops>"
    const val CLOSE = "</memory_ops>"

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    fun containsMarkup(text: String): Boolean = text.contains(OPEN)

    /** Display path: complete blocks removed, an open block eats the rest of the stream. */
    fun stripForDisplay(text: String): String = extract(text, collectOps = false).text

    /** Terminal path: clean prose + the operations, from the same single pass. */
    fun extractAndStrip(text: String): MemoryExtraction = extract(text, collectOps = true)

    private fun extract(text: String, collectOps: Boolean): MemoryExtraction {
        if (!containsMarkup(text)) return MemoryExtraction(text, emptyList())
        val out = StringBuilder(text.length)
        val ops = mutableListOf<MemoryOp>()
        var dropped = 0
        var cursor = 0
        while (cursor < text.length) {
            val start = text.indexOf(OPEN, cursor)
            if (start < 0) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, start)
            val close = text.indexOf(CLOSE, start + OPEN.length)
            if (close < 0) {
                // Still streaming, or never closed: nothing after the opening tag is prose.
                break
            }
            if (collectOps) {
                val parsed = parseBlock(text.substring(start + OPEN.length, close))
                ops += parsed.ops
                dropped += parsed.dropped
            }
            cursor = close + CLOSE.length
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
        }
        return MemoryExtraction(out.toString().trimEnd(), ops, dropped)
    }

    private data class ParsedBlock(val ops: List<MemoryOp>, val dropped: Int)

    private fun parseBlock(body: String): ParsedBlock {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return ParsedBlock(emptyList(), 1)
        val array = runCatching { root["ops"]?.jsonArray }.getOrNull()
            ?: return ParsedBlock(emptyList(), 1)
        val ops = mutableListOf<MemoryOp>()
        var dropped = 0
        array.forEach { element ->
            val op = runCatching { parseOp(element.jsonObject) }.getOrNull()
            if (op == null) dropped++ else ops += op
        }
        return ParsedBlock(ops, dropped)
    }

    private fun parseOp(obj: JsonObject): MemoryOp? {
        val opName = obj["op"]?.jsonPrimitive?.content?.trim()?.lowercase()
        // update / delete address a row the model already saw, so `type` means nothing for them.
        if (opName == "update" || opName == "delete") return parseRefOp(obj, opName)
        val content = obj["content"]?.jsonPrimitive?.content?.trim()
        if (content.isNullOrEmpty()) return null
        // `type` decides where the write lands: the model names a category, this parser routes it.
        // That is the whole point of the new return shape — the model no longer has to know that
        // "identity" is a profile column while "memory" is a row in the global bucket.
        val type = obj["type"]?.jsonPrimitive?.content?.trim()?.lowercase()
        if (type != null) {
            profileKeyOf(type)?.let { return MemoryOp.Set(it, content) }
            if (type in MORE_MEMORY_TYPES) return MemoryOp.Save(content, global = true)
        }
        return when (opName) {
            "set" -> obj["key"]?.jsonPrimitive?.content?.trim()?.lowercase()
                ?.takeIf(String::isNotEmpty)
                ?.let { MemoryOp.Set(it, content) }

            "save" -> MemoryOp.Save(
                content = content,
                global = obj["scope"]?.jsonPrimitive?.content?.trim()?.lowercase() == "user",
                kind = obj["kind"]?.jsonPrimitive?.content?.trim()?.lowercase()
                    ?.takeIf(String::isNotEmpty),
            )

            else -> null
        }
    }

    private fun parseRefOp(obj: JsonObject, opName: String): MemoryOp? {
        val ref = parseRef(obj) ?: return null
        return if (opName == "delete") {
            MemoryOp.Delete(ref)
        } else {
            val content = obj["content"]?.jsonPrimitive?.content?.trim()
            if (content.isNullOrEmpty()) null else MemoryOp.Update(ref, content)
        }
    }

    /**
     * Category name → whitelist key. English values are what the protocol asks for; the Chinese
     * labels are accepted because the protocol itself is written in Chinese and models copy them.
     * An unrecognised category returns null so the caller falls back to the legacy fields.
     */
    private fun profileKeyOf(type: String): String? = when (type) {
        UserProfileKeys.IDENTITY, "身份", "身份职业", "职业" -> UserProfileKeys.IDENTITY
        UserProfileKeys.PREFERENCES, "偏好", "偏好禁忌", "禁忌" -> UserProfileKeys.PREFERENCES
        UserProfileKeys.TECH_STACK, "techstack", "技术", "常用技术" -> UserProfileKeys.TECH_STACK
        UserProfileKeys.ONGOING, "项目", "长期项目", "规划", "长期项目规划" -> UserProfileKeys.ONGOING
        else -> null
    }

    /** The fifth category: everything that is not one of the four profile fields. */
    private val MORE_MEMORY_TYPES = setOf("memory", "more", "event", "更多", "更多记忆")

    /**
     * `ref` is the current protocol (`"g2"` / `"2"`); the legacy integer `id` field is still
     * accepted so an older model habit (or a replayed transcript) keeps working. Anything that is
     * neither shape is malformed and dropped per-op.
     */
    private fun parseRef(obj: JsonObject): String? {
        val ref = obj["ref"]?.jsonPrimitive?.content?.trim()
        if (!ref.isNullOrEmpty()) {
            return ref.takeIf { REF_SHAPE.matches(it) }
        }
        return obj["id"]?.jsonPrimitive?.intOrNull()?.toString()
    }

    private val REF_SHAPE = Regex("^[gG]?\\d+$")
}

private fun kotlinx.serialization.json.JsonPrimitive.intOrNull(): Int? =
    content.trim().toIntOrNull()
