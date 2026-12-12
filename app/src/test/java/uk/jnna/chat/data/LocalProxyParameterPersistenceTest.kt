package uk.jnna.chat.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jnna.chat.di.ProxySettingsSynchronizer

/**
 * 48: the proxy address and port are fields, so what the user types has to survive leaving the page.
 *
 * The old page stored only the two shortcuts' values; this pins that an arbitrary address and an
 * arbitrary port (12345, not one of the chips) are written to the settings store and read back, which
 * is what "close the page, come back, it is still there" means in code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalProxyParameterPersistenceTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun `an address and a port that is not a shortcut survive a round trip`() = runBlocking {
        val settings = SettingsManager(context)
        settings.saveProxyHost("192.168.1.77")
        settings.saveProxyPort("12345")

        assertEquals("192.168.1.77", settings.proxyHost.first())
        assertEquals("12345", settings.proxyPort.first())
        // A fresh instance reads the same store — the page creates one per visit.
        assertEquals("12345", SettingsManager(context).proxyPort.first())
    }

    @Test
    fun `the switch and the bypass list are separate from the endpoint`() = runBlocking {
        val settings = SettingsManager(context)
        settings.saveProxyPort("7890")
        settings.saveProxyEnabled(false)
        assertEquals("7890", settings.proxyPort.first())
        assertEquals(false, settings.proxyEnabled.first())
        val resolved = ProxySettingsSynchronizer.resolve(
            enabled = false,
            type = "socks",
            host = "127.0.0.1",
            port = "7890",
            username = "",
            password = "",
            bypass = "",
        )
        // The endpoint is kept for the next time the switch goes on; only the exit is off.
        assertEquals(false, resolved.enabled)
    }
}
