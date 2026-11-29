package uk.jnna.chat.group

/**
 * §8 防失真守卫：抽摘要前后必须仍然成立的三件事，以及"这行还能不能再压"。
 *
 * The frozen rule reads: 摘要必须保留否定词 / 数字 / 专有名词 / 成员名，缺则拒收回退原文；
 * 带水位线禁止重复压；原文冷存永不删。 Each clause is one function here so a test can point at it.
 *
 * Two clauses need a definition the specification does not spell out, and both are recorded in
 * stated explicitly rather than hidden in code:
 *  - "专有名词" is read as **quoted spans** (`""`, `“”`, `《》`, backticks) plus Latin/CJK tokens with
 *    digits or capitals, because the client has no part-of-speech model and must not invent one;
 *  - "否定词" uses the documented hard-rule negations plus the bare negatives 不 / 没 / 别 / 勿.
 */
internal object GroupCompressionGuard {

    /** Negations whose removal would silently flip a requirement (§7 hard_rule vocabulary + bare ones). */
    private val NEGATIONS = listOf(
        "不要", "不准", "禁止", "不许", "不能", "必须", "一定", "只能",
        "不", "没", "别", "勿",
    )

    private val DIGITS = Regex("\\d+(?:\\.\\d+)?")

    private val QUOTED = listOf("\"" to "\"", "“" to "”", "《" to "》", "`" to "`")

    /** A token that looks name-like: has a digit or an upper-case Latin letter (model ids, versions). */
    private val NAME_LIKE = Regex("[A-Za-z0-9_.:-]{2,}")

    /**
     * True when [summary] still carries every protected token of [source]: negations, numbers,
     * quoted spans/or name-like tokens, and every member name that the source mentions.
     *
     * A failing summary must be **rejected and the original kept** — the caller does not "fix" it,
     * because a repaired summary is an invented one.
     */
    fun summaryPreserves(
        source: String,
        summary: String,
        memberNames: List<String> = emptyList(),
    ): Boolean {
        if (source.isBlank()) return true
        if (summary.isBlank()) return false

        NEGATIONS.filter { source.contains(it) }.forEach { negation ->
            if (!summary.contains(negation)) return false
        }
        DIGITS.findAll(source).map { it.value }.forEach { number ->
            if (!summary.contains(number)) return false
        }
        quotedSpans(source).forEach { quoted ->
            if (!summary.contains(quoted)) return false
        }
        NAME_LIKE.findAll(source).map { it.value }.forEach { token ->
            if (!summary.contains(token)) return false
        }
        memberNames.filter { it.isNotBlank() && source.contains(it) }.forEach { name ->
            if (!summary.contains(name)) return false
        }
        return true
    }

    /**
     * True when this row may still be compressed.
     *
     * A row that already carries a summary **and** a watermark has been summarised at that point in
     * time; re-compressing it would layer a summary of a summary (§8 禁止重复压缩). A newer
     * [now] than the watermark does not unlock it — only a new row can.
     */
    fun canCompress(hasSummary: Boolean, watermark: Long?): Boolean =
        !hasSummary || watermark == null

    /**
     * The watermark a freshly compressed row must carry: the moment the source was read, so a later
     * pass can tell "already done" from "never done".
     */
    fun watermarkFor(compressedAt: Long): Long = compressedAt

    /**
     * §8 压缩分治：only these categories enter the context layers, and only one of them keeps a
     * trace at a time.
     *  - hard_rule never compresses (it is injected verbatim by L2);
     *  - decision keeps a fact card (conclusion only);
     *  - progress overwrites its fact card;
     *  - chitchat is not injected at all (the original stays cold in Room).
     */
    fun compressionPolicy(category: String): CompressionPolicy = when (category) {
        MessageTags.HARD_RULE -> CompressionPolicy.NEVER
        MessageTags.DECISION -> CompressionPolicy.FACT_CARD
        MessageTags.PROGRESS -> CompressionPolicy.FACT_CARD_OVERWRITE
        else -> CompressionPolicy.NOT_INJECTED
    }

    private fun quotedSpans(text: String): List<String> = buildList {
        QUOTED.forEach { (open, close) ->
            var from = 0
            while (from < text.length) {
                val start = text.indexOf(open, from)
                if (start < 0) break
                val end = text.indexOf(close, start + open.length)
                if (end < 0) break
                val content = text.substring(start + open.length, end)
                if (content.isNotBlank()) add(content)
                from = end + close.length
            }
        }
    }
}

/** What §8 allows for one message category. */
internal enum class CompressionPolicy {
    /** Never compressed, injected verbatim. */
    NEVER,

    /** Collapsed into a fact card; only the conclusion survives in context. */
    FACT_CARD,

    /** Same as [FACT_CARD], but the newer card replaces the older one. */
    FACT_CARD_OVERWRITE,

    /** Not injected into any layer; the original is still stored. */
    NOT_INJECTED,
}
