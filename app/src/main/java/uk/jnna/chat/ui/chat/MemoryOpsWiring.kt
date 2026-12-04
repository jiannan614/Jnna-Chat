package uk.jnna.chat.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import uk.jnna.chat.ui.chat.message.LocalMemoryOpsPresenter
import uk.jnna.chat.ui.chat.message.MemoryOpsPresenter
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.viewmodel.disableMemoryByLayer
import uk.jnna.chat.viewmodel.promoteMemoryToGlobal

/**
 * Publishes the memory card's presenter once, around the message list.
 *
 * The card is rendered inside [uk.jnna.chat.ui.chat.message.AssistantMessageContent], a pure
 * presentation seam that deliberately has no ViewModel. Threading two more parameters through the
 * message list and every row would touch three signatures (both already at their line budget) for
 * one card, so the chat screen — the only place that knows the ViewModel — provides it here
 * instead. Same shape as the package's other service locals (streaming controller, tool images).
 */
@Composable
internal fun ProvideMemoryOps(
    viewModel: ChatViewModel,
    content: @Composable () -> Unit,
) {
    val presenter = remember(viewModel) {
        MemoryOpsPresenter(
            opsFor = viewModel::memoryOpsFor,
            disable = viewModel::disableMemoryByLayer,
            promote = viewModel::promoteMemoryToGlobal,
        )
    }
    // §11: the message header needs the member's role label and colour, which the message row does
    // not store. Publishing them here keeps the message composables free of ViewModel access and
    // costs no extra nesting at the call site.
    val members by viewModel.groupMembers.collectAsState(initial = emptyList())
    val styles = remember(members) {
        members.associate { member ->
            member.name to uk.jnna.chat.ui.chat.message.GroupMemberStyle(
                roleLabel = member.roleLabel,
                color = member.color,
            )
        }
    }
    CompositionLocalProvider(
        LocalMemoryOpsPresenter provides presenter,
        uk.jnna.chat.ui.chat.message.LocalGroupMemberStyles provides styles,
        content = content,
    )
}
