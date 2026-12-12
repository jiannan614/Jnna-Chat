package uk.jnna.chat.data

import uk.jnna.chat.util.Constants

internal data class CustomProviderSanitizationResult(
    val accepted: List<CustomProviderConfig>,
    val rejected: List<CustomProviderConfig>,
)

/**
 * Owns the namespace invariant for custom providers.
 *
 * Provider names are mutable display labels, while [CustomProviderConfig.id] owns model identity.
 * A custom display name still must not shadow a built-in provider because connection settings and
 * user-facing routes are name-keyed for backward compatibility. Comparisons are case-insensitive.
 */
internal object CustomProviderNamePolicy {
    /**
     * Only names this build routes to a real adapter stay reserved. Vendor names such as
     * "OpenAI", "Anthropic", "Google", "Groq", "OpenRouter", "Qwen" and "OpenCode Go" are
     * deliberately released: those vendors are no longer built in, so a user recreating one as a
     * custom endpoint must be able to keep the familiar name.
     */
    private val reservedNames = listOf(
        Constants.PROVIDER_DEEPSEEK,
        Constants.PROVIDER_OLLAMA,
        Constants.PROVIDER_LOCAL,
    )

    fun isAllowed(name: String): Boolean {
        val candidate = name.trim()
        return candidate.isNotEmpty() &&
            reservedNames.none { it.equals(candidate, ignoreCase = true) }
    }

    fun hasConflict(
        name: String,
        existingNames: Iterable<String>,
        currentName: String? = null,
    ): Boolean {
        val candidate = name.trim()
        if (!isAllowed(candidate)) return true

        return existingNames.any { existing ->
            val isCurrentEntry = currentName != null && existing == currentName
            val isRetiringInto = legacyPresetReplacement(existing) == candidate
            !isCurrentEntry && !isRetiringInto && existing.trim().equals(candidate, ignoreCase = true)
        }
    }

    /**
     * The name this build calls a provider that an earlier build saved under [name], or null.
     *
     * Only the built-in preset names qualify: a provider the user added by hand and named
     * `Gemini (Google)` themselves is their own choice and is left exactly as typed.
     */
    fun legacyPresetReplacement(name: String): String? {
        val candidate = name.trim()
        return ProtocolProviderPresets.renamedFrom.entries
            .firstOrNull { (legacy, _) -> legacy.equals(candidate, ignoreCase = true) }
            ?.value
    }

    /**
     * Quarantines invalid persisted/imported configs without rewriting their name-keyed settings.
     * Rewriting those keys would be unsafe for a collision such as `Local`, where model data may
     * belong to the real on-device provider. For duplicate custom names, the first entry wins.
     */
    fun sanitize(configs: List<CustomProviderConfig>): CustomProviderSanitizationResult {
        val accepted = mutableListOf<CustomProviderConfig>()
        val rejected = mutableListOf<CustomProviderConfig>()
        val acceptedNames = mutableListOf<String>()

        configs.forEach { config ->
            if (hasConflict(config.name, acceptedNames)) {
                rejected += config
            } else {
                accepted += config
                acceptedNames += config.name
            }
        }

        return CustomProviderSanitizationResult(
            accepted = accepted,
            rejected = rejected,
        )
    }
}
