package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The two switches that drive the §10 markup bridge.
 *
 * They live in their own file because `SettingsManager` and `SettingsRepository` are both at the
 * source-size cap, and because these two values are read from places that only hold a [Context]:
 * the prompt builder, the bridge dispatcher, the settings page and the portable archive.
 *
 * [defaultModel] is the same preference `SettingsManager` already exposes as `imageGenModel`
 * (`"Provider:modelId"`). It is the **single source** for "is the bridge configured": the prompt
 * protocol, the pending card and the settings page all read it here, so the model can never be
 * told it may draw while the UI shows no way to confirm (§10.8.2).
 *
 * [askBeforeGenerating] defaults to true. A bridged image costs real money on the user's own key,
 * and the model can misfire on a sentence that merely mentions drawing — so the decision belongs
 * to the user by default.
 */
internal class ImageGenerationSettings(private val context: Context) {

    /** The bridge's default image model, or null when no image model is configured. */
    val defaultModel: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[IMAGE_GEN_MODEL]?.takeIf(String::isNotBlank)
    }

    /** True = show the confirmation card; false = generate straight away. */
    val askBeforeGenerating: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[IMAGE_GEN_ASK_BEFORE] ?: true
    }

    suspend fun defaultModelNow(): String? = defaultModel.first()

    suspend fun askBeforeGeneratingNow(): Boolean = askBeforeGenerating.first()

    suspend fun setDefaultModel(modelId: String?) {
        context.dataStore.edit { preferences ->
            val trimmed = modelId?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                preferences.remove(IMAGE_GEN_MODEL)
            } else {
                preferences[IMAGE_GEN_MODEL] = trimmed
            }
        }
    }

    suspend fun setAskBeforeGenerating(ask: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[IMAGE_GEN_ASK_BEFORE] = ask
        }
    }
}
