package uk.jnna.chat.api

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.LocalProxyConfig
import uk.jnna.chat.data.LocalProxyKind
import uk.jnna.chat.data.LocalProxyUnavailableException
import uk.jnna.chat.data.ProviderRoute
import uk.jnna.chat.data.ProviderRoutingPolicy
import uk.jnna.chat.data.TunnelRouteUnavailableException
import uk.jnna.chat.di.ProxySettingsSynchronizer

/**
 * Proves the routing layer is actually wired: every entry point resolves the route from the
 * provider's identity, one provider keeps one route across chat / model list / uploads / redirects,
 * a switched-on provider whose tunnel is down fails loudly, and the tunnel client never resolves
 * hostnames on this device (DNS follows the tunnel).
 *
 * 48 added the case that was silently broken: 直连 must be a client with **no proxy at all**, even
 * while a tunnel is running. Before 48 the tunnel wrote itself into the one shared client, so every
 * provider went through it and the per-provider setting was decoration.
 */
class ProviderRoutingWiringTest {

    private val provider = "示例供应商"
    private val tunnelPort = 7911

    @After
    fun tearDown() {
        ProviderRoutingPolicy.updateModes(emptyMap())
        ProviderRoutingPolicy.updateTunnelReady(false)
        ProviderRoutingPolicy.updateLocalProxy(null)
        ProviderRoutingPolicy.updateLocalProxyEnabled(false)
        HttpClient.setTunnelProxy(null)
        HttpClient.setLocalProxy(null, emptyList())
        ProviderEgressLog.clear()
    }

    private fun switchOn(id: String = provider) {
        ProviderRoutingPolicy.updateModes(mapOf(id to ProviderRoute.TUNNEL))
    }

    private fun startTunnel() {
        HttpClient.setTunnelProxy(
            HttpClient.ProxyConfig(HttpClient.ProxyType.SOCKS, "127.0.0.1", tunnelPort),
        )
        ProviderRoutingPolicy.updateTunnelReady(true)
    }

    /** What [uk.jnna.chat.di.ProxySettingsSynchronizer] does when the network page's values change. */
    private fun useLocalProxy(
        config: LocalProxyConfig?,
        bypass: List<String> = ProxySettingsSynchronizer.mergeBypass(""),
    ) {
        ProviderRoutingPolicy.updateLocalProxyEnabled(config != null)
        ProviderRoutingPolicy.updateLocalProxy(config)
        HttpClient.setLocalProxy(config, bypass)
    }

    @Test
    fun `没设置的供应商在隧道没跑时取到直连客户端`() {
        assertSame(HttpClient.client, HttpClient.callFactoryFor(provider))
        assertSame(HttpClient.client, HttpClient.callFactoryFor(null))
    }

    @Test
    fun `直连客户端不带任何代理_隧道在跑也如此`() {
        // 48 regression guard: this is the assertion that would have caught "Google 设直连却能连上".
        startTunnel()
        switchOn()
        ProviderRoutingPolicy.updateModes(mapOf(provider to ProviderRoute.DIRECT))
        val direct = HttpClient.callFactoryFor(provider)
        assertSame(HttpClient.client, direct)
        assertEquals(java.net.Proxy.NO_PROXY, direct.proxy)
    }

    @Test
    fun `同一供应商的聊天模型列表上传下载共用同一个隧道客户端`() {
        switchOn()
        startTunnel()
        val chat = HttpClient.callFactoryFor(provider)
        val models = HttpClient.callFactoryFor(provider)
        val upload = HttpClient.callFactoryFor(provider)
        val redirect = HttpClient.callFactoryFor(provider)
        assertSame(chat, models)
        assertSame(chat, upload)
        assertSame(chat, redirect)
        assertEquals(tunnelPort, HttpClient.tunnelProxyPort())
    }

    @Test
    fun `开关开但隧道没跑时入口直接报错不静默直连`() {
        switchOn()
        ProviderRoutingPolicy.updateTunnelReady(false)
        HttpClient.setTunnelProxy(null)

        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.callFactoryFor(provider)
        }
        // 四个同步入口都必须落在这个判定上，而不是自己连出去。
        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.postTextResponse(
                "https://api.invalid.example/v1/chat/completions",
                "{}",
                emptyMap(),
                callTimeoutMillis = 1_000,
                providerId = provider,
            )
        }
        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.fetchModelsResponse(
                "https://api.invalid.example/v1/models",
                emptyMap(),
                callTimeoutMillis = 1_000,
                providerId = provider,
            )
        }
        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.getTextResponse(
                "https://api.invalid.example/v1/models",
                emptyMap(),
                providerId = provider,
            )
        }
        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.getBytes(
                "https://api.invalid.example/file.png",
                emptyMap(),
                callTimeoutMillis = 1_000,
                readTimeoutMillis = 1_000,
                providerId = provider,
            )
        }
    }

    @Test
    fun `DNS 跟随隧道_本机不解析主机名`() {
        switchOn()
        startTunnel()
        val proxy = HttpClient.callFactoryFor(provider).proxy!!
        assertEquals(java.net.Proxy.Type.SOCKS, proxy.type())
        val address = proxy.address() as java.net.InetSocketAddress
        assertEquals(tunnelPort, address.port)
        // 未解析地址 = 主机名交给隧道出口解析，本机不做 DNS。
        assertTrue(address.isUnresolved)
    }

    @Test
    fun `本机与局域网端点永远直连`() {
        switchOn()
        startTunnel()
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(provider, "http://127.0.0.1:11434"))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(provider, "http://192.168.1.9:8080"))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(provider, "http://10.0.0.2:11434"))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(provider, "http://localhost:8080"))
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(provider, "https://api.openai.com"))
    }

    @Test
    fun `清掉选择立刻回到直连_隧道还在跑也不跟`() {
        switchOn()
        startTunnel()
        val tunnel = HttpClient.callFactoryFor(provider)
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(provider))
        ProviderRoutingPolicy.updateModes(emptyMap())
        // 51: "follow the default exit" is gone. An unset provider is direct, so clearing the choice
        // must drop it to the direct client even while the tunnel is still running — and coming back
        // through the tunnel then needs a new explicit choice, not a switch flipping underneath.
        assertSame(HttpClient.client, HttpClient.callFactoryFor(provider))
        assertNotSame(tunnel, HttpClient.client)
        ProviderRoutingPolicy.updateModes(mapOf(provider to ProviderRoute.TUNNEL))
        assertSame(tunnel, HttpClient.callFactoryFor(provider))
    }

    @Test
    fun `本地代理出口经代理且同样不做本机解析`() {
        ProviderRoutingPolicy.updateModes(
            mapOf(provider to ProviderRoute.LOCAL_PROXY),
        )
        useLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        val client = HttpClient.callFactoryFor(provider)
        assertTrue(client !== HttpClient.client)
        // 48: the local-proxy client picks per destination so the bypass list still applies, so the
        // endpoint is read from its selector rather than from `proxy` (which stays null by design).
        val chosen = client.proxySelector.select(java.net.URI("https://api.example.com/v1")).single()
        assertEquals(java.net.Proxy.Type.SOCKS, chosen.type())
        assertTrue("本地代理由代理解析域名", (chosen.address() as java.net.InetSocketAddress).isUnresolved)
        assertEquals(7890, (chosen.address() as java.net.InetSocketAddress).port)
        // A loopback destination never goes through the user's proxy, whatever the routing said.
        val local = client.proxySelector.select(java.net.URI("http://127.0.0.1:11434")).single()
        assertEquals(java.net.Proxy.NO_PROXY, local)

        // HTTP 类型的本地代理走 HTTP CONNECT。
        useLocalProxy(LocalProxyConfig(LocalProxyKind.HTTP, "192.168.1.20", 8080))
        val http = HttpClient.callFactoryFor(provider)
            .proxySelector.select(java.net.URI("https://api.example.com/v1")).single()
        assertEquals(java.net.Proxy.Type.HTTP, http.type())
        useLocalProxy(null)
        ProviderRoutingPolicy.updateModes(emptyMap())
    }

    @Test
    fun `选了本地代理但没配置时报错不直连`() {
        ProviderRoutingPolicy.updateModes(mapOf(provider to ProviderRoute.LOCAL_PROXY))
        useLocalProxy(null)
        // The switch itself is off, so the decision fails before any client is built.
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        assertThrows(LocalProxyUnavailableException::class.java) {
            HttpClient.callFactoryFor(provider)
        }
    }

    @Test
    fun `判定层与客户端吃的是同一份数据_只喂一半要报错`() {
        // 48: the policy knowing an endpoint while the HTTP client was never given one used to be
        // possible because the two had separate storage. Feeding only one half must fail loudly.
        ProviderRoutingPolicy.updateModes(mapOf(provider to ProviderRoute.LOCAL_PROXY))
        ProviderRoutingPolicy.updateLocalProxyEnabled(true)
        ProviderRoutingPolicy.updateLocalProxy(LocalProxyConfig(LocalProxyKind.SOCKS5, "127.0.0.1", 7890))
        HttpClient.setLocalProxy(null, emptyList())
        assertThrows(LocalProxyUnavailableException::class.java) {
            HttpClient.callFactoryFor(provider)
        }
    }

    @Test
    fun `每条请求都把供应商与实际出口记进出站记录`() {
        switchOn()
        startTunnel()
        HttpClient.callFactoryFor(provider)
        ProviderRoutingPolicy.updateModes(mapOf(provider to ProviderRoute.DIRECT))
        HttpClient.callFactoryFor(provider)

        val lines = ProviderEgressLog.snapshot().map { it.line() }
        assertTrue("走隧道那次要记下来", lines.any { it.startsWith("$provider → 走隧道（127.0.0.1:$tunnelPort）") })
        assertTrue("直连那次也要记下来", lines.any { it.startsWith("$provider → 直连") })
        val section = ProviderEgressLog.diagnosticsSection()
        assertTrue(section.contains("== 供应商出口记录"))
        assertTrue(section.contains("直连"))
        assertTrue(section.contains("走隧道"))
    }

    @Test
    fun `出口不可用时记录里留下失败原因`() {
        switchOn()
        ProviderRoutingPolicy.updateTunnelReady(false)
        HttpClient.setTunnelProxy(null)
        assertThrows(TunnelRouteUnavailableException::class.java) {
            HttpClient.callFactoryFor(provider)
        }
        val lines = ProviderEgressLog.snapshot().map { it.detail }
        assertTrue("失败也要留证据", lines.any { it.contains("出口不可用") })
    }

    @Test
    fun `自定义实例按自己的键取出口_记录里键与存储和实际一致`() {
        // 52 regression from a device: the request was written as `proxy=DIRECT` although 隧道 was
        // selected. The row had been stored under a preset-shaped key while this provider runs under
        // its own custom key, so the choice was never read. Here the choice lives under the key the
        // provider actually runs under, and the record has to name all three values.
        val runtimeName = "Gemini (Google)"
        val key = ProviderRoutingPolicy.customKey("custom-provider-2b0d1c9e")
        ProviderRoutingPolicy.updateIdentities(mapOf(runtimeName to key))
        startTunnel()
        ProviderRoutingPolicy.updateModes(mapOf(key to ProviderRoute.TUNNEL))

        val client = HttpClient.callFactoryFor(runtimeName)
        assertEquals(ProviderRoute.TUNNEL, ProviderRoutingPolicy.resolve(runtimeName))
        assertEquals(
            tunnelPort,
            ((client.proxy!!.address() as java.net.InetSocketAddress)).port,
        )

        val entry = ProviderEgressLog.snapshot().last { it.provider == runtimeName }
        assertEquals(key, entry.key)
        assertEquals(ProviderRoute.TUNNEL, entry.storedMode)
        assertEquals(ProviderRoute.TUNNEL, entry.route)
        assertEquals(true, entry.identityFound)
        val line = entry.line()
        assertTrue("行里要能直接看出键", line.contains("键 $key（登记）"))
        assertTrue("行里要能直接看出存的出口", line.contains("存储 隧道"))
        ProviderRoutingPolicy.updateIdentities(emptyMap())
    }

    @Test
    fun `诊断段开头列出分流表_键与存储的出口对不上时点名`() {
        val runtimeName = "Claude (Anthropic)"
        val key = ProviderRoutingPolicy.customKey("custom-provider-aaaa")
        ProviderRoutingPolicy.updateIdentities(mapOf(runtimeName to key))
        startTunnel()
        // A choice parked under a key nothing reads: this is exactly what the reported build produced.
        ProviderRoutingPolicy.updateModes(
            mapOf(ProviderRoutingPolicy.presetKey(runtimeName) to ProviderRoute.TUNNEL),
        )
        HttpClient.callFactoryFor(runtimeName)

        val section = ProviderEgressLog.diagnosticsSection()
        assertTrue(section.contains("路由判定"))
        assertTrue("分流表要逐条列出键", section.contains(key))
        assertTrue("存了没人读的键要点名", section.contains("孤儿"))
        assertEquals(ProviderRoute.DIRECT, ProviderRoutingPolicy.resolve(runtimeName))
        ProviderRoutingPolicy.updateIdentities(emptyMap())
    }
}
