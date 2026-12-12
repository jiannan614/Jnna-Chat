package uk.jnna.chat.tunnel

import android.content.Context
import uk.jnna.chat.api.HttpClient

/**
 * T-E4: the one engine controller per process.
 *
 * A singleton rather than a DI entry because the engine must outlive the settings page — a user who
 * enables a node and then leaves the page is still using the tunnel.
 *
 * 48: the two hand-off hooks are gone. They existed because the tunnel and the manual proxy fought
 * over `HttpClient`'s single proxy configuration; routing is now decided per provider, so there is
 * nothing to hand over and nothing to suspend.
 */
object TunnelEngineProvider {

    @Volatile
    private var instance: TunnelEngineController? = null

    fun get(context: Context): TunnelEngineController =
        instance ?: synchronized(this) {
            instance ?: TunnelEngineController(
                engineFactory = { LibboxTunnelEngine(context.applicationContext) },
                // 47: the crash/stage evidence lives on disk, so the export reads it at copy time
                // rather than caching text that the next start would make stale.
                crashEvidence = {
                    TunnelCrashEvidence.section(context.applicationContext.filesDir)
                },
            ).also { instance = it }
        }

    /** Only for tests: forgets the process-wide controller and its endpoint. */
    internal fun resetForTest() {
        instance = null
        HttpClient.setTunnelProxy(null)
    }
}
