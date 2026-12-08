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
    // 去污染 §3.3: the group memory injection is built here (recorder names, conflict pairs)
    // because only the coordinator knows the member roster and the route reason.
    private val memoryDao: () -> uk.jnna.chat.data.local.MemoryDao? = { null },
    private val profileDao: () -> uk.jnna.chat.data.local.UserProfileDao? = { null },
    private val chatDao: () -> uk.jnna.chat.data.local.ChatDao? = { null },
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
        // 去污染 §3.3: each card names its recorder, resolved from the source reply's senderName.
        val facts = factCards(conversationId)
        val memory = buildGroupMemory(conversationId, members)
        val factNotice = facts.isNotEmpty() && !memory.conversationBlockPresent
        // §3.2: the router reason becomes the situation card's trigger way, verbatim per spec.
        val triggerWay = triggerWayOf(route.reason)
        // §3.5 (P2): an @-follow-up with an anaphor inherits the entity from the previous member
        // reply. Pure program extraction; failure degrades to "no resolution line", never an error.
        val triggerText = if (route.reason == uk.jnna.chat.group.GroupRouteReason.ADDRESSED) {
            resolveAnaphora(conversationId, text, members) ?: text
        } else {
            text
        }
        val trigger = ChatGroupTurnTrigger.of(triggerText)
        val peerNames = members.map { it.name }.filter { it.isNotBlank() }
        // §10.5 / §10.6: the turn's image budget is created here and nowhere else — the dispatcher is
        // a process singleton, so a token living there would leak into another conversation. A blank
        // model id means the group has no image model: no protocol, no card, no 1:1 fallback.
        val imageQuota = groupImageQuota(group.imageGenModel, group.maxImagesPerTurn)
        val mayDraw = if (imageQuota.enabled) {
            groupImageMembers(members, route.memberIds, group.maxImagesPerTurn)
        } else {
            emptySet()
        }
        val admissions = route.memberIds.mapIndexedNotNull { index, memberId ->
            members.firstOrNull { it.id == memberId }?.let { member ->
                admissionFor(
                    base = base,
                    member = member,
                    trigger = trigger,
                    hardRules = hardRules,
                    facts = facts,
                    // Member 2..N answer after a model turn. The trailing USER turn (1) keeps the
                    // history shape valid and (2) re-states the trigger for this member — the
                    // labeled transcript already marks every speaker, so the wording no longer
                    // claims the history holds assistant turns.
                    trailingUserPrompt = if (index == 0) {
                        null
                    } else {
                        buildString {
                            append("你是").append(member.name)
                            val peers = peerNames.filter { it != member.name }
                            if (peers.isNotEmpty()) {
                                append("，群里还有：").append(peers.joinToString("、"))
                            }
                            append("。上面群聊历史中各成员的发言属于他们本人，不是你说的。")
                            append("请以").append(member.name).append("的身份回答用户的这条消息：\n")
                            append(text)
                        }
                    },
                    situationCard = uk.jnna.chat.group.GroupTranscript.situationCard(
                        memberName = member.name,
                        triggerWay = triggerWay,
                        peers = peerNames.filter { it != member.name },
                    ),
                    memory = memory,
                    factProvenanceNotice = factNotice,
                    imageProtocol = if (member.id in mayDraw) {
                        MemoryPromptSection.IMAGE_PROTOCOL_TEXT
                    } else {
                        null
                    },
                    imageQuota = imageQuota,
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
     * §10.5 / §10.6: the turn budget for a group, or `null` for a 1:1 chat (which keeps using the
     * global default model). A group **always** gets an object — a blank model id disables image
     * generation for the whole group instead of falling back to the 1:1 default.
     */
    private fun groupImageQuota(imageGenModel: String?, maxImagesPerTurn: Int): GroupTurnImageQuota =
        GroupTurnImageQuota(
            modelId = imageGenModel?.trim().orEmpty(),
            maxPerTurn = maxImagesPerTurn,
        )

    private fun triggerWayOf(reason: uk.jnna.chat.group.GroupRouteReason?): String = when (reason) {
        uk.jnna.chat.group.GroupRouteReason.ADDRESSED -> "用户@你"
        uk.jnna.chat.group.GroupRouteReason.EVERYONE -> "全听模式"
        uk.jnna.chat.group.GroupRouteReason.BODY_MENTIONED -> "程序判断命中"
        else -> "群聊轮转"
    }

    /** Fact cards with the §3.3 recorder resolved from the first source reply's senderName. */
    private suspend fun factCards(conversationId: String): List<GroupFactCard> =
        factDao()?.cards(conversationId).orEmpty().map { card ->
            val sourceIds = runCatching {
                kotlinx.serialization.json.Json.decodeFromString<List<String>>(card.sourceMsgIdsJson)
            }.getOrDefault(emptyList())
            val recorder = sourceIds.firstOrNull()?.let { id ->
                runCatching { chatDao()?.getMessage(id)?.senderName }.getOrNull()
            }?.trim()?.takeIf { it.isNotEmpty() }
            GroupFactCard(
                id = card.id,
                kind = card.kind,
                conclusion = card.conclusion,
                updatedAt = card.updatedAt,
                recorder = recorder,
            )
        }

    /**
     * The group-mode memory injection shared by every member of this turn: conversation rows with
     * recorder clauses, the global layer with the ownership sentence, and any append-import
     * conflict pairs. Disabled memory yields [MemoryInjection.DISABLED] so no stale conversation
     * refs ride a member request.
     */
    private suspend fun buildGroupMemory(
        conversationId: String,
        members: List<GroupMemberEntity>,
    ): MemoryInjection {
        if (!settings.memoryEnabled.value) return MemoryInjection.DISABLED
        val dao = memoryDao() ?: return MemoryInjection.DISABLED
        val sourceNames = members.associate { it.id to it.name.trim() }
        return runCatching {
            MemoryPromptSection.build(
                conversationId = conversationId,
                rows = dao.enabledByScope(uk.jnna.chat.data.local.MemoryScope.of(conversationId)),
                autoWrite = settings.memoryAutoWrite.value,
                profile = profileDao()?.allRows().orEmpty(),
                globalRows = dao.enabledByScope(uk.jnna.chat.data.local.MemoryScope.USER),
                sourceNames = sourceNames,
                groupMode = true,
            )
        }.getOrDefault(MemoryInjection.DISABLED)
    }

    /** §3.5: the trigger text with a resolution line appended, or null when nothing fits. */
    private suspend fun resolveAnaphora(
        conversationId: String,
        text: String,
        members: List<GroupMemberEntity>,
    ): String? = runCatching {
        val marker = uk.jnna.chat.group.GroupTranscript.anaphoraIn(text) ?: return@runCatching null
        // At plan time the new user row is not durable yet, so the last durable message is the
        // previous turn's tail — a member reply when one exists.
        val source = chatDao()?.getLastMessageForConversation(conversationId)
            ?.takeIf { it.participant == uk.jnna.chat.model.Participant.MODEL }
            ?: return@runCatching null
        val sourceName = source.senderName?.trim()?.takeIf { it.isNotEmpty() }
            ?: return@runCatching null
        val tags = uk.jnna.chat.group.GroupTagEngine.tag(
            text = source.text,
            memberNames = members.map { it.name },
            triggers = members.flatMap { it.triggers },
        )
        val entity = (tags.objects + tags.topics).firstOrNull { it.isNotBlank() }
            ?: return@runCatching null
        text + "\n" + uk.jnna.chat.group.GroupTranscript.inheritanceLine(marker, entity, sourceName)
    }.getOrNull()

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
        val group = dao.group(conversationId) ?: return null
        val members = dao.members(conversationId)
        val member = members.firstOrNull() ?: return null
        val memory = buildGroupMemory(conversationId, members)
        val facts = factCards(conversationId)
        // §10.5: the fallback answers as a member of the same group, so it must carry the same
        // "no group image model → nothing is generated" policy as a routed member.
        val imageQuota = groupImageQuota(group.imageGenModel, group.maxImagesPerTurn)
        return admissionFor(
            base = base,
            member = member,
            trigger = ChatGroupTurnTrigger.of(text),
            hardRules = emptyList(),
            facts = facts,
            trailingUserPrompt = null,
            situationCard = uk.jnna.chat.group.GroupTranscript.situationCard(
                memberName = member.name,
                triggerWay = triggerWayOf(null),
                peers = members.map { it.name }.filter { it.isNotBlank() && it != member.name },
            ),
            memory = memory,
            factProvenanceNotice = facts.isNotEmpty() && !memory.conversationBlockPresent,
            imageProtocol = if (imageQuota.enabled && member.imageGeneration) {
                MemoryPromptSection.IMAGE_PROTOCOL_TEXT
            } else {
                null
            },
            imageQuota = imageQuota,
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
        situationCard: String? = null,
        memory: MemoryInjection? = null,
        factProvenanceNotice: Boolean = false,
        imageProtocol: String? = null,
        imageQuota: GroupTurnImageQuota? = null,
    ): GroupMemberAdmission? {
        val providerName = providers.providerForModel(member.model)
        val canonical = providers.canonicalModelId(member.model)
        val apiKey = settings.resolveActiveKey(providerName).orEmpty()
        if (apiKey.isBlank() && providerName !in base.providerInstances) {
            DebugLog.w("GroupTurn", "member ${member.name} has no usable endpoint provider=$providerName")
            return null
        }
        // The member's own provider dialects, resolved exactly like GenerationRequestBuilder does
        // for a 1:1 request. Inheriting the conversation snapshot's pinned flavor would mis-wire
        // (or silently disable) a different vendor member's web search and thinking fields.
        val memberProviderConfig = settings.customProviders.value
            .firstOrNull { it.name == providerName || it.ownsIdentity(providerName) }
        return groupMemberAdmission(
            base = base,
            member = member,
            endpoint = GroupMemberEndpoint(
                selectedModelId = canonical,
                providerName = providerName,
                apiModelId = ModelId.parse(canonical).modelName,
                apiKey = apiKey,
                baseUrl = providers.getEffectiveBaseUrl(providerName),
                vendorFlavor = memberProviderConfig?.vendorFlavor ?: uk.jnna.chat.data.VendorFlavor.AUTO,
                thinkingDialect = memberProviderConfig?.thinkingDialect
                    ?: uk.jnna.chat.data.ThinkingDialect.AUTO,
            ),
            hardRules = hardRules,
            facts = facts,
            trigger = trigger,
            trailingUserPrompt = trailingUserPrompt,
            situationCard = situationCard,
            memory = memory,
            factProvenanceNotice = factProvenanceNotice,
            // §2.1 S2: transcription must be decided against this member's model, not the
            // conversation's. The settings are read here because this is the only place that holds
            // the repository; the decision itself stays inside the pure admission function.
            transcriptionEnabled = settings.imageTranscriptionEnabled.value,
            transcriptionEnabledModels = settings.imageTranscriptionEnabledModels.value,
            // §5.2 / §10.5: the group decides who may draw; the prompt and the UI entry read the
            // same two values (`imageGenModel` + the member's own switch).
            imageProtocol = imageProtocol,
            imageQuota = imageQuota,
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
