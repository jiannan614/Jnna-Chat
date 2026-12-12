package uk.jnna.chat.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 46: the layout of 网络与代理, asserted instead of eyeballed.
 *
 * The page was regrouped into three titled sections with air between them, the compatibility
 * self-test moved out of the page and behind the diagnostics sheet, and the node list stopped
 * showing endpoints. Each of those is a claim about the source, so each is a test.
 */
class SettingsNetworkProxyPageLayoutContractTest {

    private val pageFiles = listOf(
        "SettingsNetworkProxyPage.kt",
        "SettingsNetworkProxySections.kt",
        "SettingsNetworkProxyTunnelSection.kt",
        "SettingsNetworkProxyRows.kt",
        "SettingsProviderRoutingSection.kt",
        "SettingsFade.kt",
    )

    private fun source(name: String): String =
        sourceFile("app/src/main/java/uk/jnna/chat/ui/settings/$name").readText().replace("\r\n", "\n")

    private fun pageSources(): String = pageFiles.joinToString("\n") { source(it) }

    private fun stringResources(locale: String): Map<String, String> {
        val text = sourceFile("app/src/main/res/values$locale/strings.xml").readText()
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `the page has three titled sections in one scroll, in order`() {
        // 51: proxy parameters, the tunnel and the per-provider choice are one screen. Two screens
        // meant a user filled the address on one page and found out it did not work on another.
        val page = source("SettingsNetworkProxyPage.kt")
        val order = listOf(
            "R.string.proxy_section_title",
            "R.string.tunnel_engine_title",
            "R.string.provider_routing_title",
        ).map { key ->
            val index = page.indexOf(key)
            assertTrue("page lost $key", index >= 0)
            index
        }
        assertEquals("sections are out of order", order.sorted(), order)
        assertTrue(page.split("SectionGap()").size >= 4)
        assertTrue(page.split("SectionHeader(").size >= 4)
        // The bypass switches are a sub-block of the local proxy, not a section of their own: a third
        // top-level section for "what does not go through the proxy" was what made the page long.
        assertTrue("bypass switches render before the tunnel section", page.indexOf("BypassSection(") < order[1])
        assertFalse(page.contains("R.string.bypass_section_title"))
        // The provider choice renders here, after the last header, and nothing opens a second page.
        assertTrue(page.indexOf("ProviderRoutingSection(") > order.last())
        assertFalse(page.contains("ProviderEntryRow("))
        assertFalse("no navigation to a second routing screen", page.contains("showRouting"))
        assertFalse(
            "the old second page is gone",
            File("app/src/main/java/uk/jnna/chat/ui/settings/SettingsProviderRoutingPage.kt").exists(),
        )
    }

    @Test
    fun `the page borrows the settings pages density instead of inventing its own`() {
        val page = source("SettingsNetworkProxyPage.kt")
        val sections = source("SettingsNetworkProxySections.kt")
        // The lazy scaffold is what the other settings pages use; a page-level verticalScroll would
        // make a long node list janky and would not match their inset behaviour.
        assertTrue(page.contains("CollapsingSettingsLazyScaffold("))
        assertFalse(page.contains("verticalScroll("))
        // 24dp is SettingsScreen's own group corner radius; the per-row card must not pick another.
        assertTrue(sections.contains("RoundedCornerShape(24.dp)"))
        assertTrue(sections.contains("SettingsGroup("))
        // Section titles sit one type step above the group titles they open.
        assertTrue(sections.contains("MaterialTheme.typography.titleLarge"))
    }

    @Test
    fun `the node list is lazy and each row is only a name and a protocol`() {
        val page = source("SettingsNetworkProxyPage.kt")
        val tunnel = source("SettingsNetworkProxyTunnelSection.kt")
        assertTrue(page.contains("items(nodes, key = { it.dedupeKey })"))

        val cardStart = tunnel.indexOf("internal fun TunnelNodeCard(")
        assertTrue(cardStart >= 0)
        val card = tunnel.substring(cardStart, tunnel.indexOf("internal fun TunnelEmptyCard("))
        assertTrue(card.contains("Text(node.name)"))
        assertTrue(card.contains("node.type.name"))
        // The endpoint lives behind the expansion, never in the collapsed row.
        val detailIndex = card.indexOf("TunnelNodeDetails(node = node)")
        val visibleIndex = card.indexOf("SettingsFade(visible = expanded)")
        assertTrue(visibleIndex in 0 until detailIndex)
        assertFalse("collapsed row leaks the address", card.substring(0, visibleIndex).contains("node.server"))
    }

    @Test
    fun `every reveal on the page goes through the one fade`() {
        // 53: the page had three reveal behaviours — a hard switch for the compliance note, another
        // for the credentials, and AnimatedVisibility's default expand+fade for a node — while the
        // provider and model pages faded. One settings surface, one reveal.
        val fade = source("SettingsFade.kt")
        assertTrue("the shared fade decides by the motion policy", fade.contains("LocalAgoraMotionPolicy"))
        assertTrue(
            "height may only travel when motion is allowed",
            fade.contains("if (allowSpatialTransitions) expandVertically() + fadeIn() else fadeIn()"),
        )
        assertTrue(fade.contains("shrinkVertically() + fadeOut() else fadeOut()"))
        listOf("tween(", "spring(").forEach { spec ->
            assertFalse("the fade invents its own $spec", fade.contains(spec))
        }
        val note = source("SettingsNetworkProxySections.kt").substringAfter("internal fun DisclaimerBlock(")
            .substringBefore("internal fun LocalProxySection(")
        assertTrue("the note reveals through the shared fade", note.contains("SettingsFade(visible = expanded)"))
        assertFalse("the note no longer switches between frames", note.contains("if (expanded) {"))
        assertTrue(
            "a node reveals through the shared fade",
            source("SettingsNetworkProxyTunnelSection.kt").contains("SettingsFade(visible = expanded)"),
        )
        pageFiles.filterNot { it == "SettingsFade.kt" }.forEach { name ->
            assertFalse("$name animates its own visibility", source(name).contains("AnimatedVisibility("))
        }
    }

    @Test
    fun `the compatibility self-test left the page and lives in the diagnostics sheet`() {
        val page = source("SettingsNetworkProxyPage.kt")
        val sections = source("SettingsNetworkProxySections.kt")
        val tunnel = source("SettingsNetworkProxyTunnelSection.kt")
        listOf(page, sections).forEach { text ->
            assertFalse("page still renders a compat section", text.contains("CompatSection"))
            assertFalse(text.contains("tunnel_compat_"))
        }
        val sheetStart = tunnel.indexOf("internal fun DiagnosticsSheet(")
        assertTrue(sheetStart >= 0)
        assertTrue(tunnel.indexOf("tunnel_compat_action") > sheetStart)
        assertFalse(tunnel.substring(0, sheetStart).contains("tunnel_compat_"))
    }

    @Test
    fun `no fingerprint or packet-encoding wording reaches the user`() {
        // Source files legitimately name their own identifiers after "bypass"; what must never leak
        // into what a user reads is the engine's tuning vocabulary.
        val engineWords = Regex("uTLS|packet_encoding|xudp|\\bfp\\b|\\bpe\\b|指纹|分组编码")
        pageFiles.forEach { name ->
            // Comments discuss the engine on purpose; only what can be rendered is checked.
            val code = source(name).lineSequence()
                .filterNot { line ->
                    val trimmed = line.trimStart()
                    trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")
                }
                .joinToString("\n")
            assertFalse("$name uses engine vocabulary", engineWords.containsMatchIn(code))
        }
        val banned = Regex(
            "CIDR|bypass|outbound|Outbound|rule-set|port_range|inbound|uTLS|packet_encoding|xudp|" +
                "\\bfp\\b|\\bpe\\b|网段|端口范围|出站|直连规则|指纹",
        )
        listOf("", "-zh", "-zh-rTW").forEach { locale ->
            val strings = stringResources(locale)
            val ours = strings.filterKeys { key ->
                key.startsWith("proxy_") || key.startsWith("bypass_") ||
                    key.startsWith("tunnel_") || key.startsWith("provider_entry_") ||
                    key.startsWith("local_proxy_")
            }
            assertTrue("no strings found for values$locale", ours.size > 30)
            ours.forEach { (key, value) ->
                assertFalse("values$locale/$key = $value", banned.containsMatchIn(value))
            }
        }
    }

    @Test
    fun `the internal-domain switch starts on like the other two`() {
        val model = sourceFile("app/src/main/java/uk/jnna/chat/data/ProxyBypassModel.kt").readText()
        val defaults = model.substringAfter("DEFAULT_PRESETS").substringBefore(")")
        listOf("LOOPBACK", "LAN", "LOCAL_NAMES").forEach { preset ->
            assertTrue("$preset missing from the defaults", defaults.contains(preset))
        }
        val strings = stringResources("-zh")
        assertTrue(strings["bypass_local_names_title"]!!.contains("内网域名"))
    }

    @Test
    fun `the connection test has its own running label in all twelve locales`() {
        // 46: the row used to borrow the self-test's "自检中…", which said the wrong thing while a
        // proxy probe was running. One key, twelve locales, no borrowing across sections.
        val locales = listOf(
            "", "-zh", "-zh-rTW", "-ar", "-de", "-es", "-fr", "-ja", "-ko", "-pt-rBR", "-ru", "-vi",
        )
        locales.forEach { locale ->
            val value = stringResources(locale)["proxy_test_running"]
            assertTrue("values$locale missing proxy_test_running", !value.isNullOrBlank())
        }
        assertTrue(stringResources("-zh")["proxy_test_running"]!!.contains("测试"))
    }

    @Test
    fun `the proxy address and port are typed fields, the chips only fill them`() {
        // 48: a proxy on port 12345 is ordinary. A picker that only offers 7890/1080/10809/2080
        // cannot express it, and the settings page must not decide what the user's proxy listens on.
        val sections = source("SettingsNetworkProxySections.kt")
        val local = sections.substringAfter("internal fun LocalProxySection(")
            .substringBefore("internal fun LocalProxyTestRow(")
        assertTrue("host must be an editable field", local.contains("onHostChange: (String) -> Unit"))
        assertTrue("port must be an editable field", local.contains("onPortChange: (String) -> Unit"))
        assertTrue(local.contains("OutlinedTextField("))
        assertTrue("typing is digits-only", local.contains("typed.filter(Char::isDigit)"))
        listOf("7890", "1080", "10809", "2080").forEach { chip ->
            assertTrue("missing shortcut $chip", local.contains("\"$chip\""))
        }
        val page = source("SettingsNetworkProxyPage.kt")
        assertTrue(page.contains("onHostChange = { settings.setProxyHost(it) }"))
        assertTrue(page.contains("onPortChange = { settings.setProxyPort(it) }"))
        assertFalse("the address dialog is gone; the field is the input", page.contains("hostDialog"))
    }

    @Test
    fun `the startup switch exists, defaults on, and is labelled in every locale`() {
        val page = source("SettingsNetworkProxyPage.kt")
        assertTrue(page.contains("StartupAutoEnableStore(context)"))
        // The switch lives in the tunnel group, which is where the thing it controls lives.
        val tunnel = source("SettingsNetworkProxyTunnelSection.kt")
        assertTrue(tunnel.contains("proxy_auto_start_title"))
        assertTrue(tunnel.contains("Switch(checked = autoStart"))
        val store = sourceFile("app/src/main/java/uk/jnna/chat/data/StartupAutoEnableStore.kt")
            .readText()
        assertTrue("must default to on", store.contains("it[STARTUP_AUTO_ENABLE] ?: true"))
        listOf("", "-zh", "-zh-rTW", "-ar", "-de", "-es", "-fr", "-ja", "-ko", "-pt-rBR", "-ru", "-vi")
            .forEach { locale ->
                val value = stringResources(locale)["proxy_auto_start_sub"]
                assertTrue("values$locale missing proxy_auto_start_sub", !value.isNullOrBlank())
            }
    }

    @Test
    fun `the routing section picks a route and never edits the proxy parameters`() {
        // 48: two editable copies of one address could only drift apart, and the request path read
        // whichever had been published last. The parameters stay on the network page (51: same page,
        // different section, still one owner).
        val routing = source("SettingsProviderRoutingSection.kt")
        assertFalse(routing.contains("LocalProxyValueRow("))
        assertFalse(routing.contains("saveLocalProxy("))
        assertFalse(routing.contains("RoutingFieldDialog("))
        assertFalse(routing.contains("local_proxy_port"))
        assertFalse("no text field in the choice section", routing.contains("OutlinedTextField("))
        // The three-way choice itself is still here, per provider, and tapping it saves at once.
        assertTrue(routing.contains("provider_route_direct"))
        assertTrue(routing.contains("provider_route_tunnel"))
        assertTrue(routing.contains("provider_route_local_proxy"))
        assertTrue(routing.contains("onSelect("))
    }

    @Test
    fun `the three-way choice fills the card and never wraps`() {
        // 51: three equal segments across the card, one line each. "走本地代理" wrapped on a narrow
        // screen, so the labels are just the exit's name.
        val routing = source("SettingsProviderRoutingSection.kt")
        assertTrue(routing.contains("SingleChoiceSegmentedButtonRow("))
        assertTrue(routing.contains("Modifier.fillMaxWidth()"))
        assertTrue(routing.contains("Modifier.weight(1f)"))
        assertTrue(routing.contains("maxLines = 1"))
        assertTrue(routing.contains("softWrap = false"))
        // The styles are the ones the other settings pages already use, not a new component.
        assertTrue(routing.contains("SettingsGroup("))
        assertTrue(routing.contains("SettingsItem("))
        assertTrue(routing.contains("animateColorAsState"))
    }

    @Test
    fun `an exit that is not ready says so on its own card`() {
        // 51: the reason shows before the request, not as a failed request afterwards.
        val routing = source("SettingsProviderRoutingSection.kt")
        assertTrue(routing.contains("ProviderRoutingPolicy.blockOf("))
        listOf(
            "EgressBlock.TUNNEL_NOT_RUNNING",
            "EgressBlock.LOCAL_PROXY_OFF",
            "EgressBlock.LOCAL_PROXY_INCOMPLETE",
        ).forEach { block -> assertTrue("missing $block", routing.contains(block)) }
        assertTrue(routing.contains("provider_routing_status_local_proxy_off"))
        assertTrue(routing.contains("provider_routing_status_tunnel_down"))
    }

    @Test
    fun `the rows come from the running providers, never from a table of presets`() {
        // 52: `preset:<display name>` was the reported bug — the row wrote a key no request read, so
        // 隧道 looked selected while the request went direct. The list must be built from the same
        // identity map the request path resolves through.
        val routing = source("SettingsProviderRoutingSection.kt")
        val page = source("SettingsNetworkProxyPage.kt")
        assertTrue(
            "rows must be built from the identity map",
            routing.contains("identities: Map<String, String>"),
        )
        assertTrue(page.contains("ProviderRoutingPolicy.identityEntries()"))
        listOf("presetKey(", "OpenAiCompatiblePresets", "ProtocolProviderPresets", "ProviderPresets")
            .forEach { forbidden ->
                assertFalse("the section must not invent keys/tables: $forbidden", routing.contains(forbidden))
            }
        assertTrue("an empty list has to say something", routing.contains("provider_routing_empty"))
    }

    private fun sourceFile(relativePath: String): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, relativePath)
            if (candidate.exists()) return candidate
            directory = directory.parentFile ?: return@repeat
        }
        error("Unable to locate source: $relativePath")
    }
}
