package uk.jnna.chat.data

/** What the 免代理 area holds: three named groups, plus the domains the user added by hand. */
data class ProxyBypassState(
    val presets: Set<ProxyBypassPreset>,
    val customDomains: List<String>,
)

/** Why an entry was refused. The page turns each one into a sentence next to the field. */
enum class BypassRejection {
    EMPTY,
    ADDRESS_RANGE,
    NOT_A_DOMAIN,
    DUPLICATE,
    TOO_MANY,
    TOO_LONG,
}

data class BypassAddResult(val domains: List<String>, val rejection: BypassRejection?) {
    val added: Boolean get() = rejection == null
}

/**
 * 45: the 免代理 list as **three switches plus named domains** — never a text box of ranges.
 *
 * 44 already replaced the free-text list with three switches, but it threw away anything the user had
 * typed by hand (one wrong digit in a range silently sends a subnet through a remote node, so the
 * whole field had to go). The domains people actually type — a printer, a NAS, a company host — are
 * not ranges and are worth keeping, so they move into their own chip list with validation instead of
 * being deleted.
 *
 * Stored form is unchanged: one newline-separated string, the presets' own entries first, then the
 * user's domains. That keeps the existing consumer (`HttpClient` bypass) working and makes the
 * migration a read-time concern rather than a data rewrite.
 */
object ProxyBypassModel {

    /** 45 default: all three switches on. */
    val DEFAULT_PRESETS: Set<ProxyBypassPreset> = setOf(
        ProxyBypassPreset.LOOPBACK,
        ProxyBypassPreset.LAN,
        ProxyBypassPreset.LOCAL_NAMES,
    )

    const val MAX_DOMAINS = 32
    const val MAX_LENGTH = 253

    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val DOMAIN = Regex(
        """^(\*\.)?([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$""",
    )

    /**
     * Reads both stored halves and folds anything an older version left in the shared list into
     * [ProxyBypassState.customDomains]. Address ranges are *not* carried over: they are exactly what
     * the switches replaced, and the three groups already cover every private range a phone meets.
     */
    fun read(storedPresets: String, storedCustom: String): ProxyBypassState {
        val entries = storedPresets.split('\n', ',', ' ')
            .map(String::trim)
            .filter(String::isNotEmpty)
        val presets = if (entries.isEmpty()) {
            DEFAULT_PRESETS
        } else {
            ProxyBypassPresets.select(storedPresets)
        }
        val known = ProxyBypassPreset.entries
            .flatMap { preset -> preset.entries.toList() }
            .map(String::lowercase)
            .toSet()
        val leftovers = entries
            .map(String::lowercase)
            .filter { it !in known }
            .filter { isDomain(it) }
        val custom = (storedCustom.split('\n') + leftovers)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
        return ProxyBypassState(presets = presets, customDomains = custom)
    }

    /** The string the proxy layer consumes: group entries first, then the user's domains. */
    fun compose(state: ProxyBypassState): String =
        (ProxyBypassPresets.compose(state.presets).split('\n').filter(String::isNotEmpty) +
            state.customDomains)
            .distinct()
            .joinToString("\n")

    fun composeCustom(domains: List<String>): String = domains.joinToString("\n")

    fun toggle(state: ProxyBypassState, preset: ProxyBypassPreset): ProxyBypassState =
        state.copy(presets = ProxyBypassPresets.toggle(state.presets, preset))

    /** Lower-cases and strips a pasted URL down to its host, so "https://nas.local/x" still works. */
    fun normalize(input: String): String {
        var text = input.trim().lowercase()
        text = text.substringAfter("://", text)
        text = text.substringBefore('/')
        text = text.substringBefore('?')
        // "nas.local:5000" is a host with a port, not a range: the port is dropped so the chip shows
        // the same name the proxy layer compares against.
        val colon = text.lastIndexOf(':')
        if (colon > 0 && text.substring(colon + 1).all(Char::isDigit)) {
            text = text.substring(0, colon)
        }
        return text.trim()
    }

    fun classify(raw: String, existing: List<String>): BypassRejection? {
        val text = normalize(raw)
        if (text.isEmpty()) return BypassRejection.EMPTY
        // A range is refused by design: the three switches own every private range, and a hand-typed
        // one is the single most common way to send a subnet somewhere the user did not mean.
        if (text.contains('/') || IPV4.matches(text) || text.contains(':')) {
            return BypassRejection.ADDRESS_RANGE
        }
        if (text.length > MAX_LENGTH) return BypassRejection.TOO_LONG
        if (!DOMAIN.matches(text)) return BypassRejection.NOT_A_DOMAIN
        if (text in existing) return BypassRejection.DUPLICATE
        return null
    }

    fun add(raw: String, existing: List<String>): BypassAddResult {
        if (existing.size >= MAX_DOMAINS) return BypassAddResult(existing, BypassRejection.TOO_MANY)
        val rejection = classify(raw, existing)
        return if (rejection != null) {
            BypassAddResult(existing, rejection)
        } else {
            BypassAddResult(existing + normalize(raw), null)
        }
    }

    fun remove(domain: String, existing: List<String>): List<String> = existing - domain

    private fun isDomain(text: String): Boolean =
        DOMAIN.matches(text) && !IPV4.matches(text)
}
