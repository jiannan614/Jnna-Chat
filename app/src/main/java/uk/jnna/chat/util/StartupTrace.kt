package uk.jnna.chat.util

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Cold-start timings for the current process, measured from the start the kernel recorded rather
 * than from the first line of Kotlin that runs.
 *
 * The numbers are appended to logcat under [TAG] and the last completed run is kept in a small
 * preferences file so the settings screen can show it without a debugger attached. Nothing here is
 * on a hot path: each mark is one clock read plus one string append, and reporting happens once.
 */
internal object StartupTrace {

    private const val TAG = "JnnaStartup"
    private const val PREFS = "startup_stats"
    private const val KEY_TOTAL = "last_total_ms"
    private const val KEY_BREAKDOWN = "last_breakdown"

    private data class Mark(val name: String, val atMillis: Long)

    private val marks = CopyOnWriteArrayList<Mark>()

    @Volatile
    private var finished = false

    /** Milliseconds since the OS forked this process, or since [android.os.SystemClock] boot. */
    private fun sinceProcessStart(): Long {
        val now = android.os.SystemClock.uptimeMillis()
        val processStart = runCatching { android.os.Process.getStartUptimeMillis() }
            .getOrDefault(0L)
        // A process start after "now" means the clock source disagreed; fall back to the raw uptime
        // so the trace stays monotonic instead of reporting negative offsets.
        return if (processStart in 1L..now) now - processStart else now
    }

    fun mark(name: String) {
        if (finished) return
        val at = sinceProcessStart()
        marks.add(Mark(name, at))
        // Routed through DebugLog so release builds stay silent unless diagnostics are forced.
        DebugLog.d(TAG, "$name +${at}ms")
    }

    /**
     * Records the run as complete. Called once, when the first real frame is on screen, so later
     * activity re-creation cannot overwrite the cold-start number with a warm one.
     */
    fun finish(context: Context) {
        if (finished) return
        val at = sinceProcessStart()
        marks.add(Mark("firstFrame", at))
        finished = true
        val breakdown = marks.joinToString(" ") { "${it.name}=${it.atMillis}" }
        DebugLog.d(TAG, "cold start ${at}ms | $breakdown")
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_TOTAL, at)
                .putString(KEY_BREAKDOWN, breakdown)
                .apply()
        }
    }

    /** Total cold-start time of the previous run, in milliseconds, or 0 when there is none. */
    fun lastTotalMillis(context: Context): Long = runCatching {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_TOTAL, 0L)
    }.getOrDefault(0L)

    fun lastBreakdown(context: Context): String = runCatching {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BREAKDOWN, "")
            .orEmpty()
    }.getOrDefault("")
}
