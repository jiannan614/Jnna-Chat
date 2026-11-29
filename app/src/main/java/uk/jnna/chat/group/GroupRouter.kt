package uk.jnna.chat.group

import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity

/** Why a set of members was called; diagnostics and tests read this, the UI does not. */
enum class GroupRouteReason {
    /** The message addresses members at its start or with `@`; the cap does not apply. */
    ADDRESSED,

    /** 全听 mode with nobody addressed: every member answers. */
    EVERYONE,

    /** 程序判断 mode: the members whose names appear anywhere in the body, at most five. */
    BODY_MENTIONED,

    /** 程序判断 mode with no name in the body: nobody is called (§3). */
    NOBODY,
}

data class GroupRoute(
    val memberIds: List<String>,
    val reason: GroupRouteReason,
)

/**
 * Who gets called for one user message (§3, §9.2).
 *
 * Order of decisions, exactly as frozen:
 *  1. **Address** wins in both modes and ignores the cap. "Address" is the owner's 2026-11-28
 *     clarification: the member name opens the message, or the message carries `@name`.
 *  2. No address + **全听** → every member; D14 explicitly does not cap this.
 *  3. No address + **程序判断** → members named anywhere in the body, at most
 *     [MAX_PROGRAM_TARGETS]; earliest mention wins when more than five are named.
 *  4. No address + no body name in 程序判断 → nobody (§3: 命中失败则不调用).
 */
object GroupRouter {

    /** D14: only 程序判断 mode is bounded. */
    const val MAX_PROGRAM_TARGETS = 5

    private val SEPARATORS = setOf(
        ' ', '\t', '\n', '\r', '，', ',', '、', ':', '：', ';', '；', '。', '！', '!', '?', '？',
    )

    fun route(
        text: String,
        members: List<GroupMemberEntity>,
        listenMode: String,
    ): GroupRoute {
        val names = members
            .filter { it.name.isNotBlank() }
            .map { it.id to it.name.trim() }
        if (names.isEmpty()) return GroupRoute(emptyList(), GroupRouteReason.NOBODY)

        val addressed = addressedMemberIds(text, names)
        if (addressed.isNotEmpty()) return GroupRoute(addressed, GroupRouteReason.ADDRESSED)

        // §6.2 触发词（主人 2026-11-28 升级为唤醒词）：正文命中触发词与命中成员名等效，
        // 但只作用于程序判断模式的"正文命中"，不参与点名。
        val matchers = names + members.flatMap { member ->
            member.triggers.map { trigger -> member.id to trigger.trim() }
        }.filter { it.second.isNotBlank() }

        return when (GroupEntity.normalizeListenMode(listenMode)) {
            GroupEntity.LISTEN_PROGRAM -> {
                val mentioned = bodyMentionedMemberIds(text, matchers)
                if (mentioned.isEmpty()) {
                    GroupRoute(emptyList(), GroupRouteReason.NOBODY)
                } else {
                    GroupRoute(mentioned, GroupRouteReason.BODY_MENTIONED)
                }
            }
            else -> GroupRoute(names.map { it.first }, GroupRouteReason.EVERYONE)
        }
    }

    /**
     * Members the message addresses: `@name` anywhere, plus the run of member names that opens it.
     *
     * The opening run is matched longest-name-first so "张三丰" is never read as "张三" (§7 点名规则),
     * and separators between names are skipped so "张三李四，你们看看" addresses both (§3 example).
     */
    internal fun addressedMemberIds(text: String, names: List<Pair<String, String>>): List<String> {
        if (text.isEmpty()) return emptyList()
        val ordered = names.distinctBy { it.first }
        val longestFirst = ordered.sortedByDescending { (_, name) -> name.length }
        val found = LinkedHashMap<String, Int>()

        var cursor = text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) text.length else it }
        while (cursor < text.length) {
            val hit = longestFirst.firstOrNull { (_, name) -> text.startsWith(name, cursor) }
                ?: break
            found.putIfAbsent(hit.first, cursor)
            cursor += hit.second.length
            while (cursor < text.length && text[cursor] in SEPARATORS) cursor++
        }

        ordered.forEach { (id, name) ->
            listOf("@$name", "＠$name").forEach { handle ->
                val index = text.indexOf(handle)
                if (index >= 0) found.putIfAbsent(id, index)
            }
        }
        return found.entries.sortedBy { it.value }.map { it.key }
    }

    /**
     * Members named anywhere in the body, earliest mention first, capped at [MAX_PROGRAM_TARGETS].
     *
     * Names are consumed longest-first while scanning, so the "张三" inside "张三丰" never counts as a
     * mention of 张三. The cap has no documented tie-break, so the earliest mention wins: those are
     * the members the writer brought up first.
     */
    internal fun bodyMentionedMemberIds(
        text: String,
        names: List<Pair<String, String>>,
    ): List<String> {
        if (text.isEmpty()) return emptyList()
        // Deduplicate by the matcher text, not by member: one member may contribute both its name
        // and several trigger words, and every one of them must be able to wake it.
        val longestFirst = names.distinctBy { it.second }
            .sortedByDescending { (_, name) -> name.length }
        if (longestFirst.isEmpty()) return emptyList()
        val firstMention = LinkedHashMap<String, Int>()
        var cursor = 0
        while (cursor < text.length) {
            val hit = longestFirst.firstOrNull { (_, name) -> text.startsWith(name, cursor) }
            if (hit == null) {
                cursor++
                continue
            }
            firstMention.putIfAbsent(hit.first, cursor)
            cursor += hit.second.length
        }
        return firstMention.entries
            .sortedBy { it.value }
            .map { it.key }
            .take(MAX_PROGRAM_TARGETS)
    }
}
