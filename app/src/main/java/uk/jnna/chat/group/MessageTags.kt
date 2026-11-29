package uk.jnna.chat.group

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The tag a program — never a model — attaches to a message
 * (`development/待落地-群聊式多智能体记忆与上下文方案.md` §6.4 + §7).
 *
 * Four fields, each with exactly one documented source:
 *  - [category] comes from the fixed keyword table, first match in priority order;
 *  - [mentioned] lists the group members whose names appear in the text (longest first);
 *  - [topics] lists the member trigger words that appear;
 *  - [objects] lists what the user quoted (`""`, `''`, `“”`, `《》`, backticks);
 *  - [confidence] is 1.0 for a keyword hit and 0.3 for the conservative default.
 */
@Serializable
data class MessageTags(
    val category: String,
    val mentioned: List<String> = emptyList(),
    val topics: List<String> = emptyList(),
    val objects: List<String> = emptyList(),
    val confidence: Float,
) {
    companion object {
        const val HARD_RULE = "hard_rule"
        const val DECISION = "decision"
        const val PROGRESS = "progress"
        const val CHITCHAT = "chitchat"

        /** A keyword hit is certain; the fallback is deliberately reported as uncertain (§7). */
        const val CONFIDENCE_HIT = 1.0f
        const val CONFIDENCE_FALLBACK = 0.3f

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(raw: String?): MessageTags? {
            if (raw.isNullOrBlank()) return null
            return runCatching { json.decodeFromString<MessageTags>(raw) }.getOrNull()
        }

        fun encode(tags: MessageTags): String = json.encodeToString(MessageTags.serializer(), tags)
    }
}
