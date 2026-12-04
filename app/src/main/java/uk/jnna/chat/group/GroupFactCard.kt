package uk.jnna.chat.group

import kotlinx.serialization.Serializable

/**
 * One durable conclusion extracted from the conversation (§6.4).
 *
 * `decision` cards keep their conclusion instead of the whole thread; `progress` cards overwrite the
 * previous card of the same subject so only the latest state survives (§8 压缩分治). [sourceMsgIds]
 * keeps the cold original traceable — the original text is never deleted.
 */
@Serializable
data class GroupFactCard(
    val id: String,
    /** [KIND_DECISION] or [KIND_PROGRESS]. */
    val kind: String,
    val conclusion: String,
    val entities: List<String> = emptyList(),
    val sourceMsgIds: List<String> = emptyList(),
    val updatedAt: Long,
    /**
     * Display name of the member whose reply produced this card (去污染 §3.3). Resolved by the
     * coordinator from [sourceMsgIds] at admission time; null for cards written before provenance
     * existed, which then render without the recorder clause.
     */
    val recorder: String? = null,
) {
    companion object {
        const val KIND_DECISION = "decision"
        const val KIND_PROGRESS = "progress"
    }
}
