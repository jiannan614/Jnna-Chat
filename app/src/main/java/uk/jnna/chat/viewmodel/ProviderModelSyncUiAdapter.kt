package uk.jnna.chat.viewmodel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal data class ProviderModelSyncUiText(
    val failureLabels: ModelSyncFailureLabels,
    val globalProviderName: String,
    val successfulProviders: (Int) -> String,
    val noProviders: String,
    val completed: String,
)

/** Adapts provider model-sync intents and typed outcomes for the settings UI. */
internal class ProviderModelSyncUiAdapter(
    private val controller: ProviderModelSyncController,
    private val text: ProviderModelSyncUiText,
    private val publishMessage: suspend (String) -> Unit,
    /**
     * Appended to a failed refresh's diagnostics: the tunnel's redacted config and engine log, which is
     * where the reason for a `SOCKS server general failure` actually lives (2026-12-11, §四).
     */
    private val tunnelDiagnostics: () -> String? = { null },
) {
    val isSyncing: StateFlow<Boolean> get() = controller.isSyncing

    private val _lastFailureDiagnostics = MutableStateFlow<String?>(null)

    /** Copyable, key-free diagnostics of the most recent refresh that failed, else null. */
    val lastFailureDiagnostics: StateFlow<String?> get() = _lastFailureDiagnostics

    /**
     * Onboarding-only fetch with no global sync admission, enabled-set intersection or snackbar.
     * The caller owns cancellation; successful results are persisted by the underlying controller.
     */
    suspend fun fetchModelsForProvider(name: String): List<String> =
        controller.fetchModelsForProvider(name)

    fun computeFingerprint(): String = controller.computeFingerprint()

    fun fetchAvailableModels() {
        controller.start(
            request = ProviderModelSyncRequest(
                failureLabels = text.failureLabels,
                globalProviderName = text.globalProviderName,
            ),
        ) { outcome ->
            publishMessage(providerModelSyncUiMessage(outcome, text))
            _lastFailureDiagnostics.value = modelSyncDiagnosticsText(outcome.failures)?.let { base ->
                tunnelDiagnostics()?.let { tunnel -> "$base\n\n$tunnel" } ?: base
            }
        }
    }
}

internal fun providerModelSyncUiMessage(
    outcome: ProviderModelSyncOutcome,
    text: ProviderModelSyncUiText,
): String = providerModelSyncFailureMessage(outcome.failures) ?: when {
    outcome.successfulProviderCount > 0 -> text.successfulProviders(outcome.successfulProviderCount)
    outcome.skippedProviderCount > 0 -> text.noProviders
    else -> text.completed
}
