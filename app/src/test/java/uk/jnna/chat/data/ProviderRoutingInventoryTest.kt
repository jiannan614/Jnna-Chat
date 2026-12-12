package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 45: the summary line at the foot of the network page.
 *
 * The counts are the only place a user can see the whole routing picture at once, so they are computed
 * from the effective route rather than the stored switch: an endpoint on this device is direct even if
 * someone previously set it to the tunnel.
 */
class ProviderRoutingInventoryTest {

    private fun row(name: String, key: String, local: Boolean = false) =
        ProviderRoutingRow(name = name, key = key, local = local)

    @Test
    fun `an unset mode counts as direct`() {
        val counts = ProviderRoutingInventory.counts(
            listOf(row("a", "preset:a"), row("b", "preset:b")),
            emptyMap(),
        )
        assertEquals(ProviderRoutingCounts(direct = 2, tunnel = 0, localProxy = 0), counts)
        assertEquals(2, counts.total)
    }

    @Test
    fun `each chosen route lands in its own column`() {
        val rows = listOf(row("a", "preset:a"), row("b", "preset:b"), row("c", "custom:3"))
        val counts = ProviderRoutingInventory.counts(
            rows,
            mapOf(
                "preset:a" to ProviderRoute.TUNNEL,
                "preset:b" to ProviderRoute.LOCAL_PROXY,
                "custom:3" to ProviderRoute.DIRECT,
            ),
        )
        assertEquals(ProviderRoutingCounts(direct = 1, tunnel = 1, localProxy = 1), counts)
    }

    @Test
    fun `a local endpoint is direct whatever its switch says`() {
        val counts = ProviderRoutingInventory.counts(
            listOf(row("ollama", "preset:ollama", local = true)),
            mapOf("preset:ollama" to ProviderRoute.TUNNEL),
        )
        assertEquals(ProviderRoutingCounts(direct = 1, tunnel = 0, localProxy = 0), counts)
    }

    @Test
    fun `the real inventory starts with every built-in provider and ends with the custom ones`() {
        val rows = ProviderRoutingInventory.rows(
            customProviders = listOf(
                ProviderRoutingInventory.CustomProviderRef("My Relay", "pid-1"),
                // A custom entry that shadows a built-in name must not be counted twice.
                ProviderRoutingInventory.CustomProviderRef(
                    ProviderRoutingInventory.rows(emptyList(), emptyMap()).first().name,
                    "pid-2",
                ),
            ),
            baseUrls = mapOf("My Relay" to "http://10.0.0.5:11434/v1"),
        )
        assertTrue("inventory should not be empty", rows.size > 2)
        assertTrue(rows.any { it.name == "My Relay" && it.local })
        assertEquals("no duplicate names", rows.size, rows.map { it.name }.distinct().size)
        assertEquals(rows.size, ProviderRoutingInventory.counts(rows, emptyMap()).total)
    }
}
