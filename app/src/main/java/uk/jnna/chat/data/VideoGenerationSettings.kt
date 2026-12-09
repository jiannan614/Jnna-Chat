package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import uk.jnna.chat.viewmodel.VideoGenerationQuota

/**
 * The video gate's one user-facing knob (design decision).
 *
 * Only the daily cap is stored. "Ask before generating" is **not** a setting for video: a clip is a
 * multi-minute job billed on the user's own key, so every submission is confirmed first and there
 * is no "just allow it" switch to flip. That is the whole difference from the image bridge, where
 * an "allow" mode exists because a model can misfire on a sentence that merely mentions drawing.
 */
internal class VideoGenerationSettings(private val context: Context) {

    /** Clips the user allows per local day; the default when they never touched the setting. */
    val dailyCap: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[VIDEO_GEN_DAILY_CAP]
            ?.let { VideoGenerationQuota.clampDailyCap(it) }
            ?: VideoGenerationQuota.MAX_VIDEOS_PER_DAY
    }

    suspend fun dailyCapNow(): Int = dailyCap.first()

    suspend fun setDailyCap(cap: Int) {
        val clamped = VideoGenerationQuota.clampDailyCap(cap)
        context.dataStore.edit { preferences ->
            preferences[VIDEO_GEN_DAILY_CAP] = clamped
        }
    }
}
