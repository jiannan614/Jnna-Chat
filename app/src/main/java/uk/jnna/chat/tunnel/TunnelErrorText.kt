package uk.jnna.chat.tunnel

/**
 * Turns the transport's raw English into a sentence a user can act on (决定 §四, 2026-12-11, 43).
 *
 * OkHttp and the embedded engine report failures the way a network engineer wants them
 * (`SOCKS server general failure`), and that string reached the user verbatim through the generic
 * error path. Each class below names the *next step*, because every one of them has a different
 * answer and "check your network" is the wrong answer for all but one.
 *
 * [classify] returns null for anything it does not recognise, so a message this table has never seen
 * keeps whatever wording it already had instead of being flattened into a vague one.
 */
object TunnelErrorText {

    private const val COPY_HINT = "可点「复制诊断信息」把脱敏日志一起发出。"

    fun classify(raw: String?): String? {
        val text = raw?.lowercase().orEmpty()
        if (text.isBlank()) return null
        return when {
            "general failure" in text || "socks server" in text ->
                "隧道连接失败：节点拨号不通（节点或本机出口拒绝建立连接）。请确认节点可用、确认该供应商的开关，或先把这家供应商改回直连。$COPY_HINT"
            "operation not permitted" in text || "permission denied" in text ->
                "隧道连接失败：系统不允许隧道建立对外连接。请把该供应商改回直连，或换一个节点。$COPY_HINT"
            "connection refused" in text ->
                "连接被拒绝：目标端口没有服务在监听，或节点出口拒绝该端口。请检查节点和供应商地址。$COPY_HINT"
            "timed out" in text || "timeout" in text ->
                "连接超时：节点长时间没有响应。请换一个节点，或先改回直连确认网络本身正常。$COPY_HINT"
            "unreachable" in text ->
                "网络不可达：当前网络到节点或目标主机没有通路。请切换网络后重试。$COPY_HINT"
            "unknownhost" in text || "unable to resolve" in text || "no address associated" in text ->
                "域名解析失败：地址解析不到结果。请检查供应商地址是否正确，或改用直连对比。$COPY_HINT"
            "certificate" in text || "x509" in text || "certificate_unknown" in text ->
                "证书校验失败：连接被中间设备改写，或节点证书已过期。请先改回直连，再检查网络环境。$COPY_HINT"
            "handshake" in text || "tls:" in text || "xtls" in text ->
                "TLS 握手失败：节点参数（SNI / REALITY / 传输方式）与节点实际配置不一致。请重新导入节点链接。$COPY_HINT"
            "authentication" in text || "proxy auth" in text ->
                "认证失败：代理或节点拒绝了凭据。请检查账号密码或节点是否已过期。$COPY_HINT"
            else -> null
        }
    }

    /** [classify] when it knows the message, otherwise the original text unchanged. */
    fun describe(raw: String?): String = classify(raw) ?: raw.orEmpty()
}
