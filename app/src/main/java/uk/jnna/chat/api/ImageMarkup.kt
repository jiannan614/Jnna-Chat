package uk.jnna.chat.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One image the model asked the client to generate, written into its reply as markup. */
internal data class ImageOp(
    /** Self-contained picture description; the model is told never to write "as above". */
    val prompt: String,
    /** Requested pixel size, already normalised to one of [ImageMarkup.SUPPORTED_SIZES]. */
    val size: String = ImageMarkup.DEFAULT_SIZE,
)

/** Clean prose plus whatever image requests the reply carried. */
internal data class ImageExtraction(
    val text: String,
    val ops: List<ImageOp>,
    /** Ops that were present but unparseable — audited, never fatal. */
    val dropped: Int = 0,
)

/**
 * The one parser for `<image_ops>` — the write half of the image protocol.
 *
 * Same shape as [MemoryMarkup] and for the same reason: the model writes the block as ordinary
 * text, so it streams into the bubble before anyone can act on it. Stripping is asymmetric —
 * a complete block disappears with its trailing blank lines, and an *unterminated* block is dropped
 * to the end of the string, because that is what a block looks like mid-stream. A tag never flashes
 * on screen, and the same text can be re-parsed at the terminal step to run the requests.
 *
 * Parsing is per-op tolerant: one malformed entry (bad JSON, missing prompt) is counted in
 * [ImageExtraction.dropped] and discarded; the rest of the batch still runs. A model that
 * half-understands the protocol must never lose a whole reply's worth of valid requests.
 *
 * An unknown `size` is normalised to [DEFAULT_SIZE] rather than dropped: the protocol lists three
 * sizes, and a model that invents a fourth still asked for a picture.
 */
internal object ImageMarkup {
    const val OPEN = "<image_ops>"
    const val CLOSE = "</image_ops>"

    const val DEFAULT_SIZE = "1024x1024"

    /** The sizes the protocol offers; anything else falls back to [DEFAULT_SIZE]. */
    val SUPPORTED_SIZES: Set<String> = setOf("1024x1024", "1024x1792", "1792x1024")

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    fun containsMarkup(text: String): Boolean = text.contains(OPEN)

    /** Display path: complete blocks removed, an open block eats the rest of the stream. */
    fun stripForDisplay(text: String): String = extract(text, collectOps = false).text

    /** Terminal path: clean prose + the requests, from the same single pass. */
    fun extractAndStrip(text: String): ImageExtraction = extract(text, collectOps = true)

    private fun extract(text: String, collectOps: Boolean): ImageExtraction {
        if (!containsMarkup(text)) return ImageExtraction(text, emptyList())
        val out = StringBuilder(text.length)
        val ops = mutableListOf<ImageOp>()
        var dropped = 0
        var cursor = 0
        while (cursor < text.length) {
            val start = text.indexOf(OPEN, cursor)
            if (start < 0) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, start)
            val close = text.indexOf(CLOSE, start + OPEN.length)
            if (close < 0) {
                // Still streaming, or never closed: nothing after the opening tag is prose.
                break
            }
            if (collectOps) {
                val parsed = parseBlock(text.substring(start + OPEN.length, close))
                ops += parsed.ops
                dropped += parsed.dropped
            }
            cursor = close + CLOSE.length
            while (cursor < text.length && text[cursor].isWhitespace()) cursor++
        }
        return ImageExtraction(out.toString().trimEnd(), ops, dropped)
    }

    private data class ParsedBlock(val ops: List<ImageOp>, val dropped: Int)

    private fun parseBlock(body: String): ParsedBlock {
        val root = runCatching { json.parseToJsonElement(stripFences(body)).jsonObject }.getOrNull()
            ?: return ParsedBlock(emptyList(), 1)
        val array = runCatching { root["ops"]?.jsonArray }.getOrNull()
            ?: return ParsedBlock(emptyList(), 1)
        val ops = mutableListOf<ImageOp>()
        var dropped = 0
        array.forEach { element ->
            val op = runCatching { parseOp(element.jsonObject) }.getOrNull()
            if (op == null) dropped++ else ops += op
        }
        return ParsedBlock(ops, dropped)
    }

    /**
     * Removes a ```json fence the model added despite being told not to.
     *
     * Cheap tolerance where it is safe: the fence carries no meaning, and refusing the whole reply
     * because of it would waste a request the user already paid for.
     */
    private fun stripFences(body: String): String {
        val trimmed = body.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```")
            .removePrefix("json")
            .removeSuffix("```")
            .trim()
    }

    private fun parseOp(obj: JsonObject): ImageOp? {
        val prompt = obj["prompt"]?.jsonPrimitive?.content?.trim()
        if (prompt.isNullOrEmpty()) return null
        val requested = obj["size"]?.jsonPrimitive?.content?.trim()
        return ImageOp(
            prompt = prompt,
            size = requested?.takeIf { it in SUPPORTED_SIZES } ?: DEFAULT_SIZE,
        )
    }
}
