package uk.jnna.chat.tunnel

/**
 * In-memory ring buffer of the tunnel engine's own log lines (2026-12-11, 43).
 *
 * The engine reports through the core's log stream (46: `CommandClient.writeLogs`, formerly
 * `PlatformInterface.writeLog`), which used to only reach [uk.jnna.chat.util.DebugLog] and therefore
 * only existed in a debug build — the release device, which is the only one that can reproduce a
 * device-only failure, kept no record at all. Keeping the last few hundred lines in memory costs
 * nothing and is what makes "复制诊断信息" able to carry the real outbound error.
 *
 * Lines are redacted on the way in, not on the way out: nothing that could identify a node ever sits
 * in memory in a form that a later export could leak.
 */
object TunnelLogBuffer {

    private const val CAPACITY = 400

    private val lines = ArrayDeque<String>()
    private var secrets: List<String> = emptyList()

    /** The active node's identifying values, so [TunnelLogRedactor] can mask them literally. */
    @Synchronized
    fun setSecrets(values: List<String>) {
        secrets = values.filter(String::isNotBlank)
    }

    @Synchronized
    fun record(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        lines.addLast(TunnelLogRedactor.redact(line, secrets))
        while (lines.size > CAPACITY) lines.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    /**
     * Filters a whole export document (44), using the same secrets the buffer redacts with.
     *
     * The export is assembled from several sources — state line, config, engine log — and only the
     * last two went through this object on the way in. Running the finished text through it means a
     * newly added line cannot reintroduce a leak just because nobody remembered to redact it.
     */
    @Synchronized
    fun redactForExport(text: String): String = TunnelLogRedactor.redact(text, secrets)

    @Synchronized
    fun size(): Int = lines.size

    @Synchronized
    fun clear() {
        lines.clear()
        secrets = emptyList()
    }
}
