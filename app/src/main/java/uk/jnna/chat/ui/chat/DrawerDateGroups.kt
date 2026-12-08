package uk.jnna.chat.ui.chat

import uk.jnna.chat.R
import uk.jnna.chat.model.ChatConversation

internal const val DRAWER_SECTION_PINNED = "section:pinned"
internal const val DRAWER_SECTION_TODAY = "section:today"
internal const val DRAWER_SECTION_YESTERDAY = "section:yesterday"
internal const val DRAWER_SECTION_LAST_WEEK = "section:last_week"
internal const val DRAWER_SECTION_LAST_MONTH = "section:last_month"
internal const val DRAWER_SECTION_OLDER = "section:older"
internal const val DRAWER_SECTION_ARCHIVED = "section:archived"

private val DrawerDateBucketOrder = listOf(
    DRAWER_SECTION_TODAY,
    DRAWER_SECTION_YESTERDAY,
    DRAWER_SECTION_LAST_WEEK,
    DRAWER_SECTION_LAST_MONTH,
    DRAWER_SECTION_OLDER,
)

/**
 * Which recency heading a conversation belongs under.
 *
 * Calendar days, not elapsed hours: a conversation from 23:50 last night belongs to "yesterday"
 * at 00:10, which is what a person reading the list expects. Anything the mapping could not date
 * (older installs, imported rows) falls into the last bucket instead of disappearing.
 */
internal fun drawerDateBucketKey(lastUpdated: Long, now: Long): String {
    if (lastUpdated <= 0L) return DRAWER_SECTION_OLDER
    val zone = java.time.ZoneId.systemDefault()
    val then = java.time.Instant.ofEpochMilli(lastUpdated).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = java.time.temporal.ChronoUnit.DAYS.between(then, today)
    return when {
        days <= 0L -> DRAWER_SECTION_TODAY
        days == 1L -> DRAWER_SECTION_YESTERDAY
        days <= 7L -> DRAWER_SECTION_LAST_WEEK
        days <= 30L -> DRAWER_SECTION_LAST_MONTH
        else -> DRAWER_SECTION_OLDER
    }
}

@androidx.annotation.StringRes
internal fun drawerSectionLabelRes(key: String): Int = when (key) {
    DRAWER_SECTION_PINNED -> R.string.pinned_conversations
    DRAWER_SECTION_TODAY -> R.string.drawer_today
    DRAWER_SECTION_YESTERDAY -> R.string.drawer_yesterday
    DRAWER_SECTION_LAST_WEEK -> R.string.drawer_last_week
    DRAWER_SECTION_LAST_MONTH -> R.string.drawer_last_month
    DRAWER_SECTION_ARCHIVED -> R.string.archived_conversations
    else -> R.string.drawer_older
}

/**
 * Flattened list keys: the 归档 section first, then pinned, then one heading per recency bucket
 * that has conversations.
 *
 * The drawer used to be one undifferentiated list under a single "Conversations" heading, which
 * made a conversation from three weeks ago sit pixel-adjacent to one from this morning. Archived
 * rows keep their list order (`lastUpdated` is never touched by archiving) and are deliberately
 * not bucketed by date: the section is a drawer of its own, not part of the recency timeline.
 *
 * §18: it leads the list. An archive the user cannot find is an archive that does not exist, and
 * the bottom of a long drawer is exactly where it used to disappear.
 */
internal fun drawerConversationKeys(
    conversations: List<ChatConversation>,
    now: Long = System.currentTimeMillis(),
): List<String> {
    val (archived, visible) = conversations.partition { it.isArchived }
    val (pinned, ordinary) = visible.partition { it.isPinned }
    return buildList {
        if (archived.isNotEmpty()) {
            add(DRAWER_SECTION_ARCHIVED)
            archived.forEach { add("conversation:${it.id}") }
        }
        if (pinned.isNotEmpty()) {
            add(DRAWER_SECTION_PINNED)
            pinned.forEach { add("conversation:${it.id}") }
        }
        val buckets = LinkedHashMap<String, MutableList<String>>()
        ordinary.forEach { conversation ->
            buckets.getOrPut(drawerDateBucketKey(conversation.lastUpdated, now)) { mutableListOf() }
                .add("conversation:${conversation.id}")
        }
        DrawerDateBucketOrder.forEach { bucket ->
            val ids = buckets[bucket] ?: return@forEach
            add(bucket)
            addAll(ids)
        }
    }
}
