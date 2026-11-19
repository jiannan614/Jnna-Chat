package uk.jnna.chat.ui.components

import uk.jnna.chat.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderIconsTest {
    @Test
    fun `OpenCode Go uses its monochrome provider icon`() {
        assertEquals(R.drawable.provider_opencode, providerIcon("OpenCode Go"))
    }
}
