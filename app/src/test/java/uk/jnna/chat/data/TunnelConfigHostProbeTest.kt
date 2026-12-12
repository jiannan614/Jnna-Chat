package uk.jnna.chat.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Host-side probe hook (43, §一.4).
 *
 * `TunnelConfigBuilder` is the only thing that decides what the engine is told, and a JVM test cannot
 * start the engine — it is an arm64 `.so`. So the way to run the *real* generated config through the
 * *real* engine is to let this test write it out and then start a desktop build of the same tag:
 *
 * ```
 * gradlew :app:testFdroidDebugUnitTest --tests "*TunnelConfigHostProbeTest*"
 * sing-box run -c app/build/tunnel-probe/client.json
 * curl --socks5-hostname 127.0.0.1:18389 https://api.deepseek.com
 * ```
 *
 * The file lands in the module's build directory (never in the source tree) and the config carries a
 * throwaway local Shadowsocks node, so nothing identifying is written.
 */
class TunnelConfigHostProbeTest {

    @Test
    fun `emit the generated config for a host-side engine probe`() {
        val node = TunnelNode(
            type = TunnelType.SHADOWSOCKS,
            name = "host-probe",
            host = "127.0.0.1",
            port = 18388,
            credential = "probe-password",
            method = "aes-256-gcm",
            raw = "ss://probe",
        )
        val config = TunnelConfigBuilder.build(node, listenPort = 18389)
        val target = File("build/tunnel-probe/client.json")
        target.parentFile?.mkdirs()
        target.writeText(config)
        assertTrue(target.isFile)
        assertTrue(config.contains("\"listen_port\":18389"))
        // The regression the probe exists to catch: an engine that binds its own outbound sockets.
        assertTrue(!config.contains("auto_detect_interface"))
    }
}
