package uk.jnna.chat.tunnel

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The generated config, with the node's secrets replaced by a marker (2026-12-11, 43).
 *
 * The point of exporting the config is to answer "is the outbound actually built the way the node
 * says it is" — which fields exist, which are empty, what their shape is — and that question is
 * answered by the *presence* of a value, not by the value. So every secret is replaced by
 * `<已隐去:n>` where n is the original length: `flow` with a value, `uuid` with 36 characters, an
 * empty `public_key`, all remain distinguishable, while nothing that could authenticate survives.
 *
 * A config that will not parse is exported as-is minus nothing — but that cannot happen for a config
 * this app generated itself; the fallback exists so the export never silently returns an empty string.
 */
object TunnelConfigRedactor {

    private val secretKeys = setOf("uuid", "password", "public_key", "short_id", "server", "private_key")

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun redact(config: String): String {
        val element = runCatching { Json.parseToJsonElement(config) }.getOrNull()
            ?: return TunnelLogRedactor.redact(config)
        return json.encodeToString(JsonElement.serializer(), walk(element))
    }

    private fun walk(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (key, value) ->
            when {
                key.lowercase() !in secretKeys -> walk(value)
                value is JsonNull -> value
                else -> mask(value)
            }
        })
        is JsonArray -> JsonArray(element.map(::walk))
        else -> element
    }

    private fun mask(value: JsonElement): JsonElement {
        val text = (value as? JsonPrimitive)?.content ?: return JsonPrimitive("<已隐去>")
        if (text.isEmpty()) return JsonPrimitive("")
        return JsonPrimitive("<已隐去:${text.length}>")
    }
}
