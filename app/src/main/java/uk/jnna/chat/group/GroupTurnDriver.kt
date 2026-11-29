package uk.jnna.chat.group

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import uk.jnna.chat.viewmodel.GroupMemberAdmission

/** One member's reply launch, as the driver sees it. */
internal data class GroupMemberLaunchRequest(
    val conversationId: String,
    /** The message this reply hangs under: the user message for the first member, then the
     *  previous member's reply (serial fan-out). */
    val parentMessageId: String,
    val admission: GroupMemberAdmission,
)

/**
 * The result of a completed launch.
 *
 * [awaitSettled] suspends until that generation reaches a terminal state; the driver never starts
 * the next member before the previous one has settled, which is what makes later members able to
 * read the earlier replies (the owner's 2026-11-28 choice: 串行，后发言可见前者).
 */
internal data class GroupMemberLaunch(
    val modelMessageId: String,
    val awaitSettled: suspend () -> Unit,
)

/** Injected so the driver can be tested without generation machinery. */
internal fun interface GroupMemberLauncher {
    suspend fun launch(request: GroupMemberLaunchRequest): GroupMemberLaunch?
}

internal data class GroupTurnResult(
    /** Reply row ids in the order they were produced. */
    val launchedMessageIds: List<String>,
    /** Members that could not be launched (provider gone, slot unavailable). */
    val skipped: Int,
    val cancelled: Boolean,
)

/**
 * Drives one group turn: call the routed members one at a time, chained (D1/§3/§9.3).
 *
 * Why a separate driver: the send path owns exactly one generation per user message, while a group
 * turn produces up to N replies to the same message. Everything identity-related (which members,
 * which model, which prompts) has already been decided by [GroupRouter] and
 * `groupMemberAdmission`; this class owns only the order, the parent chain and the failure policy:
 *
 *  - **Serial**: member *n+1* starts only after member *n* has settled, so it sees the earlier
 *    replies through the ordinary conversation history.
 *  - **Chained**: the next parent is the previous reply's id. When a member is skipped, the chain
 *    keeps the last successful reply as the parent rather than abandoning the turn.
 *  - **Cancellation**: once the turn's coroutine is cancelled (Stop), no further member is started.
 *    A cancelled launch is not counted as skipped and never throws out of the driver.
 */
internal class GroupTurnDriver(
    private val launcher: GroupMemberLauncher,
    private val log: (String) -> Unit = {},
) {
    suspend fun drive(
        conversationId: String,
        /** The user message every member's reply descends from (transitively). */
        triggerMessageId: String,
        admissions: List<GroupMemberAdmission>,
    ): GroupTurnResult {
        if (admissions.isEmpty()) {
            return GroupTurnResult(emptyList(), skipped = 0, cancelled = false)
        }
        val launched = mutableListOf<String>()
        var skipped = 0
        var parentId = triggerMessageId
        for (admission in admissions) {
            if (!currentCoroutineContext().isActive) {
                return GroupTurnResult(launched, skipped, cancelled = true)
            }
            val request = GroupMemberLaunchRequest(
                conversationId = conversationId,
                parentMessageId = parentId,
                admission = admission,
            )
            val launch = try {
                launcher.launch(request)
            } catch (_: CancellationException) {
                return GroupTurnResult(launched, skipped, cancelled = true)
            } catch (error: Exception) {
                // One member's launch failure must not abandon the rest of the turn.
                log(
                    "group member launch failed name=${admission.senderName} " +
                        "error=${error.javaClass.simpleName}",
                )
                null
            }
            if (launch == null) {
                skipped++
                log("group member skipped name=${admission.senderName} parent=$parentId")
                continue
            }
            try {
                launch.awaitSettled()
            } catch (_: CancellationException) {
                return GroupTurnResult(launched, skipped, cancelled = true)
            }
            launched += launch.modelMessageId
            parentId = launch.modelMessageId
        }
        return GroupTurnResult(launched, skipped, cancelled = false)
    }
}
