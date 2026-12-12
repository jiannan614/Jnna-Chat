package uk.jnna.chat.tunnel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 47: no platform callback may abort the process.
 *
 * The 46 build answered the five nil-unsafe callbacks with `null` and two of them with
 * `UnsupportedOperationException`. In sing-box 1.14 both are worse than a wrong answer: `service.go`
 * reads `result.UserId` / `platformUser.Username` / `[]byte(hostKey)` off whatever comes back, so a
 * `null` is a nil dereference inside the core, and an exception thrown across a JNI callback aborts
 * the process without a Java stack; both present as "the app closed itself, no logs".
 *
 * Source-level assertions on purpose: the failure mode is the *shape* of the return, which no unit
 * test can observe without an Android device and the real core.
 */
class LibboxPlatformCallbackContractTest {

    private fun code(): String = sourceFile("app/src/main/java/uk/jnna/chat/tunnel/LibboxTunnelEngine.kt")
        .readText()
        .lineSequence()
        .filterNot { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")
        }
        .joinToString("\n")

    @Test
    fun `nothing in the platform interface throws`() {
        val engine = code()
        assertFalse(
            "a JNI-boundary throw is a process abort, not a handled failure",
            engine.contains("UnsupportedOperationException"),
        )
        assertFalse(engine.contains("throw IllegalStateException"))
    }

    @Test
    fun `the callbacks the core dereferences all return an object or a string`() {
        val engine = code()
        listOf(
            // `service.go` does `result.UserId` / `platformUser.Username` on these two.
            "override fun findConnectionOwner(",
            "override fun lookupUser(",
            // `service.go` stringifies / byte-slices these.
            "override fun readSystemSSHHostKey(): String",
            "override fun lookupSFTPServer(): String",
            "override fun tailscaleHostname(): String",
        ).forEach { signature ->
            assertTrue("callback missing: $signature", engine.contains(signature))
        }
        // Nullable variants are exactly what the core cannot survive; the KDoc may say `null`, the
        // signature may not.
        listOf(
            "readSystemSSHHostKey(): String?",
            "lookupSFTPServer(): String?",
            "tailscaleHostname(): String?",
            "lookupUser(username: String): PlatformUser?",
            "): ConnectionOwner?",
        ).forEach { forbidden ->
            assertFalse("null-returning callback survived: $forbidden", engine.contains(forbidden))
        }
    }

    @Test
    fun `bridge and shell are inert objects rather than exceptions`() {
        val engine = code()
        assertTrue(engine.contains("override fun createBridge(options: BridgeOptions): BridgeSession"))
        assertTrue(engine.contains("override fun openShellSession("))
        assertTrue(engine.contains("InertBridgeSession"))
        assertTrue(engine.contains("InertShellSession"))
        // The inert objects must be non-null singletons implementing the Go-bound interfaces.
        assertTrue(engine.contains("private object InertBridgeSession : BridgeSession"))
        assertTrue(engine.contains("private object InertShellSession : ShellSession"))
        // An invalid descriptor, never a fabricated one.
        assertTrue(engine.contains("override fun fileDescriptor(): Int = -1"))
        assertTrue(engine.contains("override fun masterFD(): Int = -1"))
    }

    @Test
    fun `the not-attributed owner carries empty iterators rather than nil ones`() {
        val engine = code()
        assertTrue(engine.contains("owner.setUserId(-1)"))
        assertTrue(engine.contains("owner.setAndroidPackageNames(StringList(emptyList()))"))
        assertTrue(engine.contains("user.setGroups(Int32List(emptyList()))"))
    }

    @Test
    fun `the start path is journalled before each step`() {
        val engine = code()
        // The journal has to be written *before* the call it describes, otherwise a crash in that call
        // leaves the previous step as the last line.
        listOf(
            "TunnelCrashEvidence.begin(filesDir, \"engine start requested\")",
            "TunnelCrashEvidence.stage(context.filesDir, \"newCommandServer\")",
            "TunnelCrashEvidence.stage(context.filesDir, \"commandServer.start\")",
            "TunnelCrashEvidence.stage(context.filesDir, \"startOrReloadService\")",
            "TunnelCrashEvidence.running(filesDir, \"service started\")",
        ).forEach { marker -> assertTrue("journal marker missing: $marker", engine.contains(marker)) }
        val start = engine.indexOf("TunnelCrashEvidence.stage(context.filesDir, \"startOrReloadService\")")
        val call = engine.indexOf("commandServer.startOrReloadService(")
        assertTrue("the stage must be written before the call", start in 0 until call)
        assertTrue(engine.contains("TunnelCrashEvidence.stop(context.filesDir, clean = true)"))
    }

    private fun sourceFile(relativePath: String): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, relativePath)
            if (candidate.exists()) return candidate
            directory = directory.parentFile ?: return@repeat
        }
        error("Unable to locate source: $relativePath")
    }
}
