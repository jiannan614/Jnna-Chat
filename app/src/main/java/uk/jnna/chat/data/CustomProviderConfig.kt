package uk.jnna.chat.data

import uk.jnna.chat.util.Constants
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable(with = CustomEndpointProtocolSerializer::class)
enum class CustomEndpointProtocol(val wireValue: String) {
    OPENAI("openai"),
    GOOGLE("google"),
    ANTHROPIC("anthropic"),
    UNKNOWN("unknown");

    companion object {
        /**
         * Protocols a user can pick for a new custom provider.
         *
         * OpenAI-compatible is the adapter that has existed all along. Google and Anthropic are the
         * vendors' **native** protocols: a config, its keys and its base URL can be stored for them,
         * and their providers are wired later in this same batch (G11 / G12). Until those land,
         * [createCustomProvider] still returns null for both, so a native-protocol record cannot
         * chat or sync models yet — the entry exists so a user can prepare the endpoint instead of
         * being told the vendor is unsupported.
         */
        val selectable: List<CustomEndpointProtocol> = listOf(OPENAI, GOOGLE, ANTHROPIC)

        fun fromWireValue(value: String): CustomEndpointProtocol = when (value.trim().lowercase()) {
            "openai" -> OPENAI
            "google", "gemini" -> GOOGLE
            "anthropic", "claude" -> ANTHROPIC
            else -> UNKNOWN
        }
    }
}

private object CustomEndpointProtocolSerializer : KSerializer<CustomEndpointProtocol> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("CustomEndpointProtocol", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): CustomEndpointProtocol =
        CustomEndpointProtocol.fromWireValue(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: CustomEndpointProtocol) {
        encoder.encodeString(value.wireValue)
    }
}

@Serializable
data class CustomProviderConfig(
    val name: String,
    // Configs written before protocol selection existed were OpenAI-compatible.
    val protocol: CustomEndpointProtocol = CustomEndpointProtocol.OPENAI,
    /** Immutable namespace used by persisted model IDs. The blank default decodes legacy data. */
    val id: String = "",
    /** Temporary crash-safe bridge until legacy name-prefixed Room references are migrated. */
    val legacyNames: Set<String> = emptySet(),
    /** Retained across protocol changes, but consumed only while [protocol] is OpenAI. */
    val responsesApiEnabled: Boolean = false,
    /**
     * Wire form used for the reasoning switch on this endpoint. [ThinkingDialect.AUTO] infers the
     * form from the base URL and model id, which is what makes a self-added Qwen or GLM endpoint
     * behave correctly without the user knowing which JSON shape the vendor expects.
     */
    val thinkingDialect: ThinkingDialect = ThinkingDialect.AUTO,
    /**
     * OpenAI-compatible vendor dialect for request adaptation (thinking switch shape, effort enum clamping,
     * web-search switch). [VendorFlavor.AUTO] infers it from the base URL and model id; preset-
     * created providers persist their flavor explicitly so a relay that keeps the vendor host
     * pinned keeps vendor-accurate behaviour.
     */
    val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    /** Retained across protocol changes; only Anthropic requests consume these fields. */
    val anthropicCacheEnabled: Boolean = true,
    val anthropicCacheTtl: String = "1h",
) {
    val providerId: String
        get() = id.takeIf(CustomProviderIdentityPolicy::isStableId) ?: name

    fun ownsIdentity(reference: String): Boolean =
        providerId == reference || reference in legacyNames
}

fun isOpenAiProtocolProvider(
    providerName: String,
    customProviders: List<CustomProviderConfig>,
): Boolean =
    providerName == Constants.PROVIDER_OPENAI ||
        customProviders.any {
            (it.name == providerName || it.ownsIdentity(providerName)) &&
                it.protocol == CustomEndpointProtocol.OPENAI
        }
fun isAnthropicProtocolProvider(
    providerName: String,
    customProviders: List<CustomProviderConfig>,
): Boolean = providerName == Constants.PROVIDER_ANTHROPIC || customProviders.any {
    (it.name == providerName || it.ownsIdentity(providerName)) &&
        it.protocol == CustomEndpointProtocol.ANTHROPIC
}

/** True for a provider that speaks Gemini's native `generateContent` protocol. */
fun isGoogleProtocolProvider(
    providerName: String,
    customProviders: List<CustomProviderConfig>,
): Boolean = providerName == Constants.PROVIDER_GOOGLE || customProviders.any {
    (it.name == providerName || it.ownsIdentity(providerName)) &&
        it.protocol == CustomEndpointProtocol.GOOGLE
}
fun isAnthropicCacheEnabledForProvider(
    providerName: String,
    builtInEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): Boolean = when (providerName) {
    Constants.PROVIDER_ANTHROPIC -> builtInEnabled
    else -> customProviders.firstOrNull {
        it.name == providerName || it.ownsIdentity(providerName)
    }?.let { it.protocol == CustomEndpointProtocol.ANTHROPIC && it.anthropicCacheEnabled } == true
}
fun anthropicCacheTtlForProvider(
    providerName: String,
    builtInTtl: String,
    customProviders: List<CustomProviderConfig>,
): String = when (providerName) {
    Constants.PROVIDER_ANTHROPIC -> builtInTtl
    else -> customProviders.firstOrNull {
        it.name == providerName || it.ownsIdentity(providerName)
    }?.anthropicCacheTtl ?: "1h"
}

fun isResponsesApiEnabledForProvider(
    providerName: String,
    builtInOpenAiEnabled: Boolean,
    customProviders: List<CustomProviderConfig>,
): Boolean = when (providerName) {
    Constants.PROVIDER_OPENAI -> builtInOpenAiEnabled
    else -> customProviders.firstOrNull {
        it.name == providerName || it.ownsIdentity(providerName)
    }?.let { it.protocol == CustomEndpointProtocol.OPENAI && it.responsesApiEnabled } == true
}

/**
 * Derived endpoint discovered during model sync.
 *
 * [configuredBaseUrl] remains the user's input. The effective URL is only reusable while
 * both that input and the selected protocol still match, so changing either cannot leak a
 * stale `/v1` (or any other protocol-specific path) into subsequent requests.
 */
@Serializable
data class CustomEndpointResolution(
    val protocol: CustomEndpointProtocol,
    val configuredBaseUrl: String,
    val effectiveBaseUrl: String,
)
