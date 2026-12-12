package uk.jnna.chat.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 45: the 网络与代理 page as a contract, so the things a screenshot would show are checked every build.
 *
 * The page was rewritten to a fixed specification — three switches that start on, a proxy card whose
 * every value is a chip or a prefilled field, and no word from the engine's vocabulary anywhere. Those
 * are all claims about source and resources, so they are asserted here instead of being eyeballed once.
 */
class SettingsNetworkProxyPageContractTest {

    private val pageFiles = listOf(
        "SettingsNetworkProxyPage.kt",
        "SettingsNetworkProxySections.kt",
        "SettingsNetworkProxyTunnelSection.kt",
        "SettingsNetworkProxyRows.kt",
        "SettingsProviderRoutingSection.kt",
    )

    private fun pageSources(): String = pageFiles.joinToString("\n") { name ->
        sourceFile("app/src/main/java/uk/jnna/chat/ui/settings/$name").readText().replace("\r\n", "\n")
    }

    private fun stringResources(locale: String): Map<String, String> {
        val path = "app/src/main/res/values$locale/strings.xml"
        val text = sourceFile(path).readText()
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `the page is split so no file trips the source size limit`() {
        pageFiles.forEach { name ->
            val file = sourceFile("app/src/main/java/uk/jnna/chat/ui/settings/$name")
            val lines = file.readLines().size
            assertTrue("$name has $lines lines", lines <= 800)
        }
    }

    @Test
    fun `the three bypass switches start on`() {
        val model = sourceFile("app/src/main/java/uk/jnna/chat/data/ProxyBypassModel.kt").readText()
        assertTrue(
            model.contains(
                "setOf(\n        ProxyBypassPreset.LOOPBACK,\n        ProxyBypassPreset.LAN,\n" +
                    "        ProxyBypassPreset.LOCAL_NAMES,\n    )",
            ),
        )
        val settings = sourceFile("app/src/main/java/uk/jnna/chat/data/SettingsManager.kt").readText()
        assertTrue(settings.contains("DEFAULT_PROXY_BYPASS"))
        assertTrue(settings.contains("*.local"))
    }

    @Test
    fun `the bypass area is switches and chips, never a field you type a range into`() {
        val page = pageSources()
        // Three switches, one per group, each with a plain-language subtitle.
        assertTrue(page.contains("R.string.bypass_loopback_title"))
        assertTrue(page.contains("R.string.bypass_loopback_sub"))
        assertTrue(page.contains("R.string.bypass_lan_title"))
        assertTrue(page.contains("R.string.bypass_lan_sub"))
        assertTrue(page.contains("R.string.bypass_local_names_title"))
        assertTrue(page.contains("R.string.bypass_local_names_sub"))
        // The only text field in the area goes through the validator, and the validator refuses ranges.
        assertTrue(page.contains("ProxyBypassModel.add("))
        val model = sourceFile("app/src/main/java/uk/jnna/chat/data/ProxyBypassModel.kt").readText()
        assertTrue(model.contains("BypassRejection.ADDRESS_RANGE"))
        assertTrue(model.contains("text.contains('/')"))
    }

    @Test
    fun `the proxy card keeps its prefills and its test button`() {
        val page = pageSources()
        assertTrue(page.contains("\"127.0.0.1\""))
        assertTrue(page.contains("listOf(\"7890\", \"1080\", \"10809\", \"2080\")"))
        assertTrue(page.contains("R.string.proxy_test_action"))
        assertTrue(page.contains("R.string.proxy_test_ok"))
        assertTrue(page.contains("SingleChoiceSegmentedButtonRow"))
        assertTrue(page.contains("R.string.proxy_auth_toggle"))
    }

    @Test
    fun `the provider choice is inline and tapping it saves immediately`() {
        // 51: the counts row only navigated to a second page. What a user needs is the choice itself,
        // on this page, with the tap saved rather than held in the row until something else happened.
        val page = pageSources()
        assertTrue(page.contains("ProviderRoutingSection("))
        assertTrue(page.contains("routingStore.setMode("))
        // 52: the tap has to store under the row's own key — the same key its requests look up.
        // Writing any other key is the reported defect: 隧道 selected, request still direct.
        assertTrue(page.contains("routingStore.setMode(row.key, route)"))
        assertFalse(page.contains("R.string.provider_entry_summary"))
    }

    @Test
    fun `no engine vocabulary reaches the user in any language`() {
        val banned = Regex(
            "CIDR|bypass|outbound|Outbound|rule-set|port_range|inbound|" +
                "网段|端口范围|出站|直连规则",
        )
        listOf("", "-zh", "-zh-rTW").forEach { locale ->
            val strings = stringResources(locale)
            val ours = strings.filterKeys { key ->
                key.startsWith("proxy_") || key.startsWith("bypass_") ||
                    key.startsWith("tunnel_compat_") || key.startsWith("provider_entry_")
            }
            assertTrue("no strings found for values$locale", ours.size > 20)
            ours.forEach { (key, value) ->
                assertFalse("values$locale/$key = $value", banned.containsMatchIn(value))
            }
        }
    }

    @Test
    fun `Chinese is really translated and every other language is complete`() {
        // The keys this page introduced in 45. Older keys under the same prefixes were already
        // translated in some languages (ja has a real "プロキシを使用"), and keeping those is the point
        // of keying strings, so the placeholder rule is asserted on this list only.
        val newKeys = listOf(
            "proxy_disclaimer_title", "proxy_disclaimer_more", "proxy_disclaimer_less",
            "proxy_enable_title", "proxy_enable_on", "proxy_enable_off",
            "proxy_host_local", "proxy_host_lan", "proxy_host_lan_hint",
            "proxy_auth_toggle", "proxy_auth_off", "proxy_auth_on",
            "proxy_test_title", "proxy_test_summary", "proxy_test_action", "proxy_test_ok",
            "proxy_test_fail",
            "bypass_section_title", "bypass_section_subtitle",
            "bypass_loopback_title", "bypass_loopback_sub",
            "bypass_lan_title", "bypass_lan_sub",
            "bypass_local_names_title", "bypass_local_names_sub",
            "bypass_summary", "bypass_summary_all", "bypass_custom_title", "bypass_custom_hint",
            "bypass_custom_add", "bypass_custom_empty", "bypass_reject_empty",
            "bypass_reject_range", "bypass_reject_domain", "bypass_reject_duplicate",
            "bypass_reject_too_many",
            "tunnel_compat_title", "tunnel_compat_intro", "tunnel_compat_action",
            "tunnel_compat_running", "tunnel_compat_untried", "tunnel_compat_current",
            "tunnel_compat_node_default", "tunnel_compat_reset",
            "provider_entry_title", "provider_entry_summary",
            // 52: the routing list is the running providers, so it can legitimately be empty.
            "provider_routing_empty",
        )
        assertEquals(47, newKeys.size)

        val en = stringResources("")
        val zh = stringResources("-zh")
        val tw = stringResources("-zh-rTW")
        val cjk = Regex("[\\u4e00-\\u9fff]")
        newKeys.forEach { key ->
            assertTrue("en missing $key", en.containsKey(key))
            assertTrue("zh missing $key", zh.containsKey(key))
            assertTrue("zh not translated: $key", zh[key] != en[key])
            assertTrue("zh has no CJK: $key = ${zh[key]}", cjk.containsMatchIn(zh[key]!!))
            assertTrue("zh-TW missing $key", tw.containsKey(key))
            assertTrue("zh-TW not translated: $key", tw[key] != en[key])
        }
        // The other nine locales were seeded with the English text on purpose; what matters is that no
        // key is missing, so a new screen never shows a blank label.
        listOf("-ar", "-de", "-es", "-fr", "-ja", "-ko", "-pt-rBR", "-ru", "-vi").forEach { locale ->
            val strings = stringResources(locale)
            newKeys.forEach { key ->
                assertTrue("values$locale missing $key", strings.containsKey(key))
                assertTrue("values$locale blank $key", strings[key]!!.isNotBlank())
            }
        }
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
