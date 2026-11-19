package uk.jnna.chat.data

import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.ModelThinkingCapabilities
import uk.jnna.chat.model.ModelThinkingCapability

/**
 * Thinking capability of one selected model, as the UI needs it to offer exactly the options the
 * endpoint accepts.
 *
 * A custom provider's vendor flavor decides its capability table first: preset-created providers
 * persist the flavor explicitly, so the slider shows the vendor's documented effort enum (Qwen's
 * `xhigh/medium/low`, DeepSeek's `low/high/max`, Spark's effort-less switch…). Without a flavor
 * the endpoint protocol decides the wire family, never the display name: a relay can be called
 * anything while speaking the Anthropic, Google or OpenAI protocol.
 */
fun thinkingCapabilityForSelectedModel(
    selectedModel: String,
    customProviders: List<CustomProviderConfig>,
): ModelThinkingCapability {
    val parsed = ModelId.parse(selectedModel)
    val custom = customProviders.firstOrNull {
        it.name == parsed.providerName || it.ownsIdentity(parsed.providerName)
    }
    val flavorCapability = custom?.vendorFlavor
        ?.takeIf { it != VendorFlavor.AUTO && it != VendorFlavor.GENERIC }
        ?.let { it.thinkingCapability(parsed.modelName) }
    if (flavorCapability != null) return flavorCapability
    return ModelThinkingCapabilities.forProvider(
        providerName = parsed.providerName,
        modelId = parsed.modelName,
        customProtocolWireValue = custom?.protocol?.wireValue,
    )
}
