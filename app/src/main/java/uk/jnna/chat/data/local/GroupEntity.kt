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
 * A group chat.
 *
 * 群聊本身就是一个会话：`id` **就是**会话 id，
 * 没有第二个关联字段。历史抽屉里靠「这个 id 在 groups 里存在」判断该行是群聊并换图标（§10），
 * 记忆则直接复用 `scope = conversation:<群 id>`，因此不需要新的记忆表。
 *
 * [listenMode] 是群级选择（§3）：`all` = 全听（默认），`program` = 程序判断。
 */
@Entity(
    tableName = "groups",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** `all` or `program`; [LISTEN_ALL] is the documented default. */
    val listenMode: String = LISTEN_ALL,
    val createdAt: Long,
    /** Group overhaul §2.4: group avatar; null means the row renders as name only. */
    val avatarUri: String? = null,
    /**
     * Group overhaul §2.4 / §5.2: the **group-level** image model. Null means the whole image feature is
     * invisible in this group — no entry in the UI and no `<image_protocol>` in any member's prompt
     * (§10.5: it must never fall back to the 1:1 default, that would spend the user's key silently).
     */
    val imageGenModel: String? = null,
    /** Group overhaul §3.3: how many members may draw in one turn. */
    val maxImagesPerTurn: Int = 1,
) {
    companion object {
        const val LISTEN_ALL = "all"
        const val LISTEN_PROGRAM = "program"

        /** Unknown persisted values fall back to the default instead of crashing a list. */
        fun normalizeListenMode(value: String?): String = when (value) {
            LISTEN_PROGRAM -> LISTEN_PROGRAM
            else -> LISTEN_ALL
        }
    }
}

/**
 * One callable model persona inside a group (§6.2).
 *
 * [rolePrompt] goes to the request's `system` position and [userPrompt] becomes one extra user
 * message inside the conversation (D8) — they are two different prompts, never merged.
 * [maxOutput] is per member (D15) because 全听 calls every member and cost is the owner's stated
 * sensitivity (D6/D14). [triggers] are the words 程序判断 mode uses to decide who speaks (§3).
 */
@Entity(
    tableName = "group_members",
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
data class GroupMemberEntity(
    @PrimaryKey val id: String,
    val groupId: String,
    val name: String,
    val rolePrompt: String = "",
    val userPrompt: String = "",
    val model: String,
    val temperature: Float,
    val maxOutput: Int,
    val thinkingLevel: String,
    val webSearch: Boolean = false,
    /** Custom avatar; null means the member is rendered as name + message only (§11). */
    val avatarUri: String? = null,
    val roleLabel: String = "",
    val color: Int,
    val triggers: List<String> = emptyList(),
    /**
     * Group overhaul §2.2: display and speaking order. Existing rows keep 0 and fall back to `rowid`,
     * which is monotonically increasing and never reused — so an un-backfilled group keeps exactly
     * the order it has today (§10.2).
     */
    val sortOrder: Int = 0,
    /** Group overhaul §5.2: whether this member may ask for images. Off by default; costs money. */
    val imageGeneration: Boolean = false,
)

@Dao
interface GroupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: GroupEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMember(member: GroupMemberEntity)

    @Query("SELECT * FROM groups WHERE id = :conversationId")
    suspend fun group(conversationId: String): GroupEntity?

    @Query("SELECT * FROM groups WHERE id = :conversationId")
    fun observeGroup(conversationId: String): Flow<GroupEntity?>

    /** Every group id in one read; the drawer uses it to pick the row icon (§10). */
    @Query("SELECT id FROM groups")
    fun observeGroupIds(): Flow<List<String>>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY sortOrder ASC, rowid ASC")
    suspend fun members(groupId: String): List<GroupMemberEntity>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY sortOrder ASC, rowid ASC")
    fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>>

    /** Every member of every group: the memory page maps `memories.source` to a role name (§4). */
    @Query("SELECT * FROM group_members ORDER BY sortOrder ASC, rowid ASC")
    fun observeAllMembers(): Flow<List<GroupMemberEntity>>

    @Query("DELETE FROM group_members WHERE id = :memberId AND groupId = :groupId")
    suspend fun deleteMember(memberId: String, groupId: String)

    @Query("DELETE FROM groups WHERE id = :conversationId")
    suspend fun deleteGroup(conversationId: String)
}
