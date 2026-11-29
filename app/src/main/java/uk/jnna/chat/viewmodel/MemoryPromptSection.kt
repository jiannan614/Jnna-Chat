package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope

/** What one request saw, kept so the terminal step can map the model's `[n]` back to real rows. */
data class MemoryInjection(
    val scope: String,
    val refToRowId: Map<Int, String>,
    /** Text appended to the system prompt; null when the switch is off. */
    val section: String?,
) {
    companion object {
        val DISABLED = MemoryInjection(scope = "", refToRowId = emptyMap(), section = null)
    }
}

/**
 * Builds the `<user_memory>` block and the write protocol that ride the system prompt.
 *
 * Two properties matter more than the wording:
 *  - **append-only order** (`createdAt ASC`): a save lands at the end of the block, so the prefix
 *    the provider cached stays byte-identical instead of reshuffling on every write;
 *  - **temporary numbering**: `[1..n]` exists only for this request. The map from number to row id
 *    is frozen with the admission snapshot, so a `delete`/`update` can never address a row the
 *    model did not see, and a deleted row's number is never reused by a later request.
 *
 * Limits are per conversation (50 entries / 4000 characters) and drop the *oldest* rows first: at
 * the cap, recent facts are the ones worth keeping.
 */
internal object MemoryPromptSection {
    const val MAX_ENTRIES = 50
    const val MAX_CHARS = 4000
    const val MAX_OPS_PER_REPLY = 10
    const val MAX_CONTENT_CHARS = 500

    /** Chinese, like the other injected notices: the transcript and the owner's prompts are. */
    private val PROTOCOL = """
        <memory_protocol>
        当对话中出现值得长期记住的用户事实（身份、偏好、长期计划、明确约束）时，在回复末尾输出一次：
        <memory_ops>
        {"ops":[{"op":"save","content":"..."},{"op":"update","id":1,"content":"..."},{"op":"delete","id":2}]}
        </memory_ops>
        没有值得记的就不要输出，也不要编造。id 是上面 [n] 的编号；最多 10 条，每条 500 字以内。
        <memory_ops> 不是给用户看的内容，不要在正文里解释、提及或引用它。
        </memory_protocol>
    """.trimIndent()

    /**
     * @param autoWrite false keeps the read-only half: the memory list is still injected, but the
     *   model is not told it may write (the owner may only want recall, not new rows).
     */
    fun build(
        conversationId: String,
        rows: List<MemoryEntity>,
        autoWrite: Boolean,
    ): MemoryInjection {
        val scope = MemoryScope.of(conversationId)
        val candidates = rows
            .asSequence()
            .filter { it.enabled && it.scope == scope }
            .sortedBy { it.createdAt }
            .map { it to it.content.trim() }
            .filter { it.second.isNotEmpty() }
            .toList()

        var start = 0
        var chars = candidates.sumOf { it.second.length }
        while (start < candidates.size &&
            (candidates.size - start > MAX_ENTRIES || chars > MAX_CHARS)
        ) {
            chars -= candidates[start].second.length
            start++
        }
        val kept = candidates.subList(start, candidates.size)

        val memoryBlock = if (kept.isEmpty()) {
            null
        } else {
            buildString {
                append("<user_memory>\n")
                kept.forEachIndexed { index, (_, content) ->
                    append('[').append(index + 1).append("] ").append(content).append('\n')
                }
                append("</user_memory>")
            }
        }
        val section = listOfNotNull(memoryBlock, PROTOCOL.takeIf { autoWrite })
            .joinToString("\n\n")
            .takeIf(String::isNotEmpty)

        return MemoryInjection(
            scope = scope,
            refToRowId = kept.mapIndexed { index, (row, _) -> (index + 1) to row.id }.toMap(),
            section = section,
        )
    }

    /** Appends the section without touching the user's own prompt when there is nothing to add. */
    fun applyTo(systemPrompt: String?, injection: MemoryInjection?): String? {
        val section = injection?.section ?: return systemPrompt
        return if (systemPrompt.isNullOrBlank()) section else systemPrompt + "\n\n" + section
    }
}
