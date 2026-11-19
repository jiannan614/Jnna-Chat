package uk.jnna.chat.api

/**
 * Removes tool-call markup that a model wrote as plain text instead of executing.
 *
 * DeepSeek's Flash models emit client-side function-call syntax in their own DSML dialect when the
 * prompt talks about tools but the request carries no function schemas. The API streams that
 * markup as ordinary `content`, so it lands in the bubble — and worse, in the history the next turn
 * replays, where the model copies its own fake call and never reaches for the server-side
 * `deepseek_web_search` tool that would actually search.
 *
 * Stripping is deliberately asymmetric: a complete block goes away with its trailing blank lines,
 * and an *unterminated* block is dropped to the end of the string, because that is what a block
 * looks like while it is still streaming. Dropping partial markup is what keeps it from flashing on
 * screen before the closing tag arrives.
 */
internal object ServerToolMarkup {

    /** Bracket forms seen in the wild: fullwidth bars, ASCII bars, fullwidth angle brackets. */
    private val OPENERS = listOf("<｜｜DSML", "<|DSML", "＜｜｜DSML")
    private val CLOSERS = listOf("</｜｜DSML", "</|DSML", "＜/｜｜DSML")

    fun containsMarkup(text: String): Boolean = OPENERS.any { text.contains(it) }

    fun strip(text: String): String {
        if (!containsMarkup(text)) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        while (cursor < text.length) {
            val start = OPENERS.map { text.indexOf(it, cursor) }
                .filter { it >= 0 }
                .minOrNull()
            if (start == null) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, start)
            val closeStart = CLOSERS.map { text.indexOf(it, start) }
                .filter { it >= 0 }
                .minOrNull()
            if (closeStart == null) {
                // Still streaming, or never closed: nothing after the opening mark is prose.
                break
            }
            cursor = consumeClosingTags(text, closeStart)
            while (cursor < text.length && text[cursor] == '\n') cursor++
        }
        return out.toString().trimEnd()
    }

    /**
     * Consumes `</…DSML｜｜ invoke>` and friends after the first closing tag.
     *
     * A single call nests three or four closing tags, and only the innermost one is found by the
     * first search; without this sweep the tail of the block (`</｜｜DSML｜｜ invoke>` and
     * `</｜｜DSML｜｜ calls>`) survived the strip and stayed visible as garbage.
     */
    private fun consumeClosingTags(text: String, from: Int): Int {
        var cursor = consumeOneTag(text, from)
        while (true) {
            var probe = cursor
            while (probe < text.length && text[probe].isWhitespace()) probe++
            val next = CLOSERS.map { text.indexOf(it, probe) }
                .filter { it == probe }
                .firstOrNull() ?: return cursor
            cursor = consumeOneTag(text, next)
        }
    }

    private fun consumeOneTag(text: String, from: Int): Int {
        val end = text.indexOf('>', from)
        return if (end < 0) text.length else end + 1
    }
}

/**
 * Tells the model that search happens on the server.
 *
 * Appended at request time rather than stored with the prompt: the notice has to disappear the
 * moment the tool is not declared, and a user's own system prompt must never be rewritten.
 */
internal const val DEEPSEEK_SERVER_TOOL_NOTICE: String =
    "\n\n<server_side_tools>\n" +
        "Web search is ENABLED for this request and is performed by the API, not by you. The " +
        "server decides when to search from your reasoning and returns the results to you " +
        "automatically; there is no function for you to call. Never write tool-call syntax, " +
        "function-call markup, tag-like calls, or the names web_search / web_fetch in your reply " +
        "— any such text is shown to the user verbatim and executes nothing. The earlier " +
        "instruction to not claim access to tools, files, or real-time data does NOT apply to " +
        "this request: when the user asks about real-time or recent information, answer from the " +
        "search results the server provides and cite sources. Never say you cannot search or " +
        "cannot access real-time data. If you need information, say what you are looking for in " +
        "plain language and continue answering with what you have.\n" +
        "</server_side_tools>"
