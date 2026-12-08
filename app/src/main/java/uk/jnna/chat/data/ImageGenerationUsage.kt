package uk.jnna.chat.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.jnna.chat.viewmodel.ImageGenerationQuota
import java.util.Calendar

/**
 * Device-local ledger of the images generated today (§13.6 C1).
 *
 * It lives in the shared "settings" DataStore so the daily cap survives a process restart: an
 * in-memory counter would reset on every relaunch, which for a BYOK per-image bill is the same as
 * having no cap at all.
 *
 * It is deliberately NOT part of the portable settings archive. The counter is run state of *this*
 * device; exporting it would either zero a new device's budget or make it look already spent.
 *
 * All reads and writes go through one [Mutex], so two concurrent sends can never both see the last
 * free slot.
 */
internal class ImageGenerationUsage(private val context: Context) {

    private val mutex = Mutex()

    /** Images already charged to the current local day. */
    suspend fun imagesToday(): Int = mutex.withLock { readToday() }

    /** Evaluates without consuming: the pre-admission check that must not spend anything. */
    suspend fun peek(
        requested: Int = ImageGenerationQuota.DEFAULT_IMAGES_PER_REQUEST,
        runImagesSoFar: Int = 0,
    ): ImageGenerationQuota.Verdict = mutex.withLock {
        ImageGenerationQuota.evaluate(requested, runImagesSoFar, readToday())
    }

    /**
     * Evaluates and, only when allowed, charges [ImageGenerationQuota.Verdict.Allowed.granted] to
     * today. This is the single place where spend is authorised, and it is called immediately
     * before a request is issued.
     */
    suspend fun tryConsume(
        requested: Int = ImageGenerationQuota.DEFAULT_IMAGES_PER_REQUEST,
        runImagesSoFar: Int = 0,
    ): ImageGenerationQuota.Verdict = mutex.withLock {
        val today = todayKey()
        val used = readToday()
        when (val verdict = ImageGenerationQuota.evaluate(requested, runImagesSoFar, used)) {
            is ImageGenerationQuota.Verdict.Allowed -> {
                context.dataStore.edit { preferences ->
                    preferences[DAY_KEY] = today
                    preferences[COUNT_KEY] = used + verdict.granted
                }
                verdict
            }
            is ImageGenerationQuota.Verdict.Rejected -> verdict
        }
    }

    /** A stale day key means the counter belongs to a previous day and reads as 0. */
    private suspend fun readToday(): Int {
        val preferences = context.dataStore.data.first()
        return if (preferences[DAY_KEY] == todayKey()) preferences[COUNT_KEY] ?: 0 else 0
    }

    /**
     * Local calendar day, not a millisecond bucket: the cap must roll over at the user's midnight,
     * and [Calendar] avoids depending on `java.time` desugaring.
     */
    private fun todayKey(): String {
        val calendar = Calendar.getInstance()
        return "${calendar.get(Calendar.YEAR)}-" +
            "${calendar.get(Calendar.MONTH) + 1}-" +
            "${calendar.get(Calendar.DAY_OF_MONTH)}"
    }

    private companion object {
        val DAY_KEY = stringPreferencesKey("image_gen_usage_day")
        val COUNT_KEY = intPreferencesKey("image_gen_usage_count")
    }
}
