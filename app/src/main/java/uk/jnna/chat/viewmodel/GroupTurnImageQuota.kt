package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.local.GroupMemberEntity
import java.util.concurrent.atomic.AtomicInteger

/**
 * Group overhaul §3.3 / §10.4 / §10.6: one group turn's image budget.
 *
 * Three decisions are frozen into this object:
 *
 *  - **It belongs to the coordinator**, created in `plan()` — the only place that knows how many
 *    members speak this turn. The dispatcher is a process-wide singleton (`ImageBridgeHolder`), so a
 *    token stored there would leak across conversations.
 *  - **It is shared by reference** across every member's request of the turn, and members 2..N run in
 *    their own coroutines — hence [AtomicInteger], not a plain counter.
 *  - **A blank [modelId] means the group has no image model** (§10.5): nothing is generated and the
 *    1:1 default is never used, because that would spend the user's key on a model they did not
 *    pick for this group.
 */
class GroupTurnImageQuota(
    /** `GroupEntity.imageGenModel`; blank = the feature is off for this group. */
    val modelId: String,
    maxPerTurn: Int,
    /** §3.3: one member may ask for one image per turn. */
    val maxPerMember: Int = 1,
) {
    private val remaining = AtomicInteger(maxPerTurn.coerceAtLeast(0))

    val enabled: Boolean get() = modelId.isNotBlank()

    /** 先到先得: exactly [maxPerTurn] callers can ever get `true`. */
    fun tryTake(): Boolean = remaining.getAndUpdate { if (it > 0) it - 1 else it } > 0

    fun remaining(): Int = remaining.get()
}

/**
 * Group overhaul §1-I: which routed members may be told they can draw this turn.
 *
 * `plan()` cannot predict which member will actually write `<image_ops>` — that is the model's
 * decision at generation time — so the turn budget is spent by *injecting the protocol*, not by
 * silencing members: the first [maxPerTurn] members (in `sortOrder` order) whose own switch is on
 * are told they may draw, everyone else still answers normally and simply cannot ask for an image.
 *
 * [members] must already be in display order (`GroupDao.members()` returns `sortOrder, rowid`).
 */
internal fun groupImageMembers(
    members: List<GroupMemberEntity>,
    routedMemberIds: List<String>,
    maxPerTurn: Int,
): Set<String> {
    if (maxPerTurn <= 0) return emptySet()
    val routed = routedMemberIds.toSet()
    return members.asSequence()
        .filter { it.id in routed && it.imageGeneration }
        .map { it.id }
        .take(maxPerTurn)
        .toSet()
}
