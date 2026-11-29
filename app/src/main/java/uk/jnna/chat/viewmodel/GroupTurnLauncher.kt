package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.group.GroupMemberLaunch
import uk.jnna.chat.group.GroupMemberLaunchRequest
import uk.jnna.chat.group.GroupTurnDriver
import uk.jnna.chat.group.GroupTurnResult
import uk.jnna.chat.model.Participant
import uk.jnna.chat.util.DebugLog

/**
 * §9.3 串行扇出：成员 1 由普通发送链生成，这里接上成员 2..N。
 *
 * Member 1 already ran through `MessageGenerationController.sendMessage` with its own admission
 * snapshot, so its reply is the conversation's primary generation and Stop/queue semantics are
 * untouched. This class only continues the turn: wait for member 1 to settle, find its reply under
 * [completeGroupTurn]'s `userMessageId`, then let [GroupTurnDriver] call the rest one at a time
 * (the owner's 2026-11-28 choice: 串行，后发言可见前者).
 *
 * Kept out of [MessageGenerationController] because that file is at its 800-line budget and this is
 * an independent concern: it owns no mailbox state, it borrows the continuation launcher.
 */
internal class GroupTurnLauncher(
    private val conversations: ConversationRepository,
    private val registry: ConversationStateRegistry,
    private val continuation: () -> StandardGenerationContinuationLauncher,
) {
    suspend fun completeGroupTurn(
        conversationId: String,
        userMessageId: String,
        remaining: List<GroupMemberAdmission>,
    ): GroupTurnResult {
        if (remaining.isEmpty()) return GroupTurnResult(emptyList(), 0, false)
        val state = registry.getOrCreate(conversationId)
        // Member 1's generation owns the slot; wait for it to settle before chaining.
        state.awaitSendAvailable()
        val firstReplyId = conversations.getLastMessageForConversation(conversationId)
            ?.takeIf { it.participant == Participant.MODEL && it.parentId == userMessageId }
            ?.id
        val driver = GroupTurnDriver(
            launcher = { request -> launchMember(request, state) },
            log = { line -> DebugLog.d("GroupTurn", line) },
        )
        return driver.drive(conversationId, firstReplyId ?: userMessageId, remaining)
    }

    /** One member's continuation: await its terminal state so the next member sees this reply. */
    private suspend fun launchMember(
        request: GroupMemberLaunchRequest,
        state: ConversationGenerationState,
    ): GroupMemberLaunch? {
        val launch = continuation().launch(
            StandardGenerationContinuationRequest(
                conversationId = request.conversationId,
                parentMessageId = request.parentMessageId,
                snapshot = request.admission.snapshot,
                touchConversationOnAdmission = true,
                senderName = request.admission.senderName,
                senderAvatar = request.admission.senderAvatar,
            ),
            state,
        ) ?: return null
        return GroupMemberLaunch(launch.modelMessageId) {
            launch.started.await()
            launch.job.join()
        }
    }
}
