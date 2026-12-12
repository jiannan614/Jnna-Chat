package uk.jnna.chat.data

import android.content.Context

/**
 * 45: the six combinations one device can try without a second build.
 *
 * The REALITY handshake has three knobs that decide whether a server accepts us — which ClientHello
 * the uTLS stack imitates, and whether VLESS negotiates the newer packet encoding — and until this
 * class existed, testing them meant three rebuilds and three installs per device. Six combinations in
 * one build turn "reality verification failed" into a single table the user can fill in while the
 * phone is still in their hand.
 *
 * The matrix is deliberately the full cross product rather than a guess list: if all six fail
 * identically the cause is *below* the configuration (see [TunnelCompatDiagnosis]), and if exactly one
 * succeeds the user keeps that combination for every later start.
 */
enum class UtlsFingerprint(val value: String, val label: String) {
    CHROME("chrome", "chrome"),
    FIREFOX("firefox", "firefox"),
    RANDOM("random", "random"),
}

/** `xudp` is what a VLESS URI from a panel usually expects; "off" leaves the field out entirely. */
enum class PacketMode(val value: String, val label: String) {
    XUDP("xudp", "xudp"),
    OFF("", "off"),
}

data class TunnelCompatCombo(
    val fingerprint: UtlsFingerprint,
    val packet: PacketMode,
) {
    /** Stable key for persisted state and for the diagnostics table. */
    val id: String get() = "${fingerprint.value}/${packet.value.ifEmpty { "none" }}"

    /** What the diagnostics table prints; the words a user can match against a log line. */
    val display: String get() = "fp=${fingerprint.label} pe=${packet.label}"

    companion object {
        /** All six, in the order the page shows them. */
        fun matrix(): List<TunnelCompatCombo> = buildList {
            for (fingerprint in UtlsFingerprint.entries) {
                for (packet in PacketMode.entries) {
                    add(TunnelCompatCombo(fingerprint, packet))
                }
            }
        }

        /** What a node without an explicit choice gets: the ecosystem default. */
        val Default = TunnelCompatCombo(UtlsFingerprint.CHROME, PacketMode.XUDP)

        fun byId(id: String?): TunnelCompatCombo? =
            id?.let { wanted -> matrix().firstOrNull { it.id == wanted } }
    }
}

/**
 * Persists the combination that actually worked, so a fix found by tapping six buttons survives a
 * restart. Unset means "use the node's own parameters" — a user who never opens the diagnostic keeps
 * exactly the behaviour of 44.
 */
class TunnelCompatStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jnna-tunnel-compat", Context.MODE_PRIVATE)

    /** null = no override: the builder uses the node's `fp` / default encoding. */
    fun selected(): TunnelCompatCombo? =
        TunnelCompatCombo.byId(prefs.getString(KEY_SELECTED, null))

    fun select(combo: TunnelCompatCombo?) {
        prefs.edit().apply {
            if (combo == null) remove(KEY_SELECTED) else putString(KEY_SELECTED, combo.id)
        }.apply()
    }

    private companion object {
        const val KEY_SELECTED = "selected-combo"
    }
}

/**
 * Turns six identical failures into a sentence that names the cause (45).
 *
 * The wording is fixed by the engine version this build ships: sing-box 1.12.9 removes
 * `X25519MLKEM768` from both the supported-curves extension and the key-share extension before it
 * sends the ClientHello (`common/tls/reality_client.go`, lines 118–129 in the v1.12.9 tree). Xray-core
 * servers from v26.9.8 up reject any ClientHello without that post-quantum share, so the client sees
 * `reality verification failed` even with a byte-perfect public key and short id. The filter was only
 * removed upstream in 1.14.5 (SagerNet/sing-box#4520), which is an engine upgrade, not a setting.
 */
object TunnelCompatDiagnosis {

    /** True only when every combination was tried and none of them reached the probe target. */
    fun allCombinationsFailed(results: Map<String, Boolean>): Boolean =
        results.size == TunnelCompatCombo.matrix().size && results.values.none { it }

    /** True when at least one combination worked, i.e. the fix is a setting we can keep. */
    fun someCombinationWorked(results: Map<String, Boolean>): Boolean = results.values.any { it }

    fun verdict(results: Map<String, Boolean>): String = when {
        results.isEmpty() -> ""
        someCombinationWorked(results) ->
            "有一种组合通过了，把它设为当前组合即可正常使用。"
        allCombinationsFailed(results) ->
            "六种组合全部失败：问题不在指纹或数据包编码。这是内置引擎（sing-box 1.12.9）与服务器侧新握手的兼容问题 — " +
                "引擎会删掉 X25519MLKEM768 密钥共享，而 Xray v26.9.8 起的服务器要求它（SagerNet/sing-box#4520，1.14.5 才移除该过滤）。" +
                "解决方向：升级引擎，或该节点改用 Xray 内核的客户端。"
        else -> "还有组合没试完，继续点其余组合。"
    }
}
