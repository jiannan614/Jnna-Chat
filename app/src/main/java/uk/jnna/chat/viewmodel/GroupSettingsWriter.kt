package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.local.GroupDao
import uk.jnna.chat.data.local.GroupEntity
import uk.jnna.chat.data.local.GroupMemberEntity

/**
 * Every write the group settings screens perform, in one place.
 *
 * Group overhaul §2.2 / §2.4 / §5.2 added group fields (avatar, image model, per-turn cap, member order),
 * and each one would otherwise have cost a setter on [ChatViewModel] — a file that sits at the
 * 800-line hard limit. The reads stay on the view model (they are one-liners over the DAO); the
 * writes live here, where the ordering rule can be stated once and tested directly.
 */
internal class GroupSettingsWriter(
    private val groupDao: () -> GroupDao,
    /** Renaming a group must also rename the conversation, or the drawer row lies. */
    private val renameConversation: suspend (String, String) -> Unit,
) {
    /**
     * §6.2: create or edit one member.
     *
     * Group overhaul §2.2: a member added now goes to the end of the list. Existing rows keep
     * `sortOrder = 0` and fall back to `rowid`, so "the end" has to be expressed as one more than
     * the highest value in use — otherwise a new member would sort before every old one.
     */
    suspend fun saveMember(member: GroupMemberEntity) {
        val dao = groupDao()
        val current = dao.members(member.groupId)
        val existing = current.firstOrNull { it.id == member.id }
        val resolved = if (existing == null && member.sortOrder == 0) {
            member.copy(sortOrder = (current.maxOfOrNull { it.sortOrder } ?: -1) + 1)
        } else {
            member
        }
        dao.upsertMember(resolved)
    }

    suspend fun deleteMember(memberId: String, groupId: String) {
        groupDao().deleteMember(memberId, groupId)
    }

    /**
     * §2.4 / §5.2: any group-level field the settings page edits (avatar, image model, per-turn
     * image cap). One writer instead of one setter per column, so a new group field never needs a
     * new method on the view model.
     */
    suspend fun update(conversationId: String, edit: (GroupEntity) -> GroupEntity) {
        val dao = groupDao()
        val current = dao.group(conversationId) ?: return
        dao.upsertGroup(edit(current))
    }

    /** §6.1: rename the group. The conversation title follows so the drawer row stays truthful. */
    suspend fun rename(conversationId: String, name: String) {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
        val dao = groupDao()
        val current = dao.group(conversationId) ?: return
        dao.upsertGroup(current.copy(name = trimmed))
        renameConversation(conversationId, trimmed)
    }

    /** §3: the group-level listening mode (全听 / 程序判断). */
    suspend fun setListenMode(conversationId: String, listenMode: String) {
        val dao = groupDao()
        val current = dao.group(conversationId) ?: return
        dao.upsertGroup(current.copy(listenMode = GroupEntity.normalizeListenMode(listenMode)))
    }
}
