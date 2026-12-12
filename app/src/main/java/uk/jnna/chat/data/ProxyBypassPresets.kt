package uk.jnna.chat.data

/**
 * 决定 Z / 44: the "免代理" list as three switches instead of a free-text CIDR box.
 *
 * A hand-typed bypass list is a power feature with a sharp edge: one wrong digit silently sends
 * 192.168.1.0/24 traffic to a remote node, and on a phone keyboard a typo is the normal case. Three
 * named groups cover what a phone actually needs — this device, the local network, and `.local`
 * names — and the exact CIDRs stay in one place where they can be reviewed and tested.
 *
 * [LOOPBACK] is not optional: `ProxySettingsSynchronizer.MANDATORY_BYPASS` is always merged in, so
 * turning it off here cannot send localhost to a node even if the UI is somehow bypassed.
 */
enum class ProxyBypassPreset(vararg val entries: String) {
    LOOPBACK("localhost", "127.0.0.0/8"),
    LAN("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"),
    LOCAL_NAMES("*.local"),
}

object ProxyBypassPresets {

    /** Presets whose entries appear in [stored]; an unreadable/empty list selects the defaults. */
    fun select(stored: String): Set<ProxyBypassPreset> {
        val present = stored.split('\n', ',', ' ')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .map(String::lowercase)
            .toSet()
        if (present.isEmpty()) return setOf(ProxyBypassPreset.LOOPBACK, ProxyBypassPreset.LAN)
        return ProxyBypassPreset.entries
            .filter { preset -> preset.entries.any { it.lowercase() in present } }
            .toSet()
    }

    /**
     * The stored form for [selected].
     *
     * Only preset entries are written: a list typed by hand in an earlier version is replaced by
     * whatever the switches say, which is the point of the change — no one should be able to keep an
     * unverified CIDR in there. [select] then reports exactly the switches that are on.
     */
    fun compose(selected: Set<ProxyBypassPreset>): String =
        ProxyBypassPreset.entries
            .filter(selected::contains)
            .flatMap { preset -> preset.entries.toList() }
            .joinToString("\n")

    fun toggle(selected: Set<ProxyBypassPreset>, preset: ProxyBypassPreset): Set<ProxyBypassPreset> =
        if (preset in selected) selected - preset else selected + preset
}
