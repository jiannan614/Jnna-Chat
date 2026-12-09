package uk.jnna.chat.tunnel

import android.content.Context
import uk.jnna.chat.api.HttpClient

/**
 * Tthe one engine controller per process.
 *
 * A singleton rather than a DI entry because the engine must outlive the settings page — a user who
 * enables a node and then leaves the page is still using the tunnel — and because the manual proxy
 * synchroniser has to be able to ask "is a tunnel holding the proxy slot" without a reference to
 * the controller. Both hooks are wired once at process start by `AppContainer`.
 */
object TunnelEngineProvider {

    /** Called when the tunnel lets go of the proxy slot, so the manual settings can take it back. */
    @Volatile
    var restoreProxyHook: () -> Unit = { HttpClient.setProxy(null) }

    /** True while the tunnel owns the proxy slot; the manual proxy must not overwrite it. */
    @Volatile
    var isSuspendedHook: () -> Boolean = { false }

    @Volatile
    private var instance: TunnelEngineController? = null

    fun get(context: Context): TunnelEngineController =
        instance ?: synchronized(this) {
            instance ?: TunnelEngineController(
                engineFactory = { LibboxTunnelEngine(context.applicationContext) },
                restoreProxy = { restoreProxyHook() },
            ).also { instance = it }
        }
}
