package uk.jnna.chat.tunnel

/**
 * Strips everything identifying from a line of engine log or a generated config (2026-12-11, 43).
 *
 * The tunnel log is the only place an outbound dial failure says *why* — "dial tcp: operation not
 * permitted", "i/o timeout", a TLS alert — and it is worth nothing if it cannot be pasted into a chat
 * without the user handing over their node credentials. So the rule is inverted from usual: the
 * default is to keep the sentence and drop the values, never to keep the values and hope.
 *
 * Two layers, because they catch different leaks:
 *  - [secrets] — the active node's own host, uuid, password, public key and short id, matched
 *    literally. These are known at start time and are exact.
 *  - the patterns below — anything shaped like a credential even when it arrived from a log line we
 *    did not expect (a new engine version printing a different format).
 */
object TunnelLogRedactor {

    private const val MASK_NODE = "<节点地址>"
    private const val MASK_CREDENTIAL = "<已隐去>"
    private const val MASK_KEY = "<密钥>"

    private val uuidPattern =
        Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** `uuid=…`, `password=…`, `public_key=…` and the JSON spellings of the same. */
    private val credentialPattern = Regex(
        "(?i)(\"?(?:uuid|password|passwd|secret|token|public_key|short_id|private_key)\"?\\s*[:=]\\s*\"?)([^\"\\s,;}\\]]+)"
    )

    /** A long opaque token: base64 keys, session ids, subscription ids. */
    private val opaqueTokenPattern = Regex("[A-Za-z0-9+/_\\-]{24,}={0,2}")

    /** Any IPv4 address (optionally with a port) except loopback, which is context, not a secret. */
    private val ipv4Pattern = Regex("\\b(?!127\\.)(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(?::\\d{1,5})?\\b")

    /** Host names are only masked when they are the node's own host, handled by [secrets]. */
    fun redact(text: String, secrets: List<String> = emptyList()): String {
        if (text.isEmpty()) return text
        var out = text
        secrets.filter { it.isNotBlank() && it.length >= 4 }
            .sortedByDescending(String::length)
            .forEach { secret ->
                out = out.replace(secret, if (secret.count { it == '.' } >= 1 || secret.contains(':')) MASK_NODE else MASK_CREDENTIAL)
            }
        out = credentialPattern.replace(out) { match -> match.groupValues[1] + MASK_CREDENTIAL }
        out = uuidPattern.replace(out, MASK_CREDENTIAL)
        out = opaqueTokenPattern.replace(out) { match ->
            // Only mask runs that look like a key rather than an English word in a sentence.
            if (match.value.any(Char::isDigit)) MASK_KEY else match.value
        }
        out = ipv4Pattern.replace(out, MASK_NODE)
        return out
    }
}
