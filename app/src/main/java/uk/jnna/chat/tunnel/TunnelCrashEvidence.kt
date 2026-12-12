package uk.jnna.chat.tunnel

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 47: what the process was doing when it died, written before the thing that could kill it.
 *
 * 46 crashed on the first dial with **no diagnostics at all**, and the reason is structural rather
 * than a missing log call:
 *
 * - a Java-level crash is caught by [uk.jnna.chat.util.CrashReporter] and lands in
 *   `files/crash/pending.json` — that dialog exists, but the tunnel export never showed it;
 * - a crash inside the Go core never reaches Java at all. It does not need to: `Libbox.setup`
 *   redirects the core's stderr into `libbox-work/CrashReport-<source>.log`, so the Go panic or
 *   signal trace *is* on disk — nobody read that file before 47;
 * - a hard kill (SIGSEGV/SIGABRT before any handler runs) leaves neither, which is why every step
 *   of the start path is journalled here first, with `fsync`, and a `running.marker` is deleted only
 *   on an orderly stop. The journal therefore always answers "how far did it get".
 *
 * Nothing in this file formats a node's identity; the caller runs the finished text through the same
 * redactor as the rest of the export.
 */
object TunnelCrashEvidence {

    /** Where the journal lives. Kept out of the core's own working directory on purpose. */
    const val JOURNAL_DIR = "tunnel-diag"
    const val JOURNAL_FILE = "stage.log"
    const val RUNNING_MARKER = "running.marker"

    /** The core's working directory, named by [LibboxTunnelEngine]; also holds its stderr capture. */
    const val WORK_DIR = "libbox-work"

    /** [uk.jnna.chat.util.CrashReporter]'s directory and file. */
    private const val CRASH_DIR = "crash"
    private const val CRASH_FILE = "pending.json"

    private const val KEEP_LINES = 60
    private const val REPORT_LINES = 80
    private const val REPORT_CHARS = 6_000

    fun directory(filesDir: File): File = File(filesDir, JOURNAL_DIR).apply { mkdirs() }

    /**
     * Records one step. Called *before* the step runs, so a step that kills the process is still
     * named as the last entry.
     */
    fun stage(filesDir: File, name: String) {
        append(filesDir, "stage $name")
    }

    /** Engine start began; from here on an exit without [stop] is an abnormal one. */
    fun begin(filesDir: File, detail: String) {
        writeMarker(filesDir, detail)
        append(filesDir, "begin $detail")
    }

    /** The core is up (or reported running) — the interesting state to have reached. */
    fun running(filesDir: File, detail: String) {
        writeMarker(filesDir, detail)
        append(filesDir, "running $detail")
    }

    /** Orderly stop: the marker goes away, so the next launch knows the last run ended cleanly. */
    fun stop(filesDir: File, clean: Boolean) {
        append(filesDir, if (clean) "stop clean" else "stop forced")
        if (clean) runCatching { File(directory(filesDir), RUNNING_MARKER).delete() }
    }

    private fun writeMarker(filesDir: File, detail: String) {
        write(File(directory(filesDir), RUNNING_MARKER), "${now()} $detail\n")
    }

    private fun append(filesDir: File, line: String) {
        val file = File(directory(filesDir), JOURNAL_FILE)
        val kept = runCatching {
            if (file.exists()) file.readLines().takeLast(KEEP_LINES) else emptyList()
        }.getOrDefault(emptyList())
        write(file, (kept + "${now()} $line").joinToString("\n") + "\n")
    }

    /** Writes and syncs: a crash one instruction later must not lose the line. */
    private fun write(file: File, text: String) {
        runCatching {
            val bytes = text.toByteArray(Charsets.UTF_8)
            FileOutputStream(file, false).use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
        }
    }

    private fun now(): String =
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())

    /**
     * The whole crash section of the tunnel export.
     *
     * @param filesDir the app's `filesDir`
     */
    fun section(filesDir: File): String = buildString {
        appendLine("== 崩溃与阶段（47）==")
        val marker = File(directory(filesDir), RUNNING_MARKER)
        appendLine(
            when {
                marker.isFile -> "上次运行：异常退出（引擎启动后没有走到正常停止）"
                File(directory(filesDir), JOURNAL_FILE).length() > 0L -> "上次运行：已正常停止"
                else -> "上次运行：无记录"
            },
        )
        marker.takeIf { it.isFile }?.let { file ->
            runCatching { file.readText().trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { appendLine("未正常退出的现场：$it") }
        }
        appendLine()
        appendLine("== 阶段日志（最近 ${KEEP_LINES} 行）==")
        val journal = File(directory(filesDir), JOURNAL_FILE)
        val lines = runCatching { journal.takeIf { it.isFile }?.readLines().orEmpty() }
            .getOrDefault(emptyList())
        if (lines.isEmpty()) appendLine("(无记录)") else lines.forEach(::appendLine)
        appendLine()
        appendLine("== 原生崩溃报告（引擎 stderr）==")
        appendLine(nativeReport(File(filesDir, WORK_DIR)))
        appendLine()
        appendLine("== Java 崩溃（上次未捕获异常）==")
        appendLine(javaReport(File(filesDir, CRASH_DIR)))
    }.trimEnd()

    /**
     * The core's own crash output.
     *
     * `Libbox.setup` points the Go runtime's stderr at `CrashReport-<source>.log` in the working
     * directory, which is exactly where a Go panic, a `SIGSEGV` inside the core, or a
     * `checkptr` failure is printed with its goroutine trace — the closest thing to a tombstone this
     * app can read without root.
     */
    fun nativeReport(workDir: File): String {
        val reports = runCatching {
            workDir.listFiles { file ->
                file.isFile && file.name.startsWith("CrashReport", ignoreCase = true)
            }?.sortedByDescending { it.lastModified() }.orEmpty()
        }.getOrDefault(emptyList())
        if (reports.isEmpty()) return "(没有原生崩溃报告：目录 ${workDir.name}/ 下没有 CrashReport 文件)"
        val newest = reports.first()
        val text = runCatching { newest.readText() }.getOrNull().orEmpty()
        if (text.isBlank()) return "(存在 ${newest.name}，但内容为空)"
        val head = "文件 ${newest.name}（${text.length} 字符，${newest.lastModified()}）"
        val tail = text.takeLast(REPORT_CHARS)
            .lines()
            .takeLast(REPORT_LINES)
            .joinToString("\n")
        return "$head\n$tail"
    }

    /** The Java-side trace, if the last exit went through [uk.jnna.chat.util.CrashReporter]. */
    fun javaReport(crashDir: File): String {
        val file = File(crashDir, CRASH_FILE)
        if (!file.isFile || file.length() == 0L) return "(没有 Java 崩溃记录)"
        val text = runCatching { file.readText() }.getOrNull().orEmpty()
        if (text.isBlank()) return "(存在 ${CRASH_FILE}，但内容为空)"
        val trace = runCatching {
            org.json.JSONObject(text).optString("trace", "")
        }.getOrDefault("")
        val breadcrumbs = runCatching {
            org.json.JSONObject(text).optJSONArray("breadcrumbs")
        }.getOrNull()
        return buildString {
            if (trace.isNotBlank()) appendLine(trace.takeLast(REPORT_CHARS)) else appendLine("(报告里没有栈)")
            if (breadcrumbs != null && breadcrumbs.length() > 0) {
                appendLine("最近事件：")
                for (index in maxOf(0, breadcrumbs.length() - 20) until breadcrumbs.length()) {
                    appendLine("  " + breadcrumbs.optString(index))
                }
            }
        }.trimEnd()
    }
}
