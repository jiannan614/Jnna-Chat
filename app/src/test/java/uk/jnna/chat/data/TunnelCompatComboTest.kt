package uk.jnna.chat.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 45: the six-combination matrix.
 *
 * Two things have to hold for the device test to mean anything: the matrix must really be the full
 * cross product (six rows, six distinct configs), and each row must change the config in the way its
 * label claims — otherwise six taps produce six identical failures and a wrong conclusion.
 */
class TunnelCompatComboTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun node() = TunnelNode(
        type = TunnelType.VLESS,
        name = "R",
        host = "example.invalid",
        port = 443,
        credential = "uuid",
        security = "reality",
        sni = "cdn.example.invalid",
        transport = "tcp",
        flow = "xtls-rprx-vision",
        publicKey = "PBK",
        shortId = "ab12",
        raw = "vless://uuid@example.invalid:443",
    )

    private fun proxy(config: String): JsonObject =
        Json.parseToJsonElement(config).jsonObject["outbounds"]!!.jsonArray[0].jsonObject

    @Test
    fun `the matrix is the full cross product of three prints and two encodings`() {
        val matrix = TunnelCompatCombo.matrix()
        assertEquals(6, matrix.size)
        assertEquals(6, matrix.map { it.id }.distinct().size)
        assertEquals(
            setOf("chrome", "firefox", "random"),
            matrix.map { it.fingerprint.value }.toSet(),
        )
        assertEquals(2, matrix.map { it.packet }.toSet().size)
        assertEquals(matrix.size, TunnelCompatCombo.matrix().count { TunnelCompatCombo.byId(it.id) == it })
    }

    @Test
    fun `each fingerprint really changes the utls block`() {
        val prints = TunnelCompatCombo.matrix().map { combo ->
            val tls = proxy(TunnelConfigBuilder.build(node(), 1080, compat = combo))["tls"]!!.jsonObject
            val utls = tls["utls"]!!.jsonObject
            assertEquals("true", utls["enabled"]!!.jsonPrimitive.content)
            utls["fingerprint"]!!.jsonPrimitive.content
        }.toSet()
        assertEquals(setOf("chrome", "firefox", "random"), prints)
    }

    @Test
    fun `the off row leaves packet encoding out entirely`() {
        val withXudp = proxy(
            TunnelConfigBuilder.build(
                node(),
                1080,
                compat = TunnelCompatCombo(UtlsFingerprint.CHROME, PacketMode.XUDP),
            ),
        )
        assertEquals("xudp", withXudp["packet_encoding"]!!.jsonPrimitive.content)
        val without = proxy(
            TunnelConfigBuilder.build(
                node(),
                1080,
                compat = TunnelCompatCombo(UtlsFingerprint.CHROME, PacketMode.OFF),
            ),
        )
        assertFalse("packet_encoding must be absent", without.containsKey("packet_encoding"))
    }

    @Test
    fun `no override keeps the node parameters exactly as before`() {
        val p = proxy(TunnelConfigBuilder.build(node(), 1080))
        assertEquals("xudp", p["packet_encoding"]!!.jsonPrimitive.content)
        // The node carries no `fp`, so the REALITY fallback applies — unchanged from 44.
        assertEquals(
            "chrome",
            p["tls"]!!.jsonObject["utls"]!!.jsonObject["fingerprint"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `an explicit fingerprint in the link is overridden by the chosen combination`() {
        val withFirefoxLink = node().copy(uTLSFingerprint = "firefox")
        val chrome = proxy(
            TunnelConfigBuilder.build(
                withFirefoxLink,
                1080,
                compat = TunnelCompatCombo(UtlsFingerprint.CHROME, PacketMode.XUDP),
            ),
        )
        assertEquals(
            "chrome",
            chrome["tls"]!!.jsonObject["utls"]!!.jsonObject["fingerprint"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `six failures are diagnosed as a library level problem, not a setting`() {
        val allFailed = TunnelCompatCombo.matrix().associate { it.id to false }
        assertTrue(TunnelCompatDiagnosis.allCombinationsFailed(allFailed))
        assertFalse(TunnelCompatDiagnosis.someCombinationWorked(allFailed))
        val verdict = TunnelCompatDiagnosis.verdict(allFailed)
        assertTrue(verdict.contains("X25519MLKEM768"))
        assertTrue(verdict.contains("4520"))
    }

    @Test
    fun `one success stops the verdict from blaming the engine`() {
        val mixed = TunnelCompatCombo.matrix().associate { it.id to (it.fingerprint == UtlsFingerprint.FIREFOX) }
        assertTrue(TunnelCompatDiagnosis.someCombinationWorked(mixed))
        assertFalse(TunnelCompatDiagnosis.allCombinationsFailed(mixed))
        assertTrue(TunnelCompatDiagnosis.verdict(mixed).contains("通过"))
    }

    @Test
    fun `an unfinished run does not claim a conclusion`() {
        assertFalse(TunnelCompatDiagnosis.allCombinationsFailed(mapOf("chrome/xudp" to false)))
        assertEquals("", TunnelCompatDiagnosis.verdict(emptyMap()))
    }

    @Test
    fun `domains the user marked direct become direct rules in the tunnel config`() {
        val config = TunnelConfigBuilder.build(node(), 1080, directDomains = listOf("nas.local", "*.corp.example.com"))
        val rules = Json.parseToJsonElement(config).jsonObject["route"]!!.jsonObject["rules"]!!.jsonArray
        val directSuffixes = rules.mapNotNull { rule ->
            val obj = rule.jsonObject
            if (obj["outbound"]?.jsonPrimitive?.content != TunnelConfigBuilder.DIRECT_TAG) return@mapNotNull null
            obj["domain_suffix"]?.jsonArray?.map { it.jsonPrimitive.content }
        }.flatten()
        assertTrue(directSuffixes.contains(".local"))
        assertTrue(directSuffixes.contains("nas.local"))
        assertTrue(directSuffixes.contains("corp.example.com"))
    }

    @Test
    fun `an id that is not in the matrix resolves to no override`() {
        assertNull(TunnelCompatCombo.byId(null))
        assertNull(TunnelCompatCombo.byId("netscape/xudp"))
    }
}
