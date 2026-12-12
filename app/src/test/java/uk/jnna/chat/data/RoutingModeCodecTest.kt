package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The persisted three-way choice (43, §二).
 *
 * Every case here is a way a user loses or inherits a setting by accident: an upgrade that forgets the
 * 42 choice, a rename that resets it, a deleted provider whose key is picked up by the next one.
 */
class RoutingModeCodecTest {

    private val deepSeekPreset = ProviderRoutingPolicy.presetKey("DeepSeek")
    private val customKey = ProviderRoutingPolicy.customKey("cp_1712abcd")

    @Test
    fun `legacy boolean switches become tunnel modes`() {
        val legacy = """{"DeepSeek":true,"Ollama":false}"""
        val modes = RoutingModeCodec.decode(null, legacy)
        // The legacy keys are display names, not preset keys — the fold keeps them as they are so a
        // provider whose name is unchanged resolves through the same string.
        assertEquals(mapOf("DeepSeek" to ProviderRoute.TUNNEL), modes)
    }

    @Test
    fun `stored modes win over the legacy map`() {
        val modes = RoutingModeCodec.decode(
            """{"$customKey":"LOCAL_PROXY"}""",
            """{"DeepSeek":true}""",
        )
        assertEquals(mapOf(customKey to ProviderRoute.LOCAL_PROXY), modes)
    }

    @Test
    fun `an unreadable mode value is dropped instead of inventing a route`() {
        val modes = RoutingModeCodec.decode("""{"a":"WARP"}""", null)
        assertTrue(modes.isEmpty())
    }

    @Test
    fun `direct removes the key and other modes keep it`() {
        val afterTunnel = RoutingModeCodec.withMode(emptyMap(), customKey, ProviderRoute.TUNNEL)
        assertEquals(ProviderRoute.TUNNEL, afterTunnel[customKey])
        val afterProxy = RoutingModeCodec.withMode(afterTunnel, customKey, ProviderRoute.LOCAL_PROXY)
        assertEquals(ProviderRoute.LOCAL_PROXY, afterProxy[customKey])
        assertTrue(RoutingModeCodec.withMode(afterProxy, customKey, ProviderRoute.DIRECT).isEmpty())
    }

    @Test
    fun `renaming moves the mode to the new key and leaves nothing behind`() {
        val modes = mapOf("preset:Old name" to ProviderRoute.TUNNEL)
        val renamed = RoutingModeCodec.rename(modes, "preset:Old name", "preset:New name")
        assertEquals(mapOf("preset:New name" to ProviderRoute.TUNNEL), renamed)
        assertFalse(renamed.containsKey("preset:Old name"))
    }

    @Test
    fun `deleting a custom provider takes its mode with it and keeps preset modes`() {
        val modes = mapOf(
            customKey to ProviderRoute.TUNNEL,
            ProviderRoutingPolicy.customKey("cp_gone") to ProviderRoute.LOCAL_PROXY,
            deepSeekPreset to ProviderRoute.TUNNEL,
        )
        val retained = RoutingModeCodec.retainCustom(modes, setOf("cp_1712abcd"))
        assertEquals(
            mapOf(customKey to ProviderRoute.TUNNEL, deepSeekPreset to ProviderRoute.TUNNEL),
            retained,
        )
    }

    @Test
    fun `renaming a custom provider keeps the key so the choice survives`() {
        // The custom key is the stable id; a rename changes the runtime name only, so the stored key
        // is untouched. This asserts the assumption the store and the policy share.
        val stableId = "cp_1712abcd"
        val before = ProviderRoutingPolicy.customKey(stableId)
        val after = ProviderRoutingPolicy.customKey(stableId)
        assertEquals(before, after)
        ProviderRoutingPolicy.updateIdentities(mapOf("Old name" to after))
        assertEquals(after, ProviderRoutingPolicy.keyOf("Old name"))
        ProviderRoutingPolicy.updateIdentities(mapOf("New name" to after))
        assertEquals(after, ProviderRoutingPolicy.keyOf("New name"))
        ProviderRoutingPolicy.updateIdentities(emptyMap())
    }

    @Test
    fun `a preset key written by an older build moves onto the key the provider runs under`() {
        // 52: the choice was stored as `preset:Gemini (Google)` while the provider runs as
        // `custom:custom-provider-<uuid>`. Without this migration the fix would leave the visible
        // selection sitting under a key nothing reads.
        val preset = ProviderRoutingPolicy.presetKey("Gemini (Google)")
        val custom = ProviderRoutingPolicy.customKey("custom-provider-2b0d1c9e")
        val migrated = RoutingModeCodec.adoptPresetKeys(
            mapOf(preset to ProviderRoute.TUNNEL),
            mapOf("Gemini (Google)" to custom),
        )
        assertEquals(mapOf(custom to ProviderRoute.TUNNEL), migrated)
    }

    @Test
    fun `the key the provider runs under wins when both hold a choice`() {
        val preset = ProviderRoutingPolicy.presetKey("Claude (Anthropic)")
        val custom = ProviderRoutingPolicy.customKey("custom-provider-aaaa")
        val migrated = RoutingModeCodec.adoptPresetKeys(
            mapOf(preset to ProviderRoute.LOCAL_PROXY, custom to ProviderRoute.TUNNEL),
            mapOf("Claude (Anthropic)" to custom),
        )
        assertEquals(mapOf(custom to ProviderRoute.TUNNEL), migrated)
    }

    @Test
    fun `a preset that really runs as a preset keeps its own key`() {
        val preset = ProviderRoutingPolicy.presetKey("DeepSeek")
        val untouched = RoutingModeCodec.adoptPresetKeys(
            mapOf(preset to ProviderRoute.TUNNEL),
            mapOf("DeepSeek" to preset),
        )
        assertEquals(mapOf(preset to ProviderRoute.TUNNEL), untouched)
    }
}
