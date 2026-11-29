package uk.jnna.chat.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * §6.4 事实卡落库（主人 2026-11-28 决定：新建表，DB 升 v42）。
 *
 * One row per conclusion the group should remember without replaying the thread. `kind` is
 * `decision` (kept until superseded by a newer decision on the same subject) or `progress`
 * (overwritten by the newest card). `sourceMsgIds` keeps the cold original traceable — the original
 * message is never deleted or rewritten (§8 原文冷存永不删).
 *
 * `id` is deterministic (`<groupId>|<kind>|<subject>`) so a progress update **replaces** rather than
 * duplicates, which is what §8's 「事实卡覆盖更新」 requires.
 */
@Entity(
    tableName = "group_fact_cards",
    indices = [Index(value = ["groupId"])],
    foreignKeys = [
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GroupFactCardEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    /** `decision` or `progress` ([uk.jnna.chat.group.GroupFactCard]). */
    val kind: String,
    val conclusion: String,
    /** JSON array of entity strings. */
    val entitiesJson: String = "[]",
    /** JSON array of source message ids. */
    val sourceMsgIdsJson: String = "[]",
    val updatedAt: Long,
)

@Dao
interface GroupFactCardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(card: GroupFactCardEntity)

    @Query("SELECT * FROM group_fact_cards WHERE groupId = :groupId ORDER BY updatedAt ASC")
    suspend fun cards(groupId: String): List<GroupFactCardEntity>

    @Query("SELECT * FROM group_fact_cards WHERE groupId = :groupId ORDER BY updatedAt ASC")
    fun observeCards(groupId: String): Flow<List<GroupFactCardEntity>>

    @Query("DELETE FROM group_fact_cards WHERE groupId = :groupId")
    suspend fun deleteByGroup(groupId: String)

    @Query("DELETE FROM group_fact_cards")
    suspend fun clearAll()
}
