package uk.jnna.chat.group

import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant

/**
 * The five layers of one group request, in the immutable order of §8.
 *
 * L1 and L2 sit in the system position, L4 follows them there (it is group data, not something the
 * user said), L3 is the recent original turns and L5 is this turn's trigger message plus the
 * member's own user prompt. The layer list is kept explicitly so a test — and a future reader — can
 * assert the order instead of inferring it from concatenated prose.
 */
enum class GroupContextLayer {
    L1_ROLE,
    L2_HARD_RULES,
    L3_RECENT_TURNS,
    L4_FACTS_AND_MEMORY,
    L5_TRIGGER,
}

/**
 * One member's assembled request (§8 + §9.3).
 *
 * [systemText] is the request's `system` position, built from L1 + L2 + L4 in that order.
 * [messages] is L3 followed by L5: the trigger message, then the member's user prompt as one extra
 * user message (D8) — never merged into the system text and never dropped into L3.
 */
data class GroupContextPackage(
    val layers: List<GroupContextLayer>,
    val systemText: String,
    val messages: List<ChatMessage>,
    /** The last message is always the member's user prompt when one is configured. */
    val userPromptMessage: ChatMessage?,
)

/**
 * Builds the context for one group member (§8, §9.3).
 *
 * Two guarantees the owner froze:
 *  - **L2 is never compressed.** Hard-rule messages stay verbatim even when the recent window is
 *    trimmed to nothing, which is why the caller passes them separately from [recentMessages].
 *  - **The two prompts stay separate** (D8): [GroupMemberEntity.rolePrompt] is the system position;
 *    [GroupMemberEntity.userPrompt] is one user message inside the conversation.
 *
 * `recentMessages` arrives already windowed (L3 滑动窗口) — this assembler does not pick the window,
 * because the window size interacts with the token budget owned by the request builder.
 */
object GroupContextAssembler {

    /** Layer order is fixed; tests assert this list rather than a rendered string. */
    val LAYER_ORDER: List<GroupContextLayer> = listOf(
        GroupContextLayer.L1_ROLE,
        GroupContextLayer.L2_HARD_RULES,
        GroupContextLayer.L3_RECENT_TURNS,
        GroupContextLayer.L4_FACTS_AND_MEMORY,
        GroupContextLayer.L5_TRIGGER,
    )

    fun assemble(
        member: GroupMemberEntity,
        trigger: ChatMessage,
        recentMessages: List<ChatMessage> = emptyList(),
        hardRules: List<String> = emptyList(),
        facts: List<GroupFactCard> = emptyList(),
        groupMemory: String? = null,
    ): GroupContextPackage {
        // L1 must always say who is speaking. An empty role prompt used to leave the member with no
        // identity at all, and the model answered as a generic assistant ("就我一个").
        val role = member.rolePrompt.trim().ifBlank {
            buildString {
                append("你是").append(member.name)
                if (member.roleLabel.isNotBlank()) append("（").append(member.roleLabel).append("）")
            }
        }
        val rules = hardRules.map { it.trim() }.filter { it.isNotEmpty() }
        val factBlock = factsSection(facts)
        val memoryBlock = groupMemory?.trim()?.takeIf { it.isNotEmpty() }

        val systemSections = buildList {
            if (role.isNotEmpty()) add(role)
            if (rules.isNotEmpty()) {
                add("【硬性约束】\n" + rules.joinToString("\n") { "- $it" })
            }
            if (factBlock != null) add(factBlock)
            if (memoryBlock != null) add(memoryBlock)
        }

        val userPrompt = member.userPrompt.trim()
        val userPromptMessage = userPrompt.takeIf { it.isNotEmpty() }?.let { text ->
            ChatMessage(
                text = text,
                participant = Participant.USER,
                senderName = null,
            )
        }

        return GroupContextPackage(
            layers = LAYER_ORDER,
            systemText = systemSections.joinToString("\n\n"),
            messages = recentMessages + trigger + listOfNotNull(userPromptMessage),
            userPromptMessage = userPromptMessage,
        )
    }

    /** L4's fact-card half; the memory half is the existing injected memory section, verbatim. */
    private fun factsSection(facts: List<GroupFactCard>): String? {
        if (facts.isEmpty()) return null
        val lines = facts
            .filter { it.conclusion.isNotBlank() }
            .sortedBy { it.updatedAt }
            .map { fact ->
                val label = when (fact.kind) {
                    GroupFactCard.KIND_DECISION -> "已定"
                    GroupFactCard.KIND_PROGRESS -> "进度"
                    else -> "记录"
                }
                "- [$label] ${fact.conclusion.trim()}"
            }
        if (lines.isEmpty()) return null
        return "【群事实】\n" + lines.joinToString("\n")
    }
}
