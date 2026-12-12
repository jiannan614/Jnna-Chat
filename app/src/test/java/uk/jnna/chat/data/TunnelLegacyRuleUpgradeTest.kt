package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upgrade path (2026-12-11): host rules stop deciding traffic. The archived rules must stay as a
 * record but never steer a request again, and the shipped defaults must read as off so an upgraded
 * install routes exactly like a fresh one.
 */
class TunnelLegacyRuleUpgradeTest {

    private fun rule(
        id: String = "u-1",
        kind: RoutingMatchKind = RoutingMatchKind.DOMAIN_SUFFIX,
        value: String = "example.com",
    ) = TunnelRoutingRule(id = id, kind = kind, value = value, action = RoutingAction.PROXY, enabled = true)

    @Test
    fun `升级归档后用户规则全部停用且内容保留`() {
        val user = listOf(
            rule(),
            rule(id = "u-2", kind = RoutingMatchKind.PORT, value = "8000-9000"),
            rule(id = "u-3", kind = RoutingMatchKind.DOMAIN_SUFFIX, value = "blocked.example"),
        )
        val archive = archiveLegacyRules(
            user = user,
            disabledDefaults = emptySet(),
            defaultIds = setOf("d-1", "d-2"),
        )
        assertEquals(3, archive.archivedCount)
        assertTrue("归档规则必须全部停用", archive.archived.none { it.enabled })
        assertEquals(listOf("example.com", "8000-9000", "blocked.example"), archive.archived.map { it.value })
        assertEquals(setOf("d-1", "d-2"), archive.disabledDefaults)
    }

    @Test
    fun `没有用户规则时只关闭内置规则`() {
        val archive = archiveLegacyRules(
            user = emptyList(),
            disabledDefaults = setOf("d-2"),
            defaultIds = setOf("d-1", "d-2"),
        )
        assertEquals(0, archive.archivedCount)
        assertEquals(setOf("d-1", "d-2"), archive.disabledDefaults)
    }

    @Test
    fun `归档后的内置规则读出来是关的`() {
        val defaults = TunnelConfigBuilder.defaultRules()
        assertTrue(defaults.isNotEmpty())
        val archive = archiveLegacyRules(
            user = emptyList(),
            disabledDefaults = emptySet(),
            defaultIds = defaults.map { it.id }.toSet(),
        )
        val merged = mergeRules(user = emptyList(), disabledDefaults = archive.disabledDefaults)
        assertTrue("默认规则必须全部读成停用", merged.none { it.enabled })
        assertTrue("内置项仍是锁定态，不会像被删掉", merged.all { it.locked })
    }
}
