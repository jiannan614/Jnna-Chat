package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.DebugProvider
import uk.jnna.chat.util.Constants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProviderFailClosedPolicyTest {
    @Test
    fun missingCustomProviderIsNeverConsideredConfiguredEvenWithFallbackLikeUrl() {
        assertFalse(
            providerConfigurationIsValid(
                providerName = "Deleted Custom",
                activeKey = "key",
                registered = false,
                builtIn = false,
                effectiveBaseUrl = "https://wrong-fallback.example",
            )
        )
    }

    @Test
    fun registeredProvidersStillUseTheirExpectedCredentialPolicy() {
        assertTrue(
            providerConfigurationIsValid(
                providerName = Constants.PROVIDER_OPENAI,
                activeKey = "key",
                registered = true,
                builtIn = true,
                effectiveBaseUrl = null,
            )
        )
        // A typed URL is not a credential: a cloud endpoint without a key must read as
        // "not configured" instead of failing every generation with 401.
        assertFalse(
            providerConfigurationIsValid(
                providerName = "Custom",
                activeKey = "",
                registered = true,
                builtIn = false,
                effectiveBaseUrl = "https://custom.example/v1",
            )
        )
        assertTrue(
            providerConfigurationIsValid(
                providerName = "Custom",
                activeKey = "key",
                registered = true,
                builtIn = false,
                effectiveBaseUrl = "https://custom.example/v1",
            )
        )
    }

    @Test
    fun keylessIsOnlyValidForALocalEndpoint() {
        assertTrue(
            providerConfigurationIsValid(
                providerName = "Ollama 本地",
                activeKey = "",
                registered = true,
                builtIn = false,
                effectiveBaseUrl = "http://192.168.1.20:11434/v1",
            )
        )
        assertTrue(
            providerConfigurationIsValid(
                providerName = "Local relay",
                activeKey = "",
                registered = true,
                builtIn = false,
                effectiveBaseUrl = "http://127.0.0.1:8080/v1",
            )
        )
        assertFalse(
            providerConfigurationIsValid(
                providerName = "LAN relay",
                activeKey = "",
                registered = true,
                builtIn = false,
                effectiveBaseUrl = "http://192.168.1.20:8080/v1",
            )
        )
    }

    @Test
    fun debugProviderRequiresRegistrationAndItsDeveloperGate() {
        assertFalse(
            providerConfigurationIsValid(
                providerName = DebugProvider.PROVIDER_NAME,
                activeKey = "",
                registered = false,
                builtIn = true,
                effectiveBaseUrl = null,
                debugProviderEnabled = true,
            )
        )
        assertFalse(
            providerConfigurationIsValid(
                providerName = DebugProvider.PROVIDER_NAME,
                activeKey = "",
                registered = true,
                builtIn = true,
                effectiveBaseUrl = null,
                debugProviderEnabled = false,
            )
        )
        assertTrue(
            providerConfigurationIsValid(
                providerName = DebugProvider.PROVIDER_NAME,
                activeKey = "",
                registered = true,
                builtIn = true,
                effectiveBaseUrl = null,
                debugProviderEnabled = true,
            )
        )
    }

    @Test
    fun generationLookupThrowsInsteadOfSelectingFirstProvider() {
        val registered = Any()
        val providers = linkedMapOf("Registered" to registered)

        assertSame(registered, requireRegisteredProvider(providers, "Registered"))
        try {
            requireRegisteredProvider(providers, "Missing")
            fail("Missing provider must fail closed")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Missing"))
        }
    }
}
