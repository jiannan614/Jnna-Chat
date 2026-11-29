package uk.jnna.chat.api

import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.VendorFlavorResolver
import uk.jnna.chat.data.WebSearchTransport
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * The system-prompt sentence that makes a web-search request actually search.
 *
 * A search-enabled model may answer "抱歉，我无法获取实时天气数据" while a perfectly valid
 * `web_search` tool sits in the request body: the model assumes it cannot reach live data and
 * never reaches for the tool. The notice appended here overrides that assumption.
 *
 * The notice is appended per transport because the model's job differs:
 *  - a hosted **tool** (GLM/Spark) must emit a `web_search` tool call; DeepSeek's search runs on
 *    the server without any client-visible call, so it is told the opposite;
 *  - a **body switch** (Qwen/Hunyuan/ERNIE) or the **Responses** transport (MiniMax) searches on
 *    the server once the request carries the switch — the model must not deny the capability.
 */
internal fun webSearchPromptNotice(flavor: VendorFlavor): String? =
    when (flavor.webSearchTransport) {
        WebSearchTransport.CHAT_TOOLS ->
            if (flavor == VendorFlavor.DEEPSEEK) DEEPSEEK_SERVER_TOOL_NOTICE else CHAT_TOOL_NOTICE
        WebSearchTransport.CHAT_BODY, WebSearchTransport.RESPONSES_API -> BODY_SWITCH_NOTICE
        // Kimi's client-side search is not implemented, so no notice is owed.
        WebSearchTransport.CLIENT_SIDE, WebSearchTransport.NONE -> null
    }

private const val CHAT_TOOL_NOTICE =
    "\n\n<web_search_tool>\n" +
        "本次请求已启用服务端联网搜索工具（web_search）。当问题涉及实时信息（天气、新闻、价格、" +
        "赛事、最新政策、近期事件等）时，先调用 web_search 检索，再基于返回结果回答，并在引用处" +
        "标注来源。该能力已经开启，不要回答「我无法访问实时数据」。\n" +
        "</web_search_tool>"

private const val BODY_SWITCH_NOTICE =
    "\n\n<web_search_enabled>\n" +
        "本次请求已启用联网搜索，搜索由服务端执行。遇到需要实时信息（天气、新闻、价格、赛事、" +
        "最新政策、近期事件等）的问题时，直接基于检索结果回答，并标注来源。该能力已经开启，不要" +
        "回答「我无法访问实时数据」。\n" +
        "</web_search_enabled>"

/**
 * Appends the notice to the request's system message, creating one when the conversation carries
 * its system prompt as a message instead of through `ProviderConfig.systemPrompt`.
 *
 * Appending (rather than replacing) keeps user-authored instructions intact while making the
 * search sentence the last thing the model reads, which is what wins when two instructions
 * contradict each other.
 */
internal fun List<OpenAiMessage>.withWebSearchNotice(
    flavor: VendorFlavor,
): List<OpenAiMessage> {
    val notice = webSearchPromptNotice(flavor)?.let { it + currentDateNotice() } ?: return this
    val index = indexOfFirst { it.role == "system" }
    if (index < 0) {
        return listOf(
            OpenAiMessage(
                role = "system",
                content = listOf(OpenAiContentPart(type = "text", text = notice.trim())),
            ),
        ) + this
    }
    val system = this[index]
    val parts = system.content.orEmpty() + OpenAiContentPart(type = "text", text = notice)
    return toMutableList().also { it[index] = system.copy(content = parts) }
}

/**
 * Tells the model today's real date so it does not guess one and search for stale data.
 *
 * DeepSeek's server-side search decides the query itself from the model's reasoning. Without a
 * date anchor the model guesses the month and searches for the wrong day — a "today's weather"
 * request returned 2026-05-19 results on 2026-11-19. The date is appended to the search notice so
 * it only ever appears when web search is actually enabled.
 */
private fun currentDateNotice(): String {
    val now = ZonedDateTime.now()
    val formatted = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE", java.util.Locale.US))
    val zone = now.zone.id
    return "\nToday is $formatted ($zone). When the user says \"today\", \"tomorrow\", " +
        "or \"most recent\", use this date, not a guessed one."
}

/** Resolves the flavor the same way the request path does, so the notice matches the wire form. */
internal fun resolvedSearchFlavor(config: ProviderConfig): VendorFlavor =
    VendorFlavorResolver.resolve(
        explicit = config.vendorFlavor,
        baseUrl = config.baseUrl,
        modelId = config.modelId,
    )

/**
 * True when a generation asked for hosted search, produced an answer, and got no sources back.
 *
 * Bailian in particular may accept `enable_search` with HTTP 200 and answer from memory: the switch
 * is on, the notice was sent, the request is well formed, and the reply simply contains no source
 * fields. Nothing on the client can force the search to happen, so this is recorded as a diagnostic
 * rather than shown as an error — but a silent no-op is exactly the failure mode worth logging.
 */
internal fun hostedSearchReturnedNoSources(
    searchEffective: Boolean,
    replyHasText: Boolean,
    citationCount: Int,
): Boolean = searchEffective && replyHasText && citationCount == 0
