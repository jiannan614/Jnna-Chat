package uk.jnna.chat.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
    fun `nothing stored stays direct even while the tunnel runs and the proxy is on`() {
        // 51: the "follow the default exit" rule is gone. Turning the tunnel on used to reroute every
        // provider nobody had chosen for, which made one untouched provider leave three different ways
        // depending on two switches two screens away. Only a provider's own choice moves it now.
        ProviderRoutingPolicy.updateTunnelReady(true)
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(customName))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(presetName))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.modeOf(customName))
        val decision = ProviderRoutingPolicy.explain(customName)
        assertEquals(ProviderRoute.DIRECT, decision.route)
        assertEquals(false, decision.explicit)
        assertEquals("未单独设置，默认直连", decision.detail)
    }

    @Test
    fun `a preset-created provider is routed by its custom key, not by a preset row`() {
        // 52 regression, the one reported from a device: 隧道 was selected, the Gemini request left
        // 直连. The page stored `preset:Gemini (Google)` (one row per preset) while the provider that
        // was created from that preset sends under `custom:custom-provider-<uuid>`. Both halves are
        // asserted here so the pair can never drift apart again.
        val stableId = "custom-provider-2b0d1c9e-8f4a-4c1b-9a3d-5e6f7a8b9c0d"
        val runtimeName = "Gemini (Google)"
        ProviderRoutingPolicy.updateIdentities(
            mapOf(runtimeName to ProviderRoutingPolicy.customKey(stableId)),
        )
        ProviderRoutingPolicy.updateTunnelReady(true)

        // The preset-shaped key is a key nothing reads: it must not move the request.
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.presetKey(runtimeName) to ProviderRoute.TUNNEL),
        )
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(runtimeName))
        assertEquals(
            listOf(ProviderRoutingPolicy.presetKey(runtimeName)),
            ProviderRoutingPolicy.orphanModeKeys().toList(),
        )

        // The key the provider actually runs under is the one that carries the choice.
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(stableId) to ProviderRoute.TUNNEL),
        )
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(runtimeName))
        assertEquals(emptySet<String>(), ProviderRoutingPolicy.orphanModeKeys())
        val decision = ProviderRoutingPolicy.explain(runtimeName)
        assertEquals(ProviderRoutingPolicy.customKey(stableId), decision.key)
        assertEquals(ProviderRoute.TUNNEL, decision.storedMode)
        assertEquals(ProviderRoute.TUNNEL, decision.route)
        assertEquals(true, decision.identityFound)
        assertEquals(true, decision.explicit)
    }

    @Test
    fun `an unregistered name says so instead of pretending a choice was read`() {
        // The export has to be able to show "this request never had a key", which is what a rename or
        // a provider created while the identity map was stale looks like.
        val decision = ProviderRoutingPolicy.explain("Some Provider nobody registered")
        assertEquals("Some Provider nobody registered", decision.key)
        assertEquals(null, decision.storedMode)
        assertEquals(false, decision.identityFound)
        assertEquals(ProviderRoute.DIRECT, decision.route)
        assertTrue(decision.detail.contains("未登记"))
    }

    @Test
    fun `the routing table is the identity map, so a row always has a key a request can hit`() {
        ProviderRoutingPolicy.updateIdentities(
            mapOf(
                customName to ProviderRoutingPolicy.customKey(customId),
                presetName to ProviderRoutingPolicy.customKey("custom-provider-x"),
            ),
        )
        val entries = ProviderRoutingPolicy.identityEntries()
        assertEquals(
            mapOf(
                customName to ProviderRoutingPolicy.customKey(customId),
                presetName to ProviderRoutingPolicy.customKey("custom-provider-x"),
            ),
            entries,
        )
        entries.forEach { (name, key) ->
            assertEquals("a row's key must be the key its own requests read", key, ProviderRoutingPolicy.keyOf(name))
        }
    }

    @Test
    fun `blockOf says why a chosen exit cannot be used and never throws`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.TUNNEL),
        )
        assertEquals(EgressBlock.TUNNEL_NOT_RUNNING, ProviderRoutingPolicy.blockOf(customName))
        ProviderRoutingPolicy.updateTunnelReady(true)
        assertEquals(EgressBlock.NONE, ProviderRoutingPolicy.blockOf(customName))

        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.LOCAL_PROXY),
        )
        assertEquals(EgressBlock.LOCAL_PROXY_OFF, ProviderRoutingPolicy.blockOf(customName))
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        assertEquals(EgressBlock.LOCAL_PROXY_INCOMPLETE, ProviderRoutingPolicy.blockOf(customName))
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        assertEquals(EgressBlock.NONE, ProviderRoutingPolicy.blockOf(customName))

        // A local endpoint is never blocked, whatever the choice says: it cannot leave the device.
        ProviderRoutingPolicy.updateTunnelReady(false)
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.customKey(customId) to ProviderRoute.TUNNEL),
        )
        assertEquals(
            EgressBlock.NONE,
            ProviderRoutingPolicy.blockOf(customName, "http://127.0.0.1:11434"),
        )
        // A provider nobody chose is never blocked either — it is direct.
        ProviderRoutingPolicy.updateModes(emptyMap())
        assertEquals(EgressBlock.NONE, ProviderRoutingPolicy.blockOf(customName))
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
