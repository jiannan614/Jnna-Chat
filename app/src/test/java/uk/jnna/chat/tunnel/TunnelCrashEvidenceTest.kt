package uk.jnna.chat.tunnel

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 47: the evidence an export has to contain after a start that killed the process.
 *
 * Every case here is a file shape the app can actually produce on a device: a `SIGABRT` leaves only
 * the journal and, if the core printed it, a `CrashReport-*.log`; a Java exception leaves only
 * `crash/pending.json`.
 *
 * Robolectric is here for one reason: `org.json` is a stub in the plain unit-test runtime, and the
 * Java-report case reads real JSON.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TunnelCrashEvidenceTest {

    private fun filesDir(): File = Files.createTempDirectory("jnna-47").toFile()

    @Test
    fun `journal records the stage before the step that could crash`() {
        val root = filesDir()
        TunnelCrashEvidence.begin(root, "engine start requested")
        TunnelCrashEvidence.stage(root, "commandServer.start")
        TunnelCrashEvidence.stage(root, "startOrReloadService")

        val journal = File(File(root, TunnelCrashEvidence.JOURNAL_DIR), TunnelCrashEvidence.JOURNAL_FILE)
        val lines = journal.readLines()
        // Each line is `MM-dd HH:mm:ss <event>`; the timestamp is what makes "how long before the
        // crash" answerable, the event is what names the step.
        assertTrue(lines.first().endsWith("begin engine start requested"))
        assertTrue(lines.last().endsWith("stage startOrReloadService"))
        assertTrue(lines.all { Regex("""^\d\d-\d\d \d\d:\d\d:\d\d """).containsMatchIn(it) })
    }

    @Test
    fun `an unterminated run is reported as an abnormal exit and a clean stop clears it`() {
        val root = filesDir()
        TunnelCrashEvidence.begin(root, "engine start requested")
        TunnelCrashEvidence.stage(root, "startOrReloadService")

        val crashed = TunnelCrashEvidence.section(root)
        assertTrue(crashed.contains("上次运行：异常退出"))
        assertTrue(crashed.contains("startOrReloadService"))
        assertTrue(crashed.contains("未正常退出的现场："))
        assertTrue(crashed.contains("engine start requested"))

        TunnelCrashEvidence.stop(root, clean = true)
        val recovered = TunnelCrashEvidence.section(root)
        assertTrue("a clean stop must clear the marker", recovered.contains("上次运行：已正常停止"))
        assertFalse(recovered.contains("未正常退出的现场"))
        assertFalse(File(File(root, TunnelCrashEvidence.JOURNAL_DIR), TunnelCrashEvidence.RUNNING_MARKER).exists())
    }

    @Test
    fun `the native report is found by name and its tail is what gets exported`() {
        val root = filesDir()
        val work = File(root, TunnelCrashEvidence.WORK_DIR).apply { mkdirs() }
        // `Libbox.setup` names it after the crash source, which this app leaves empty.
        val report = File(work, "CrashReport-.log")
        report.writeText(
            buildString {
                repeat(200) { appendLine("filler line $it") }
                appendLine("panic: runtime error: invalid memory address or nil pointer dereference")
                appendLine("goroutine 1 [running]:")
            },
        )

        val section = TunnelCrashEvidence.nativeReport(work)
        assertTrue(section.contains("CrashReport-.log"))
        assertTrue(section.contains("nil pointer dereference"))
        assertFalse("the filler head must be trimmed, not exported", section.contains("filler line 0"))
    }

    @Test
    fun `no crash files reads as no crash files`() {
        val root = filesDir()
        assertTrue(TunnelCrashEvidence.nativeReport(File(root, TunnelCrashEvidence.WORK_DIR)).startsWith("(没有原生崩溃报告"))
        assertTrue(TunnelCrashEvidence.javaReport(File(root, "crash")).startsWith("(没有 Java 崩溃记录"))
    }

    @Test
    fun `the java report carries the trace and the breadcrumb trail`() {
        val root = filesDir()
        val crash = File(root, "crash").apply { mkdirs() }
        File(crash, "pending.json").writeText(
            JSONObject()
                .put("trace", "java.lang.IllegalStateException: boom\n\tat uk.jnna.chat.tunnel.X.y(X.kt:1)")
                .put(
                    "breadcrumbs",
                    org.json.JSONArray().put("1 tunnel:start").put("2 tunnel:setup"),
                )
                .toString(),
        )

        val section = TunnelCrashEvidence.javaReport(crash)
        assertTrue(section.contains("IllegalStateException: boom"))
        assertTrue(section.contains("最近事件："))
        assertTrue(section.contains("tunnel:setup"))
    }
}
