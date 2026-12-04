package uk.jnna.chat.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One field of the global user profile: structured, fixed-key, resident across conversations.
 *
 * The key set is a closed whitelist ([UserProfileKeys]) — the model may overwrite a field's value
 * but can never invent or remove keys. Rendering walks the whitelist in its fixed order and skips
 * empty fields, so the injected block is byte-stable and the prompt-cache prefix survives.
 */
@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val key: String,
    val content: String,
    val updatedAt: Long,
    /**
     * Append-import conflict version (数据控制): an imported value for an existing field with
     * different content is parked here instead of silently overwriting [content]. The read path
     * injects both versions and asks the user which to keep; a `set` upsert (REPLACE) or a manual
     * save clears it naturally.
     */
    val altContent: String? = null,
    val altUpdatedAt: Long? = null,
)

/** The four profile fields, in injection order. Order is part of the cache-prefix contract. */
internal object UserProfileKeys {
    const val IDENTITY = "identity"
    const val PREFERENCES = "preferences"
    const val TECH_STACK = "tech_stack"
    const val ONGOING = "ongoing"

    val ORDERED = listOf(IDENTITY, PREFERENCES, TECH_STACK, ONGOING)

    fun isWhitelisted(key: String): Boolean = key in ORDERED
}

@Dao
interface UserProfileDao {
    /** Injection read; ordering is applied in code via [UserProfileKeys.ORDERED]. */
    @Query("SELECT * FROM user_profile")
    suspend fun allRows(): List<UserProfileEntity>

    /** Settings page: live view of every field. */
    @Query("SELECT * FROM user_profile")
    fun observeAll(): Flow<List<UserProfileEntity>>

    /** `set` is an upsert: the whitelist guarantees the key already has a defined meaning. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: UserProfileEntity)

    /** Manual clear from settings; the model has no delete op for profile fields. */
    @Query("DELETE FROM user_profile WHERE `key` = :key")
    suspend fun clear(key: String): Int

    @Query("SELECT content FROM user_profile WHERE `key` = :key")
    suspend fun contentByKey(key: String): String?

    /** Append-import: park the conflicting imported value without touching the live field. */
    @Query("UPDATE user_profile SET altContent = :alt, altUpdatedAt = :at WHERE `key` = :key")
    suspend fun setAlt(key: String, alt: String, at: Long): Int

    /** Resolution/overwrite: drop the parked version. */
    @Query("UPDATE user_profile SET altContent = NULL, altUpdatedAt = NULL WHERE `key` = :key")
    suspend fun clearAlt(key: String): Int
}