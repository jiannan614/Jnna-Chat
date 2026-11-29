package uk.jnna.chat.viewmodel

import uk.jnna.chat.data.local.GroupDao
import uk.jnna.chat.data.repository.SettingsRepository
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.group.GroupFactCard
import uk.jnna.chat.group.GroupRoute
import uk.jnna.chat.group.GroupRouter
import uk.jnna.chat.group.GroupTurnResult
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.util.DebugLog

/**
 * What one group send turns into: the member that answers first (through the ordinary send path)
 * and the members the serial driver calls afterwards (§9.2 + §9.3).
 *
 * `null` from [ChatGroupTurnCoordinator.plan] means "not a group, or nobody was routed" — the send
 * then behaves exactly as a 1:1 chat.
 */
/** What one group send resolves to: who answers first, and the serial tail. */
internal data class GroupSendChoice(
    val first: GroupMemberAdmission,
    val plan: GroupSendPlan?,
)

internal data class GroupSendPlan(
    val first: GroupMemberAdmission,
    val remaining: List<GroupMemberAdmission>,
    val route: GroupRoute,
)

/**
 * Turns a group send into [GroupSendPlan]s and drives the tail of the turn.
 *
 * The coordinator is the only place that knows both sides: the group tables (which members exist,
 * which mode the group listens in) and the provider registry (what a member's model id actually
 * points at). Everything it decides is documented in the frozen specification:
 *
 *  - routing → [GroupRouter] (§3);
 *  - per-member request → [groupMemberAdmission] (§6.2, §8, D7/D8/D15);
 *  - the tail → [GroupTurnLauncher] (§9.3, serial per the owner's 2026-11-28 choice).
 *
 * A member whose provider no longer exists resolves to no admission and is dropped here, so the
 * turn never fails because one persona was misconfigured. [hardRules] and [facts] are supplied by
 * the caller: tag storage (P1) and fact storage (P6) own them, and this class must not invent them.
 */
internal class ChatGroupTurnCoordinator(
    private val groupDao: () -> GroupDao?,
    private val factDao: () -> uk.jnna.chat.data.local.GroupFactCardDao? = { null },
    private val providers: ProviderRegistry,
    private val settings: SettingsRepository,
    private val turnLauncher: () -> GroupTurnLauncher,
    private val toChatMessage: (uk.jnna.chat.data.local.MessageEntity) -> uk.jnna.chat.model.ChatMessage,
) {
    suspend fun plan(
        conversationId: String,
        text: String,
        base: GenerationAdmissionSnapshot,
        hardRules: List<String> = emptyList(),
    ): GroupSendPlan? {
        val dao = groupDao() ?: return null
        val group = dao.group(conversationId) ?: return null
        val members = dao.members(conversationId)
        if (members.isEmpty()) return null
        val route = GroupRouter.route(text, members, group.listenMode)
        if (route.memberIds.isEmpty()) return null
        // §8 L4: fact cards accumulated by earlier turns ride in the system position.
        val facts = factDao()?.cards(conversationId).orEmpty().map { card ->
            GroupFactCard(
                id = card.id,
                kind = card.kind,
                conclusion = card.conclusion,
                updatedAt = card.updatedAt,
            )
        }
        val trigger = ChatGroupTurnTrigger.of(text)
        val peerNames = members.map { it.name }.filter { it.isNotBlank() }
        val admissions = route.memberIds.mapIndexedNotNull { index, memberId ->
            members.firstOrNull { it.id == memberId }?.let { member ->
                admissionFor(
                    base = base,
                    member = member,
                    trigger = trigger,
                    hardRules = hardRules,
                    facts = facts,
                    // Member 2..N answer after a model turn. The trailing USER turn (1) keeps the
                    // history shape valid and (2) tells this member that the earlier assistant
                    // turns belong to the other members — without that the model reads them as its
                    // own words and answers "群里就我一个".
                    trailingUserPrompt = if (index == 0) {
                        null
                    } else {
                        buildString {
                            append("你是").append(member.name)
                            val peers = peerNames.filter { it != member.name }
                            if (peers.isNotEmpty()) {
                                append("，群里还有：").append(peers.joinToString("、"))
                            }
                            append("。上面 assistant 的发言是其他成员说的，不是你说的。")
                            append("请以").append(member.name).append("的身份回答用户的这条消息：\n")
                            append(text)
                        }
                    },
                )
            }
        }
        if (admissions.isEmpty()) return null
        return GroupSendPlan(
            first = admissions.first(),
            remaining = admissions.drop(1),
            route = route,
        )
    }

    /**
     * The first member's admission, used when the route named nobody.
     *
     * A group must never answer with the conversation's own model: that is indistinguishable from
     * "the member model setting is broken". Returns null when the group has no members at all, and
     * only then does the caller keep the conversation snapshot.
     */
    suspend fun firstMemberAsFallback(
        conversationId: String,
        text: String,
        base: GenerationAdmissionSnapshot,
    ): GroupMemberAdmission? {
        val dao = groupDao() ?: return null
        dao.group(conversationId) ?: return null
        val member = dao.members(conversationId).firstOrNull() ?: return null
        return admissionFor(
            base = base,
            member = member,
            trigger = ChatGroupTurnTrigger.of(text),
            hardRules = emptyList(),
            facts = factDao()?.cards(conversationId).orEmpty().map { card ->
                GroupFactCard(
                    id = card.id,
                    kind = card.kind,
                    conclusion = card.conclusion,
                    updatedAt = card.updatedAt,
                )
            },
            trailingUserPrompt = null,
        )
    }

    /**
     * Resolve one send: the first member (who goes through the ordinary send path) plus the plan for
     * the serial tail. Returns null for a 1:1 chat, where the caller keeps the conversation snapshot.
     *
     * A group never answers with the conversation's own model when the route named nobody — that
     * silently ignores every member's model and looks like "成员模型设置失效". The fallback picks the
     * first member instead, and the decision is logged so a report can be diagnosed.
     */
    suspend fun resolveSend(
        conversationId: String,
        text: String,
        base: GenerationAdmissionSnapshot,
    ): GroupSendChoice? {
        val plan = plan(conversationId = conversationId, text = text, base = base)
        // Every value a "成员模型失效" report needs, in one line: what the member rows hold, what
        // each resolved to, and what the conversation snapshot would have sent instead.
        val rows = groupDao()?.members(conversationId).orEmpty().joinToString("; ") { member ->
            "${member.name}:${member.model}"
        }
        val targets = plan?.route?.memberIds.orEmpty().joinToString("; ")
        DebugLog.d(
            "GroupTurn",
            "plan conv=$conversationId route=${plan?.route?.reason ?: "none"} " +
                "targets=[$targets] members=[$rows] " +
                "conversation=${base.config.providerName}/${base.config.modelId}",
        )
        if (plan != null) return GroupSendChoice(first = plan.first, plan = plan)
        val fallback = firstMemberAsFallback(conversationId, text, base) ?: return null
        DebugLog.w("GroupTurn", "route empty; answering with the first member only")
        return GroupSendChoice(first = fallback, plan = null)
    }

    /** Member 2..N, serial, after member 1's ordinary generation has settled. */
    suspend fun continueAfterFirst(
        conversationId: String,
        userMessageId: String,
        plan: GroupSendPlan,
    ): GroupTurnResult = turnLauncher().completeGroupTurn(
        conversationId = conversationId,
        userMessageId = userMessageId,
        remaining = plan.remaining,
    )

    private fun admissionFor(
        base: GenerationAdmissionSnapshot,
        member: GroupMemberEntity,
        trigger: uk.jnna.chat.model.ChatMessage,
        hardRules: List<String>,
        facts: List<GroupFactCard>,
        trailingUserPrompt: String?,
    ): GroupMemberAdmission? {
        val providerName = providers.providerForModel(member.model)
        val canonical = providers.canonicalModelId(member.model)
        val apiKey = settings.resolveActiveKey(providerName).orEmpty()
        if (apiKey.isBlank() && providerName !in base.providerInstances) {
            DebugLog.w("GroupTurn", "member ${member.name} has no usable endpoint provider=$providerName")
            return null
        }
        return groupMemberAdmission(
            base = base,
            member = member,
            endpoint = GroupMemberEndpoint(
                selectedModelId = canonical,
                providerName = providerName,
                apiModelId = ModelId.parse(canonical).modelName,
                apiKey = apiKey,
                baseUrl = providers.getEffectiveBaseUrl(providerName),
            ),
            hardRules = hardRules,
            facts = facts,
            trigger = trigger,
            trailingUserPrompt = trailingUserPrompt,
        )
    }
}

/**
 * The in-memory trigger message the assembler needs.
 *
 * The real user row is already durable before the fan-out reads it, but the assembler only needs
 * text plus identity, and this avoids a second Room round trip for every member.
 */
internal object ChatGroupTurnTrigger {
    fun of(text: String) = uk.jnna.chat.model.ChatMessage(
        text = text,
        participant = uk.jnna.chat.model.Participant.USER,
    )
}
