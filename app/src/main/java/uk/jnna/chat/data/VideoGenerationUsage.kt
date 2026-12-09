package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.jnna.chat.viewmodel.VideoGenerationQuota
import java.util.Calendar

/**
 * Device-local ledger of the videos generated today (design decision).
 *
 * Deliberately **not** the image ledger: a clip and a picture are different money and different
 * cadences, and folding them into one counter would let a day of images hide a video — or let a
 * single video spend the whole picture budget. Its own keys, its own mutex, its own day rollover.
 *
 * It is not part of the portable settings archive, for the same reason as the image counter: it is
 * run state of *this* device, and exporting it would either zero a new device's budget or make it
 * look already spent.
 */
internal class VideoGenerationUsage(private val context: Context) {

    private val mutex = Mutex()

    /** Clips already charged to the current local day. */
    suspend fun videosToday(): Int = mutex.withLock { readToday() }

    /** Evaluates without consuming: the pre-admission check that must not spend anything. */
    suspend fun peek(
        runVideosSoFar: Int = 0,
        dailyCap: Int = VideoGenerationQuota.MAX_VIDEOS_PER_DAY,
    ): VideoGenerationQuota.Verdict = mutex.withLock {
        VideoGenerationQuota.evaluate(runVideosSoFar, readToday(), dailyCap)
    }

    /**
     * Evaluates and, only when allowed, charges one clip to today. The single place where video
     * spend is authorised, called immediately before the job is submitted — a job the user cancels
     * afterwards still cost the vendor.
     */
    suspend fun tryConsume(
        runVideosSoFar: Int = 0,
        dailyCap: Int = VideoGenerationQuota.MAX_VIDEOS_PER_DAY,
    ): VideoGenerationQuota.Verdict = mutex.withLock {
        val today = todayKey()
        val used = readToday()
        when (val verdict = VideoGenerationQuota.evaluate(runVideosSoFar, used, dailyCap)) {
            is VideoGenerationQuota.Verdict.Allowed -> {
                context.dataStore.edit { preferences ->
                    preferences[DAY_KEY] = today
                    preferences[COUNT_KEY] = used + VideoGenerationQuota.VIDEOS_PER_REQUEST
                }
                verdict
            }

            is VideoGenerationQuota.Verdict.Rejected -> verdict
        }
    }

    /** A stale day key means the counter belongs to a previous day and reads as 0. */
    private suspend fun readToday(): Int {
        val preferences = context.dataStore.data.first()
        return if (preferences[DAY_KEY] == todayKey()) preferences[COUNT_KEY] ?: 0 else 0
    }

    /** Local calendar day, not a millisecond bucket: the cap must roll over at the user's midnight. */
    private fun todayKey(): String {
        val calendar = Calendar.getInstance()
        return "${calendar.get(Calendar.YEAR)}-" +
            "${calendar.get(Calendar.MONTH) + 1}-" +
            "${calendar.get(Calendar.DAY_OF_MONTH)}"
    }

    private companion object {
        val DAY_KEY = stringPreferencesKey("video_gen_usage_day")
        val COUNT_KEY = intPreferencesKey("video_gen_usage_count")
    }
}
