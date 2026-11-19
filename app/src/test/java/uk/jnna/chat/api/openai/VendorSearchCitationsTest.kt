package uk.jnna.chat.api.openai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.StreamEvent

class VendorSearchCitationsTest {

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun sourcesFor(raw: String, emitted: MutableSet<String>): List<StreamEvent.CitationUpdate> {
        val chunk = json.parseToJsonElement(raw).jsonObject
        val events = mutableListOf<StreamEvent.CitationUpdate>()
        VendorSearchCitations.emitFromChunk(chunk, "Qwen", "", emitted) { event ->
            if (event is StreamEvent.CitationUpdate) events += event
        }
        return events
    }

    @Test
    fun plainContentChunkIsRejectedWithoutParsing() {
        assertFalse(VendorSearchCitations.looksLikeSourceChunk("""{"choices":[{"delta":{"content":"hi"}}]}"""))
        assertTrue(
            VendorSearchCitations.looksLikeSourceChunk(
                """{"choices":[{"delta":{"search_info":[]}}]}""",
            ),
        )
        assertTrue(
            VendorSearchCitations.looksLikeSourceChunk(
                """{"choices":[{"delta":{"web_search":[]}}]}""",
            ),
        )
    }

    @Test
    fun qwenSearchInfoBecomesSources() = runBlocking {
        val events = sourcesFor(
            """
            {"choices":[{"delta":{
              "search_info":{"search_results":[
                {"title":"Example A","url":"https://a.example/doc"},
                {"title":"Example B","link":"https://b.example/doc"}
              ]}
            }}]}
            """.trimIndent(),
            mutableSetOf(),
        )
        assertEquals(2, events.size)
        assertEquals("https://a.example/doc", events[0].citation.url)
        assertEquals("Example A", events[0].citation.title)
        assertEquals("https://b.example/doc", events[1].citation.url)
    }

    @Test
    fun hunyuanSearchResultsAndGlmWebSearchUseTheSameReader() = runBlocking {
        val hunyuan = sourcesFor(
            """{"choices":[{"delta":{"search_results":[{"title":"HY","url":"https://hy.example"}]}}]}""",
            mutableSetOf(),
        )
        assertEquals(1, hunyuan.size)
        val glm = sourcesFor(
            """{"choices":[{"delta":{"web_search":[{"title":"GLM","link":"https://glm.example"}]}}]}""",
            mutableSetOf(),
        )
        assertEquals(1, glm.size)
        assertEquals("https://glm.example", glm.single().citation.url)
    }

    @Test
    fun entriesWithoutAUrlAreIgnoredInsteadOfInventingACitation() = runBlocking {
        val events = sourcesFor(
            """{"choices":[{"delta":{"references":[{"title":"no link here"},{"url":"not-a-url"}]}}]}""",
            mutableSetOf(),
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun repeatedChunksDoNotDuplicateTheSameSource() = runBlocking {
        val raw = """{"choices":[{"delta":{"search_info":[{"title":"A","url":"https://a.example"}]}}]}"""
        val seen = mutableSetOf<String>()
        val first = sourcesFor(raw, seen)
        val second = sourcesFor(raw, seen)
        assertEquals(1, first.size)
        assertTrue(second.isEmpty())
    }
}
