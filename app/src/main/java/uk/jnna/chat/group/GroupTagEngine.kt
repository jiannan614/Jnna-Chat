package uk.jnna.chat.group

/**
 * The tag engine: a program tags every message, never a model (D2).
 *
 * The rules are frozen in `development/待落地-群聊式多智能体记忆与上下文方案.md` §7 and are implemented
 * literally — the word lists below are copied from there, in that order, and nothing is added.
 *
 * Two documented facts shape the result:
 *  - **Priority** is `hard_rule > decision > progress`, and the first category with a hit wins;
 *    a message that says both "必须" and "决定" is a hard rule, not a decision.
 *  - **No hit is never chitchat.** The table lists `chitchat` as "上面都没命中", but the sentence
 *    right after it forbids defaulting to it (`禁止默认判 chitchat`, 保守默认) and prescribes
 *    `progress` with confidence 0.3 instead. The explicit instruction wins here: this engine
 *    therefore never emits [MessageTags.CHITCHAT], and the fallback is reported as uncertain so a
 *    later compression step can treat it conservatively.
 */
object GroupTagEngine {

    /** §7, in priority order. Substring containment; no stemming, no case folding needed. */
    private val RULES: List<Pair<String, List<String>>> = listOf(
        MessageTags.HARD_RULE to listOf(
            "不要", "必须", "改成", "禁止", "不准", "一定", "不许", "只能",
        ),
        MessageTags.DECISION to listOf(
            "决定", "定了", "就这么", "采用", "确认用",
        ),
        MessageTags.PROGRESS to listOf(
            "正在", "已经", "完成", "下一步", "目前",
        ),
    )

    /** Quote pairs whose contents become [MessageTags.objects]; both ASCII and CJK forms. */
    private val QUOTE_PAIRS: List<Pair<String, String>> = listOf(
        "\"" to "\"",
        "'" to "'",
        "“" to "”",
        "‘" to "’",
        "《" to "》",
        "`" to "`",
    )

    /**
     * Tags [text] for a group whose members are [memberNames] and whose trigger words are
     * [triggers].
     *
     * `memberNames` is matched longest-first so a member called "张三丰" is reported as itself and
     * never shadowed by "张三" (§7 点名规则).
     */
    fun tag(
        text: String,
        memberNames: List<String> = emptyList(),
        triggers: List<String> = emptyList(),
    ): MessageTags {
        val category = categoryOf(text)
        return MessageTags(
            category = category.first,
            mentioned = mentionedMembers(text, memberNames),
            topics = matchedTriggers(text, triggers),
            objects = quotedObjects(text),
            confidence = category.second,
        )
    }

    /** First category whose keyword list matches, else the conservative progress fallback. */
    private fun categoryOf(text: String): Pair<String, Float> {
        RULES.forEach { (category, keywords) ->
            if (keywords.any(text::contains)) return category to MessageTags.CONFIDENCE_HIT
        }
        return MessageTags.PROGRESS to MessageTags.CONFIDENCE_FALLBACK
    }

    /** Member names present in the text, longest name first, each reported once. */
    private fun mentionedMembers(text: String, memberNames: List<String>): List<String> {
        if (memberNames.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        memberNames
            .filter { it.isNotBlank() }
            .distinct()
            .sortedByDescending { it.length }
            .forEach { name -> if (text.contains(name)) found += name }
        return found.toList()
    }

    /** Trigger words present in the text; the trigger list comes from the members' own settings. */
    private fun matchedTriggers(text: String, triggers: List<String>): List<String> {
        if (triggers.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        triggers
            .filter { it.isNotBlank() }
            .distinct()
            .sortedByDescending { it.length }
            .forEach { trigger -> if (text.contains(trigger)) found += trigger }
        return found.toList()
    }

    /** Contents of quoted spans, in text order; an unclosed quote contributes nothing. */
    private fun quotedObjects(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val spans = mutableListOf<Pair<Int, String>>()
        QUOTE_PAIRS.forEach { (open, close) ->
            var from = 0
            while (from < text.length) {
                val start = text.indexOf(open, from)
                if (start < 0) break
                val end = text.indexOf(close, start + open.length)
                if (end < 0) break
                val content = text.substring(start + open.length, end)
                if (content.isNotBlank()) spans += start to content
                from = end + close.length
            }
        }
        return spans.sortedBy { it.first }.map { it.second }
    }
}
