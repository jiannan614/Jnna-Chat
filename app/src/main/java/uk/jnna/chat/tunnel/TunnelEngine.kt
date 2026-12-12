package uk.jnna.chat.tunnel

/**
 * T-E3/T-E4: the engine, reduced to what this app needs from it.
 *
 * The interface exists so that everything above it — port selection, proxy hand-off, failure
 * handling, UI state — is testable on the JVM. The real implementation is native code that no unit
 * test can load, and the moment that fact is allowed to leak upward the whole feature becomes
 * unverifiable.
 *
 * Implementations must be safe to call [stop] on when nothing is running, and must never throw from
 * [stop]: the caller uses it as the rollback step of a failed start.
 */
interface TunnelEngine {

    /** Starts the engine with a complete sing-box configuration. Throws on any failure. */
    fun start(config: String)

    /** Stops the engine and releases the local listener. Idempotent, never throws. */
    fun stop()

    /** True between a successful [start] and the next [stop]. */
    val isRunning: Boolean
}

/**
 * A failure the UI has to translate rather than print.
 *
 * The engine's own messages are English Go errors and only make sense to someone who knows the
 * core; the cases a user can actually hit — an unsupported device, a node that cannot be dialled —
 * get a string of their own.
 */
object TunnelFailure {
    /** The device has no arm64 build of the engine (the AAR ships arm64-v8a only). */
    const val UNSUPPORTED_ABI = "unsupported-abi"
}

/** Thrown by an engine that cannot run on this device at all. */
class TunnelUnavailableException(message: String) : IllegalStateException(message)

/** What the UI shows; deliberately small — the engine's own logs are not user-facing. */
sealed interface TunnelState {

    /** No node enabled; requests go out as the rest of the settings say. */
    data object Off : TunnelState

    data object Starting : TunnelState

    data class Running(val nodeKey: String, val nodeName: String, val port: Int) : TunnelState

    /**
     * The engine could not be started. [reason] is the message to show — never a stack trace, and
     * never "unknown error": a user who cannot tell what went wrong cannot fix it.
     */
    data class Failed(val reason: String) : TunnelState
}
