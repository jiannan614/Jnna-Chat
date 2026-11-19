package uk.jnna.chat.api.openai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.model.CitationPolicy

/**
 * Sources that vendors report outside `annotations`.
 *
 * The vendor sheet (2026-11) documents one search-result field per vendor: Qwen `search_info`,
 * Hunyuan `search_results`, GLM `web_search`, ERNIE `references`/`citations`. Only DeepSeek sends
 * typed `url_citation` annotations; the others return plain objects whose nesting differs per
 * vendor and API version. Instead of hard-coding five shapes that will drift, this walks the
 * response chunk for the documented container names and lifts any object that carries a URL.
 *
 * The rule is deliberately conservative: no URL means no source. An unrecognised shape therefore
 * contributes nothing rather than inventing a citation, and a chunk without any container key is
 * rejected by [looksLikeSourceChunk] before any JSON parsing happens.
 */
internal object VendorSearchCitations {

    /** Documented response fields that carry search results. */
    private val CONTAINER_KEYS = setOf(
        "search_info",
        "search_results",
        "web_search",
        "references",
        "citations",
        "sources",
    )

    private val URL_KEYS = listOf("url", "link", "href", "source_url")
    private val TITLE_KEYS = listOf("title", "name", "site_name", "source_name", "source")

    private const val MAX_SOURCES_PER_CHUNK = 20
    private const val MAX_DEPTH = 5

    /**
     * Cheap pre-check: a chunk that does not even name a container field cannot carry sources,
     * and paying a JSON tree walk for every streamed token would be wasteful.
     */
    fun looksLikeSourceChunk(raw: String): Boolean =
        CONTAINER_KEYS.any { raw.contains("\"$it\"") }

    /**
     * Emits one citation per distinct URL found anywhere under a container field. Offsets are not
     * invented: vendors that report no `start_index`/`end_index` get a source entry without an
     * inline anchor, which is exactly what the sources strip renders.
     */
    suspend fun emitFromChunk(
        chunk: JsonObject,
        providerName: String,
        answerText: String,
        emittedKeys: MutableSet<String>,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val sources = mutableListOf<Pair<String, String?>>()
        collectContainers(chunk, sources, depth = 0, budget = MAX_SOURCES_PER_CHUNK)
        sources.forEach { (url, title) ->
            val citation = CitationPolicy.create(
                provider = providerName.lowercase(),
                kind = "url",
                title = title,
                url = url,
                anchors = emptyList(),
                answerText = answerText,
            ) ?: return@forEach
            if (!emittedKeys.add("${citation.sourceId}|${citation.url.orEmpty()}")) return@forEach
            emit(StreamEvent.CitationUpdate(citation))
        }
    }

    private fun collectContainers(
        element: JsonElement,
        out: MutableList<Pair<String, String?>>,
        depth: Int,
        budget: Int,
    ) {
        if (depth > MAX_DEPTH || out.size >= budget) return
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (key.lowercase() in CONTAINER_KEYS) {
                    collectSources(value, out, depth = 0, budget = budget)
                } else {
                    collectContainers(value, out, depth + 1, budget)
                }
            }
            is JsonArray -> element.forEach { collectContainers(it, out, depth + 1, budget) }
            else -> Unit
        }
    }

    private fun collectSources(
        element: JsonElement,
        out: MutableList<Pair<String, String?>>,
        depth: Int,
        budget: Int,
    ) {
        if (depth > MAX_DEPTH || out.size >= budget) return
        when (element) {
            is JsonObject -> {
                val url = URL_KEYS.firstNotNullOfOrNull { key ->
                    element[key].textOrNull()
                        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                }
                if (url != null && out.none { it.first == url }) {
                    val title = TITLE_KEYS.firstNotNullOfOrNull { key ->
                        element[key].textOrNull()
                    }
                    out += url to title
                }
                element.values.forEach { collectSources(it, out, depth + 1, budget) }
            }
            is JsonArray -> element.forEach { collectSources(it, out, depth + 1, budget) }
            else -> Unit
        }
    }

    private fun JsonElement?.textOrNull(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.takeIf { it.isNotBlank() && it != "null" }
    }
}
