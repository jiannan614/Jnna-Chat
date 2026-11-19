package uk.jnna.chat.api.openai

import uk.jnna.chat.api.OpenAiChatAnnotation
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.model.CitationAnchor
import uk.jnna.chat.model.CitationPolicy

/**
 * Projects Chat Completions `delta.annotations` onto the shared citation pipeline.
 *
 * DeepSeek's hosted `deepseek_web_search` never returns a client-executed tool call: the search
 * runs server-side and the sources arrive as `url_citation` annotations on the answer stream. The
 * Responses API path already produced [StreamEvent.CitationUpdate] events, so this keeps one
 * representation instead of teaching the UI a second citation shape.
 *
 * Offsets are code points into the answer produced so far. A relay that reports them before the
 * corresponding text has streamed cannot be anchored inline; the source is still recorded, which
 * keeps the "N sources" strip populated instead of silently dropping the search result.
 */
internal suspend fun emitChatCompletionCitations(
    annotations: List<OpenAiChatAnnotation>?,
    providerName: String,
    answerText: CharSequence,
    emittedKeys: MutableSet<String>,
    emit: suspend (StreamEvent) -> Unit,
) {
    annotations.orEmpty().forEach { annotation ->
        if (!annotation.type.equals("url_citation", ignoreCase = true)) return@forEach
        val payload = annotation.urlCitation ?: return@forEach
        val start = payload.startIndex ?: -1
        val end = payload.endIndex ?: -1
        val citedText = if (start >= 0 && end > start && end <= answerText.length) {
            answerText.substring(start, end)
        } else {
            null
        }
        val citation = CitationPolicy.create(
            provider = providerName.lowercase(),
            kind = "url",
            title = payload.title,
            url = payload.url,
            anchors = if (citedText == null) {
                emptyList()
            } else {
                listOf(
                    CitationAnchor(
                        startIndex = start,
                        endIndex = end,
                        citedText = citedText,
                    ),
                )
            },
            answerText = answerText.toString(),
        ) ?: return@forEach
        val key = buildString {
            append(citation.sourceId)
            citation.anchors.forEach { anchor ->
                append(':').append(anchor.startIndex).append(':').append(anchor.endIndex)
            }
        }
        if (emittedKeys.add(key)) emit(StreamEvent.CitationUpdate(citation))
    }
}
