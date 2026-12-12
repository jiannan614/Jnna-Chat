package uk.jnna.chat.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/**
 * The three-way egress policy (43, §二/§三).
 *
 * The invariants are the ones a user will notice: a choice survives a rename, a provider with no
 * choice is direct, an unavailable egress fails loudly, and an endpoint on this device never leaves it.
 */
class ProviderRoutingModesTest {

    private val customId = "cp_1712abcd"
    private val customName = "My Gateway"
    private val presetName = "DeepSeek"

    @Before
    fun setUp() {
        ProviderRoutingPolicy.updateModes(emptyMap())
        ProviderRoutingPolicy.updateIdentities(
            mapOf(
                customName to ProviderRoutingPolicy.customKey(customId),
                presetName to ProviderRoutingPolicy.presetKey(presetName),
            ),
        )
        ProviderRoutingPolicy.updateTunnelReady(false)
        ProviderRoutingPolicy.updateLocalProxy(null)
        ProviderRoutingPolicy.updateLocalProxyEnabled(false)
    }

    @After
    fun tearDown() {
        ProviderRoutingPolicy.updateModes(emptyMap())
        ProviderRoutingPolicy.updateIdentities(emptyMap())
        ProviderRoutingPolicy.updateTunnelReady(false)
        ProviderRoutingPolicy.updateLocalProxy(null)
        ProviderRoutingPolicy.updateLocalProxyEnabled(false)
    }

    @Test
    fun `nothing stored means direct`() {
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(customName))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(presetName))
    }

    @Test
    fun `nothing stored follows the tunnel while it runs`() {
        // 48: the default for untouched providers is the default exit, not a hard-coded 直连 —
        // otherwise turning the tunnel on would stop protecting a user who never chose per provider.
        ProviderRoutingPolicy.updateTunnelReady(true)
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(customName))
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(presetName))
    }

    @Test
    fun `an explicit direct choice stays direct even while the tunnel runs`() {
        // The 48 regression: this used to return TUNNEL because the tunnel had installed itself into
        // the shared client, so a provider set to 直连 still reached Google through the tunnel.
        ProviderRoutingPolicy.updateTunnelReady(true)
        ProviderRoutingPolicy.updateModes(
            mapOf(
                ProviderRoutingPolicy.customKey(customId) to ProviderRoute.DIRECT,
                ProviderRoutingPolicy.presetKey(presetName) to ProviderRoute.DIRECT,
            ),
        )
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(customName))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(presetName))
        assertEquals(
            "explicit 直连 must be reported as the user's own choice",
            true,
            ProviderRoutingPolicy.explain(customName).explicit,
        )
    }

    @Test
    fun `an explicit choice wins over the default in the other direction too`() {
        // Nothing running: the default is direct, and a provider told to use the tunnel still fails
        // loudly rather than being downgraded to the default.
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.TUNNEL),
        )
        assertThrows(TunnelRouteUnavailableException::class.java) {
            ProviderRoutingPolicy.resolve(customName)
        }
    }

    @Test
    fun `a custom provider's choice follows its stable id across a rename`() {
        val key = ProviderRoutingPolicy.customKey(customId)
        ProviderRoutingPolicy.updateModes(mapOf(key to ProviderRoute.TUNNEL))
        ProviderRoutingPolicy.updateTunnelReady(true)
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(customName))

        // The user renames it: the name→key map changes, the key does not.
        ProviderRoutingPolicy.updateIdentities(
            mapOf("Renamed Gateway" to ProviderRoutingPolicy.customKey(customId)),
        )
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve("Renamed Gateway"))
    }

    @Test
    fun `changing the endpoint keeps the choice`() {
        val key = ProviderRoutingPolicy.customKey(customId)
        ProviderRoutingPolicy.updateModes(mapOf(key to ProviderRoute.LOCAL_PROXY))
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        ProviderRoutingPolicy.updateLocalProxy(
            LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890),
        )
        assertEquals(ProviderRoute.LOCAL_PROXY, ProviderRoutingPolicy.resolve(customName, "https://relay.example.com/v1"))
        assertEquals(ProviderRoute.LOCAL_PROXY, ProviderRoutingPolicy.resolve(customName, "https://other.example.net/v1"))
    }

    @Test
    fun `tunnel selected but not running raises instead of going direct`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.TUNNEL),
        )
        assertThrows(TunnelRouteUnavailableException::class.java) {
            ProviderRoutingPolicy.resolve(customName)
        }
    }

    @Test
    fun `local proxy selected without an endpoint raises`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.LOCAL_PROXY),
        )
        assertThrows(LocalProxyUnavailableException::class.java) {
            ProviderRoutingPolicy.resolve(customName)
        }
    }

    @Test
    fun `local proxy selected with an endpoint resolves to it`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.LOCAL_PROXY),
        )
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.HTTP, "192.168.1.20", 8080))
        assertEquals(ProviderRoute.LOCAL_PROXY, ProviderRoutingPolicy.resolve(customName))
    }

    @Test
    fun `local proxy selected while its switch is off raises`() {
        // 48: the switch is part of the answer. An endpoint with the switch off must not silently
        // carry traffic — that is how a "turned off" proxy keeps working and nobody notices.
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.LOCAL_PROXY),
        )
        ProviderRoutingPolicy.updateLocalProxyEnabled(false)
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        assertThrows(LocalProxyUnavailableException::class.java) {
            ProviderRoutingPolicy.resolve(customName)
        }
    }

    @Test
    fun `an endpoint on this device or the LAN never leaves it`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(
                ProviderRoutingPolicy.customKey(customId) to ProviderRoute.TUNNEL,
                ProviderRoutingPolicy.presetKey(presetName) to ProviderRoute.LOCAL_PROXY,
            ),
        )
        ProviderRoutingPolicy.updateTunnelReady(true)
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        listOf(
            "http://127.0.0.1:11434",
            "http://localhost:8080",
            "http://192.168.1.9:8080",
            "http://10.0.0.2:11434",
            "http://172.20.0.5:1234",
        ).forEach { url ->
            assertEquals(url, ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(customName, url))
            assertEquals(url, ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(presetName, url))
        }
    }

    @Test
    fun `deleting a provider makes its choice unreachable`() {
        val key = ProviderRoutingPolicy.customKey(customId)
        val retained = RoutingModeCodec.retainCustom(
            mapOf(key to ProviderRoute.TUNNEL),
            existingIds = emptySet(),
        )
        ProviderRoutingPolicy.updateModes(retained)
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(customName))
    }
}
