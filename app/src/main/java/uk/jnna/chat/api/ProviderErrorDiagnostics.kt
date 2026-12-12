package uk.jnna.chat.api

/**
 * 49: the text behind 「复制诊断信息」 on an error — raw code and provider name in, key never out.
 *
 * The sentence a user reads deliberately contains no status code and no provider sentence (see
 * [ProviderFailureClassifier]). That information is not thrown away, it moves here: support needs the
 * exact code and the provider's own words to tell a wrong key from a retired model, and the user
 * needs to be able to hand it over without handing over a credential at the same time.
 *
 * Two jobs, both pure and both tested:
 *  - [statusCodeOf] recovers the code from a persisted error line, in either the English or the
 *    Chinese wrapper the app has written over its lifetime.
 *  - [scrub] removes anything credential-shaped: `sk-…`, `AIza…`, bearer tokens, and any `key=…`
 *    style pair. The provider's original sentence is otherwise kept verbatim.
 */
object ProviderErrorDiagnostics {

    private const val MASK = "<已隐去>"

    private val statusPatterns = listOf(
        Regex("""(?i)network error \((-?\d+)\)"""),
        Regex("""网络错误（(-?\d+)）"""),
        Regex("""(?i)\bstatus(?:\s*code)?\D{0,3}(-?\d{3})\b"""),
    )

    /** `sk-…`, `AIza…`, `Bearer …`, and `key=…` pairs; never the words around them. */
    private val credentialPatterns = listOf(
        Regex("""\bsk-[A-Za-z0-9_\-]{6,}"""),
        Regex("""\bAIza[0-9A-Za-z_\-]{10,}"""),
        Regex("""(?i)\bbearer\s+[A-Za-z0-9._\-]{6,}"""),
        Regex("""(?i)\b(?:api[_-]?key|access[_-]?token|authorization|token|secret)\b\s*[:=]\s*["']?[^"'\s,;}]{4,}"""),
        Regex("""(?i)("(?:api_?key|token|authorization|secret)"\s*:\s*")[^"]{4,}(")"""),
    )

    fun statusCodeOf(errorText: String?): Int? {
        if (errorText.isNullOrBlank()) return null
        statusPatterns.forEach { pattern ->
            val code = pattern.find(errorText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (code != null) return code
        }
        return null
    }

    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        credentialPatterns.forEach { pattern ->
            out = pattern.replace(out) { match ->
                val groups = match.groupValues
                when (groups.size) {
                    3 -> groups[1] + MASK + groups[2]
                    else -> {
                        // Keep a `key=` style prefix so the shape of the line survives.
                        val prefix = match.value.takeWhile { it != '"' && it != '\'' }
                            .substringBeforeLast('=').substringBeforeLast(':')
                        if (match.value.contains('=') || match.value.contains(':')) "$prefix=$MASK" else MASK
                    }
                }
            }
        }
        return out
    }
}
