package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsPreferenceSchemaTest {
    @Test
    fun durableKeyNamesRemainCompatible() {
        assertEquals("selected_model", SELECTED_MODEL.name)
        assertEquals("api_keys_json", API_KEYS_JSON.name)
        assertEquals("context_token_budget", CONTEXT_TOKEN_BUDGET.name)
        assertEquals("max_context_window", MAX_CONTEXT_WINDOW.name)
        assertEquals("context_compact_retain_count", CONTEXT_COMPACT_RETAIN_COUNT.name)
        assertEquals("context_compact_threshold_percent", CONTEXT_COMPACT_THRESHOLD_PERCENT.name)
        assertEquals("openai_responses_api_enabled", OPENAI_RESPONSES_API_ENABLED.name)
        assertEquals("anthropic_cache_enabled", ANTHROPIC_CACHE_ENABLED.name)
        assertEquals("anthropic_cache_ttl", ANTHROPIC_CACHE_TTL.name)
        assertEquals("mcp_servers_json", MCP_SERVERS_JSON.name)
        assertEquals("stick_to_bottom", STICK_TO_BOTTOM.name)
        assertEquals("last_models_fetch_fingerprint", LAST_MODELS_FETCH_FINGERPRINT.name)
    }

    @Test
    fun appearanceDefaultsUseForestTonalSpotWithoutDynamicColor() {
        assertEquals("amoled_enabled", AMOLED_ENABLED.name)
        assertEquals("dynamic_backdrop", DYNAMIC_BACKDROP.name)
        assertEquals("liquid_glass_enabled", LIQUID_GLASS_ENABLED.name)
        assertEquals("FOREST", DEFAULT_COLOR_SCHEME)
        assertEquals("TONAL_SPOT", DEFAULT_SCHEME_STYLE)
        assertFalse(DEFAULT_DYNAMIC_COLOR)
    }

    @Test
    fun publicProxyDefaultsRemainCompatible() {
        assertEquals("127.0.0.1", SettingsManager.DEFAULT_PROXY_HOST)
        assertEquals("7890", SettingsManager.DEFAULT_PROXY_PORT)
        assertEquals(
            "localhost\n127.0.0.1\n10.0.0.0/8\n172.16.0.0/12\n192.168.0.0/16\n::1\n*.local",
            SettingsManager.DEFAULT_PROXY_BYPASS,
        )
    }
}
