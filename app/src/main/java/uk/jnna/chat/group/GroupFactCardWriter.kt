package uk.jnna.chat.group

import uk.jnna.chat.data.local.GroupFactCardEntity

/**
 * 事实卡写入器（§8 压缩分治 + §6.4）。
 *
 * One message produces **at most one** card, and only for the two categories that enter the context
 * layers:
 *  - `decision` → a fact card whose conclusion is the message's own conclusion;
 *  - `progress` → the same shape, and because the id is deterministic per subject the newer card
 *    *replaces* the older one instead of piling up;
 *  - `hard_rule` → never compressed, so no card (it is injected verbatim by L2 and would otherwise
 *    be summarised, defeating "不压缩");
 *  - `chitchat` → not injected at all, so no card.
 *
 * The id is `<groupId>|<kind>|<subject>`: `groupId` keeps groups apart, `kind` keeps a progress card
 * from overwriting a decision, and `subject` is what the message is *about* — the first quoted span
 * (§7 objects), else the first trigger hit (topics), else the leading text. Two progress messages
 * about the same quoted subject therefore collide by design, which is the documented 覆盖更新.
 */
internal object GroupFactCardWriter {

    /** §6.4: a card keeps the conclusion, the entities and the source message ids. */
    fun cardFor(
        groupId: String,
        messageId: String,
        text: String,
        tags: MessageTags,
        now: Long,
    ): GroupFactCardEntity? {
        // §7's no-hit default is progress with confidence 0.3 — that is "未识别", not a real
        // progress statement. Turning it into a fact card polluted the context with chatter
        // ("请问你们都是谁"), so only a keyword hit may create one.
        if (tags.confidence < 1.0f) return null
        val kind = when (tags.category) {
            MessageTags.DECISION -> GroupFactCard.KIND_DECISION
            MessageTags.PROGRESS -> GroupFactCard.KIND_PROGRESS
            else -> return null
        }
        val conclusion = text.trim()
        if (conclusion.isEmpty()) return null
        val subject = tags.objects.firstOrNull()
            ?: tags.topics.firstOrNull()
            ?: conclusion.take(SUBJECT_CHARS)
        return GroupFactCardEntity(
            id = "$groupId|$kind|$subject",
            groupId = groupId,
            kind = kind,
            conclusion = conclusion,
            entitiesJson = tags.objects.toJsonArray(),
            sourceMsgIdsJson = listOf(messageId).toJsonArray(),
            updatedAt = now,
        )
    }

    /** Entity source ids are additive: a progress card keeps every message it stands for. */
    fun mergeSourceIds(existingJson: String, messageId: String): String {
        val existing = decodeIds(existingJson).toMutableList()
        if (messageId !in existing) existing += messageId
        return existing.toJsonArray()
    }

    private fun List<String>.toJsonArray(): String =
        joinToString(separator = ",", prefix = "[", postfix = "]") { value ->
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

    private fun decodeIds(raw: String): List<String> =
        Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
            .findAll(raw)
            .map { it.groupValues[1] }
            .toList()

    private const val SUBJECT_CHARS = 24
}
