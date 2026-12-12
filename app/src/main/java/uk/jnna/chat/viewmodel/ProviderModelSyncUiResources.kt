package uk.jnna.chat.viewmodel

import android.content.Context
import uk.jnna.chat.R

/** Resolve model-sync labels at the original lazy adapter initialization boundary. */
internal fun Context.providerModelSyncUiText() = ProviderModelSyncUiText(
    failureLabels = ModelSyncFailureLabels(
        noModels = getString(R.string.sync_error_no_models),
        timeout = getString(R.string.sync_error_timeout),
        invalidResponse = getString(R.string.sync_error_invalid_response),
        unknown = getString(R.string.unknown_error),
        // 49: a refresh that fails with a status code is the same kind of failure as a chat request
        // that does, so it reads with the same sentence and the code stays in the copy.
        httpFailure = { code, detail -> providerFailureSentence(code, detail) },
    ),
    globalProviderName = getString(R.string.models_title),
    successfulProviders = { count ->
        getString(R.string.sync_success_providers, count)
    },
    noProviders = getString(R.string.sync_no_providers),
    completed = getString(R.string.sync_completed),
)
