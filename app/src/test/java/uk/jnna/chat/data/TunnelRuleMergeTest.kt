package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T-E5: the read model of the routing rule list. */
class TunnelRuleMergeTest {

    private val userRule = TunnelRoutingRule(
        id = "u-1",
        kind = RoutingMatchKind.DOMAIN_KEYWORD,
        value = "openai",
        action = RoutingAction.PROXY,
    )

    @Test
    fun `user rules come first and keep their order`() {
        val second = userRule.copy(id = "u-2", value = "anthropic")
        val merged = mergeRules(listOf(userRule, second), emptySet())
        assertEquals(listOf("u-1", "u-2"), merged.take(2).map { it.id })
    }

    @Test
    fun `defaults are appended and locked`() {
        val merged = mergeRules(listOf(userRule), emptySet())
        val defaults = merged.drop(1)
        assertEquals(TunnelConfigBuilder.defaultRules().size, defaults.size)
        assertTrue(defaults.all { it.locked })
        assertTrue(defaults.all { it.enabled })
    }

    @Test
    fun `a disabled default stays disabled but is still listed`() {
        val target = TunnelConfigBuilder.defaultRules().first()
        val merged = mergeRules(emptyList(), setOf(target.id))
        val found = merged.single { it.id == target.id }
        assertFalse(found.enabled)
        assertTrue(found.locked)
        // Still present: "turned off" must not look like "deleted".
        assertEquals(TunnelConfigBuilder.defaultRules().size, merged.size)
    }

    @Test
    fun `an unknown disabled id changes nothing`() {
        val merged = mergeRules(emptyList(), setOf("does-not-exist"))
        assertTrue(merged.all { it.enabled })
    }

    @Test
    fun `user rules are never locked`() {
        val merged = mergeRules(listOf(userRule), emptySet())
        assertFalse(merged.first().locked)
    }
}
