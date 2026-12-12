package uk.jnna.chat.tunnel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 46: the engine's upgrade to sing-box 1.14 is a source fact, so it is pinned here.
 *
 * Two regressions are worth catching without a device: quietly falling back to the 1.12 service API
 * (which no longer exists in the AAR, so it would fail at runtime, not at compile time, only if the
 * AAR were ever reverted without the code), and a NOTICE that still advertises the old tag or the old
 * artefact hash — a licence record that does not match the binary is worse than no record.
 */
class LibboxEngineUpgradeContractTest {

    private fun engineSource(): String =
        sourceFile("app/src/main/java/uk/jnna/chat/tunnel/LibboxTunnelEngine.kt").readText()

    /** The file without its comments: the KDoc explains 1.12 by name, and that is allowed. */
    private fun engineCode(): String = engineSource().lineSequence()
        .filterNot { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")
        }
        .joinToString("\n")

    @Test
    fun `the engine drives the 1_14 command server and reads logs from the client`() {
        val engine = engineCode()
        assertTrue(engine.contains("Libbox.newCommandServer("))
        assertTrue(engine.contains("Libbox.newCommandClient("))
        assertTrue(engine.contains("startOrReloadService("))
        assertTrue(engine.contains("closeService()"))
        // The port has to be reserved: with a zero port the core listens on a unix socket and chowns
        // it to an unset uid, which fails on Android.
        assertTrue(engine.contains("setCommandServerListenPort("))
        assertTrue(engine.contains("setCommandServerSecret("))
        // The 1.12 entry points are gone from 1.14; nothing may call them again.
        assertFalse(engine.contains("BoxService"))
        assertFalse(engine.contains("newService("))
        assertFalse(engine.contains("writeLog("))
    }

    @Test
    fun `every 1_14 platform addition is answered explicitly`() {
        val engine = engineCode()
        listOf(
            "override fun cancelNotification(",
            "override fun checkPlatformShell(",
            "override fun closeNeighborMonitor(",
            "override fun createBridge(",
            "override fun lookupSFTPServer(",
            "override fun lookupUser(",
            "override fun openShellSession(",
            "override fun readSystemSSHHostKey(",
            "override fun registerMyInterface(",
            "override fun startNeighborMonitor(",
            "override fun tailscaleHostname(",
            "override fun underAppStore(",
            "override fun usePlatformBridge(",
            "override fun usePlatformShell(",
            "override fun findConnectionOwner(",
        ).forEach { signature ->
            assertTrue("platform method not implemented: $signature", engine.contains(signature))
        }
        // The three switches that decide the no-VPN behaviour are still where 44 left them.
        assertTrue(engine.contains("override fun usePlatformAutoDetectInterfaceControl(): Boolean = true"))
        assertTrue(engine.contains("override fun autoDetectInterfaceControl(fd: Int) = Unit"))
        assertTrue(engine.contains("registerDefaultNetworkCallback"))
    }

    @Test
    fun `the build recipe and the licence record point at the shipped artefact`() {
        val script = sourceFile("scripts/build-libbox.ps1").readText()
        assertTrue(script.contains("[string]\$LockedTag = 'v1.14.9'"))
        listOf(
            "\$Target = 'android/arm64'",
            "-target=\$Target",
            "-androidapi=24",
            "with_utls,with_grpc,with_clash_api",
        ).forEach { flag -> assertTrue("build recipe lost $flag", script.contains(flag)) }

        val notice = sourceFile("NOTICE.md").readText()
        assertTrue(notice.contains("v1.14.9"))
        assertTrue(notice.contains("h1:q/CkUtdghc6I6zhb4NGQJXKgh/xxFS4iYZkCjvinzsI="))
        assertTrue(notice.contains("3321E3695E9A06BC158E367BC52FD0977452ED6F0C3B930CA7428A45ADA33739"))
        assertTrue("NOTICE should record the previous build once, as history", notice.contains("03CF8DC3CA43EC75FA34C58D504A51B723AAAC5F4BD1060DE2353BC39136319C"))
        assertTrue(notice.contains("1.6（2026-12-11）升到 v1.14.9"))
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
