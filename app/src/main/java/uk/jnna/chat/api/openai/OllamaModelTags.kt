package uk.jnna.chat.api.openai

import uk.jnna.chat.api.HttpClient
import uk.jnna.chat.api.ModelFetchEmptyResultException
import uk.jnna.chat.api.ModelFetchHttpException
import uk.jnna.chat.api.decodeModelFetchResponse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Ollama's own model list (`GET /api/tags`).
 *
 * Ollama exposes the models that are actually pulled at this endpoint; `/v1/models` is only a
 * compatibility shim. Asking the vendor's own endpoint first is what "refresh by protocol" means for
 * a local Ollama server, and it keeps the fallback honest: anything that is not a loopback Ollama on
 * its default port is left to the OpenAI-compatible `/models` path.
 */
internal object OllamaModelTags {

    private val json = Json { ignoreUnknownKeys = true }

    /** `/api/tags` URL for a loopback Ollama base URL, or null for every other endpoint. */
    fun tagsUrl(baseUrl: String): String? {
        val uri = runCatching { java.net.URI(baseUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "127.0.0.1" && host != "localhost" && host != "::1" && host != "[::1]") return null
        if (uri.port != DEFAULT_PORT) return null
        return "http://$host:${uri.port}/api/tags"
    }

    fun fetch(providerId: String, url: String): List<String> {
        val response = HttpClient.fetchModelsResponse(url, emptyMap(), null, providerId = providerId)
        if (!response.isSuccessful) {
            throw ModelFetchHttpException(response.code, response.body.takeIf(String::isNotBlank))
        }
        val payload = decodeModelFetchResponse {
            json.decodeFromString<OllamaTagsResponse>(response.body)
        }
        val names = payload.models
            .mapNotNull { it.name?.takeIf(String::isNotBlank) }
            .distinct()
            .sorted()
        if (names.isEmpty()) throw ModelFetchEmptyResultException()
        return names
    }

    private const val DEFAULT_PORT = 11434

    @Serializable
    private data class OllamaTagsResponse(val models: List<OllamaTagsModel> = emptyList())

    @Serializable
    private data class OllamaTagsModel(val name: String? = null)
}
