package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.group.GroupContextAssembler

/** What one request saw, kept so the terminal step can map the model's refs back to real rows. */
data class MemoryInjection(
    val scope: String,
    val refToRowId: Map<Int, String>,
    val section: String?,
    /** `[gN]` → global event row id, frozen with this request just like [refToRowId]. */
    val gRefToRowId: Map<Int, String> = emptyMap(),
    /**
     * Whether a `<user_memory>` block was rendered. The group coordinator uses this to decide
     * whether the assembler must append the provenance notice itself (facts-only case) or the
     * memory section already carries it — the sentence appears exactly once.
     */
    val conversationBlockPresent: Boolean = false,
) {
    companion object {
        val DISABLED = MemoryInjection(scope = "", refToRowId = emptyMap(), section = null)
    }
}

/**
 * Builds the memory blocks and the write protocol that ride the system prompt.
 *
 * Injection order (front to back): user prompt → `<user_profile>` → `<key_events>` →
 * `<user_memory>` → `<memory_conflicts>` → `<memory_protocol>`. Every block is stable content — the
 * profile walks a fixed whitelist order, events and conversation memories are append-only
 * (`createdAt ASC`) — so the whole prefix stays byte-identical for the provider's prompt cache.
 * Never introduce relevance-ranked ordering here; it would shatter the cache prefix.
 *
 * Two numbering spaces, both temporary and frozen per request: `[1..n]` for conversation rows,
 * `[g1..gn]` for global events. The maps from number to row id are frozen with the admission
 * snapshot, so an `update`/`delete` can never address a row the model did not see, and the scope
 * comes from which map matched — never from anything the model wrote.
 *
 * Limits: conversation 50 entries / 4000 chars (drop oldest); global events 20 entries / 2000 chars
 * (drop oldest, but `pinned` rows are never dropped); profile 4 fixed fields × 200 chars.
 *
 * Group mode (群聊去污染 §3.3): conversation rows carry `【群记忆·由X记下】` provenance, the global
 * layer gets the ownership sentence, and the conversation block ends with the provenance notice.
 * Conflict mode (数据控制 追加导入): rows linked by `conflictOf` (and profile fields with
 * `altContent`) render as 版本1/版本2 pairs and a `<memory_conflicts>` clause tells the model to
 * ask the user which version to keep before converging with delete/set.
 */
internal object MemoryPromptSection {
    const val MAX_ENTRIES = 50
    const val MAX_CHARS = 4000
    const val MAX_OPS_PER_REPLY = 10
    const val MAX_CONTENT_CHARS = 500
    const val MAX_PROFILE_CHARS = 200
    const val MAX_GLOBAL_ENTRIES = 20
    const val MAX_GLOBAL_CHARS = 2000

    /** §5.3: injected verbatim — the core means of "what was remembered gets used". */
    const val HARD_INSTRUCTION = "以下是你已知的事实，回答时必须以此为前提，不要重复询问已知信息。"

    private const val VERSION_1_SUFFIX = "（版本1）"
    private const val VERSION_2_SUFFIX = "（版本2，与版本1冲突）"

    /** Chinese, like the other injected notices: the transcript and the owner's prompts are. */
    val PROTOCOL_TEXT = """
        <memory_protocol>
        你可以把新了解到的信息写入记忆。若有，在回复最末尾输出一个 <memory_ops> 块。

        【判断规则】自上而下匹配，命中即停：
        1. 用户身份、稳定偏好、常用技术、长期项目 → op:"set" 写画像
        2. 带时间点的事、决定、计划 → op:"save", scope:"user", kind:"event" 写全局事件
        3. 只对当前任务有用的上下文 → op:"save", scope:"conversation" 写对话记忆
        4. 闲聊、临时信息、可能过时 → 不写，输出 "ops":[]

        【操作格式】
        - set:    key 只能是 identity/preferences/tech_stack/ongoing；content 写覆盖后的完整值
        - save:   scope 为 user 或 conversation；content 写一句话
        - update: ref 填你看到的记忆编号（事件用 g 开头，对话用数字），content 写修改后的完整值
        - delete: ref 填编号
        - 无事可写: "ops":[]

        【硬性要求】
        - 只输出一次，放在回复最末尾；只输出 JSON，不要解释
        - 编号必须来自本次看到的列表，最多 10 个操作
        - 不要重复写入已存在且未变化的信息

        示例：
        <memory_ops>{"ops":[{"op":"set","key":"tech_stack","content":"Python, Kotlin, Vue"},{"op":"save","scope":"user","kind":"event","content":"2026-12 决定改用 Vue"}]}</memory_ops>
        </memory_protocol>
    """.trimIndent()

    /**
     * @param autoWrite false keeps the read-only half: every memory list is still injected, but the
     *   model is not told it may write (the owner may only want recall, not new rows).
     * @param profile global user-profile fields; rendered in whitelist order, empty fields skipped.
     * @param globalRows enabled global events (`scope = user:local`), any order; sorted here.
     * @param sourceNames group member id → display name, for conversation-row provenance.
     * @param groupMode renders the §3.3 provenance/ownership notices and recorder clauses.
     */
    fun build(
        conversationId: String,
        rows: List<MemoryEntity>,
        autoWrite: Boolean,
        profile: List<UserProfileEntity> = emptyList(),
        globalRows: List<MemoryEntity> = emptyList(),
        sourceNames: Map<String, String> = emptyMap(),
        groupMode: Boolean = false,
    ): MemoryInjection {
        val scope = MemoryScope.of(conversationId)

        val (profileBlock, profileConflicts) = renderProfile(profile)
        val (eventsBlock, gRefToRowId, globalConflicts) = renderGlobalEvents(globalRows)
        val (memoryBlock, refToRowId, conversationConflicts) =
            renderConversation(scope, rows, sourceNames, groupMode)

        val globalOwnerNotice = GroupContextAssembler.GLOBAL_OWNER_NOTICE
            .takeIf { groupMode && (profileBlock != null || eventsBlock != null) }
        val factNotice = GroupContextAssembler.GROUP_FACT_NOTICE
            .takeIf { groupMode && memoryBlock != null }
        val conflictBlock = renderConflicts(
            conversationConflicts,
            globalConflicts,
            profileConflicts,
            autoWrite,
        )

        val section = listOfNotNull(
            profileBlock,
            eventsBlock,
            globalOwnerNotice,
            memoryBlock,
            factNotice,
            conflictBlock,
            PROTOCOL_TEXT.takeIf { autoWrite },
        ).joinToString("\n\n").takeIf(String::isNotEmpty)

        return MemoryInjection(
            scope = scope,
            refToRowId = refToRowId,
            section = section,
            gRefToRowId = gRefToRowId,
            conversationBlockPresent = memoryBlock != null,
        )
    }

    /** Fixed whitelist order, non-empty fields only → byte-stable for the cache prefix. */
    private fun renderProfile(
        profile: List<UserProfileEntity>,
    ): Pair<String?, List<String>> {
        val byKey = profile.associateBy { it.key }
        val conflictKeys = mutableListOf<String>()
        val lines = UserProfileKeys.ORDERED.mapNotNull { key ->
            val row = byKey[key] ?: return@mapNotNull null
            val content = row.content.trim().take(MAX_PROFILE_CHARS)
            if (content.isEmpty()) return@mapNotNull null
            val alt = row.altContent?.trim()?.take(MAX_PROFILE_CHARS)
                ?.takeIf { it.isNotEmpty() && it != content }
            if (alt == null) {
                "- $key: $content"
            } else {
                conflictKeys += key
                "- $key: $content$VERSION_1_SUFFIX\n- $key: $alt$VERSION_2_SUFFIX"
            }
        }
        if (lines.isEmpty()) return null to emptyList()
        val block = buildString {
            append("<user_profile>\n")
            append(HARD_INSTRUCTION).append('\n')
            lines.forEach { append(it).append('\n') }
            append("</user_profile>")
        }
        return block to conflictKeys
    }

    /**
     * Global events: createdAt ASC, append-only. Over the cap the *oldest non-pinned* rows are
     * dropped; pinned rows always survive, even if that alone exceeds the cap.
     */
    private fun renderGlobalEvents(
        globalRows: List<MemoryEntity>,
    ): Triple<String?, Map<Int, String>, List<Pair<Int, Int>>> {
        val candidates = globalRows
            .asSequence()
            .filter { it.enabled && MemoryScope.isGlobal(it.scope) }
            .sortedBy { it.createdAt }
            .map { it to it.content.trim() }
            .filter { it.second.isNotEmpty() }
            .toMutableList()

        var chars = candidates.sumOf { it.second.length }
        while (candidates.size > MAX_GLOBAL_ENTRIES || chars > MAX_GLOBAL_CHARS) {
            val oldestNonPinned = candidates.indexOfFirst { !it.first.pinned }
            if (oldestNonPinned < 0) break
            chars -= candidates[oldestNonPinned].second.length
            candidates.removeAt(oldestNonPinned)
        }
        if (candidates.isEmpty()) return Triple(null, emptyMap(), emptyList())

        val kept = candidates.map { it.first }
        val (suffixes, conflicts) = conflictAnnotations(kept)
        val block = buildString {
            append("<key_events>\n")
            append("以下是已知的重要事件（编号仅供你修改或删除时引用）：\n")
            candidates.forEachIndexed { index, (_, content) ->
                append("[g").append(index + 1).append("] ").append(content)
                    .append(suffixes[index].orEmpty()).append('\n')
            }
            append("</key_events>")
        }
        val refs = kept.mapIndexed { index, row -> (index + 1) to row.id }.toMap()
        return Triple(block, refs, conflicts)
    }

    /**
     * The conversation block: ascending, append-only, `[1..n]`. In group mode each row carries the
     * recorder clause (§3.3) so a member never reads another member's note as its own memory.
     */
    private fun renderConversation(
        scope: String,
        rows: List<MemoryEntity>,
        sourceNames: Map<String, String>,
        groupMode: Boolean,
    ): Triple<String?, Map<Int, String>, List<Pair<Int, Int>>> {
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
        if (kept.isEmpty()) return Triple(null, emptyMap(), emptyList())

        val (suffixes, conflicts) = conflictAnnotations(kept.map { it.first })
        val block = buildString {
            append("<user_memory>\n")
            kept.forEachIndexed { index, (row, content) ->
                append('[').append(index + 1).append("] ")
                if (groupMode) {
                    // Only a known member id earns the recorder clause; "model"/manual rows have
                    // no member identity and render without it rather than leaking a raw id.
                    val recorder = sourceNames[row.source]
                    if (recorder != null) append("【群记忆·由${recorder}记下】")
                }
                append(content).append(suffixes[index].orEmpty()).append('\n')
            }
            append("</user_memory>")
        }
        val refs = kept.mapIndexed { index, (row, _) -> (index + 1) to row.id }.toMap()
        return Triple(block, refs, conflicts)
    }

    /**
     * Pairs every kept row whose `conflictOf` points at another kept row: the original gets
     * 版本1, the imported version 版本2. An orphaned link (original dropped by the cap or deleted)
     * renders as a normal row — never a dangling conflict marker.
     */
    private fun conflictAnnotations(
        kept: List<MemoryEntity>,
    ): Pair<Map<Int, String>, List<Pair<Int, Int>>> {
        val numberOfId = kept.mapIndexed { index, row -> row.id to (index + 1) }.toMap()
        val suffixes = mutableMapOf<Int, String>()
        val conflicts = mutableListOf<Pair<Int, Int>>()
        kept.forEachIndexed { index, row ->
            val original = row.conflictOf?.let { numberOfId[it] } ?: return@forEachIndexed
            val mine = index + 1
            if (original == mine) return@forEachIndexed
            suffixes[original - 1] = VERSION_1_SUFFIX
            suffixes[index] = VERSION_2_SUFFIX
            conflicts += original to mine
        }
        return suffixes to conflicts
    }

    /**
     * The ask-the-user clause for append-import conflicts. Read-only requests still get the
     * "do not pick a side" half; the convergence instructions ride only when writing is allowed.
     */
    private fun renderConflicts(
        conversationConflicts: List<Pair<Int, Int>>,
        globalConflicts: List<Pair<Int, Int>>,
        profileConflicts: List<String>,
        autoWrite: Boolean,
    ): String? {
        if (conversationConflicts.isEmpty() && globalConflicts.isEmpty() && profileConflicts.isEmpty()) {
            return null
        }
        val parts = buildList {
            conversationConflicts.forEach { (a, b) -> add("对话记忆 [$a] 与 [$b]") }
            globalConflicts.forEach { (a, b) -> add("全局事件 [g$a] 与 [g$b]") }
            profileConflicts.forEach { key -> add("画像字段 $key") }
        }
        return buildString {
            append("<memory_conflicts>\n")
            append("以下记忆因导入追加存在两个版本：").append(parts.joinToString("；")).append("。\n")
            append("同一事实只有一份是真的。请先询问用户保留哪一版，不要自行取舍，也不要同时采纳两版。\n")
            if (autoWrite) {
                append("用户答复后，用 delete 删除落选版本（画像用 set 写回保留值），把记忆收敛为一份。\n")
            }
            append("</memory_conflicts>")
        }
    }

    /** Appends the section without touching the user's own prompt when there is nothing to add. */
    fun applyTo(systemPrompt: String?, injection: MemoryInjection?): String? {
        val section = injection?.section ?: return systemPrompt
        return if (systemPrompt.isNullOrBlank()) section else systemPrompt + "\n\n" + section
    }
}