package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.DomesticRequestAdapter
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.group.GroupContextAssembler
import uk.jnna.chat.group.GroupFactCard

/**
 * Where a member's model lives, resolved by the registry before assembling the request.
 *
 * Kept separate from [GroupMemberAdmission] so the projection stays pure: provider lookup, key
 * lookup and endpoint resolution all happen in the caller, and this file only decides which fields
 * of the request a member owns.
 */
internal data class GroupMemberEndpoint(
    /** Prefixed model identity persisted on the MODEL row (`providerId:model`). */
    val selectedModelId: String,
    val providerName: String,
    /** Bare model id sent on the wire (`ProviderConfig.modelId`). */
    val apiModelId: String,
    val apiKey: String,
    val baseUrl: String?,
    /**
     * The member provider's own pinned dialects, resolved by the caller exactly like
     * `GenerationRequestBuilder` does for a 1:1 request. They must NOT be inherited from the
     * conversation snapshot: an explicit flavor wins over URL/model inference, so a conversation
     * pinned to one vendor would otherwise silence (or mis-wire) another vendor member's web
     * search and thinking fields.
     */
    val vendorFlavor: VendorFlavor = VendorFlavor.AUTO,
    val thinkingDialect: ThinkingDialect = ThinkingDialect.AUTO,
)

/**
 * One member's admission: the request snapshot plus the identity its reply row must carry.
 *
 * [userPrompt] is the member's own user prompt (D8). It travels as
 * `GenerationConfig.initialUserPrompt` — the API-only user turn appended to the provider request —
 * so it can never leak into the stored conversation text, which is exactly the "夹进对话但不落库"
 * distinction the specification draws between the two prompts.
 */
internal data class GroupMemberAdmission(
    val snapshot: GenerationAdmissionSnapshot,
    val senderName: String,
    val senderAvatar: String?,
    val userPrompt: String?,
)

/**
 * Turns the conversation's admission snapshot into one member's (§6.2, §8, D7/D8/D15).
 *
 * A member owns exactly these request fields:
 *  - model / provider / key / endpoint → from [endpoint];
 *  - system position → the assembled L1 + L2 (+ L4 facts); the conversation's own system prompt is
 *    not re-injected, because the role prompt *is* this member's system instruction (§8 L1);
 *  - `temperature` → the member's own stability knob (D7);
 *  - `maxTokens` → the member's own `maxOutput` (D15);
 *  - thinking → on, at the member's level (the member model has no separate on/off field);
 *  - web search → the member's own switch;
 *  - one extra USER turn → the member's user prompt (D8).
 *
 * The group memory section is rendered by the coordinator through [MemoryPromptSection] in group
 * mode (去污染 §3.3: recorder clauses + ownership/provenance notices) and handed in as [memory];
 * this function appends it to the assembled system text and freezes its ref maps on the config.
 * [GroupContextAssembler] still accepts a raw `groupMemory` string because the assembler is also
 * the grammar for a caller that has no memory pipeline.
 *
 * Returns null when the member's provider is no longer registered — a deleted provider must not
 * crash the turn; the caller logs and skips that member.
 */
internal fun groupMemberAdmission(
    base: GenerationAdmissionSnapshot,
    member: GroupMemberEntity,
    endpoint: GroupMemberEndpoint,
    hardRules: List<String> = emptyList(),
    facts: List<GroupFactCard> = emptyList(),
    trigger: uk.jnna.chat.model.ChatMessage,
    recentMessages: List<uk.jnna.chat.model.ChatMessage> = emptyList(),
    /**
     * A trailing USER turn for members that answer *after* another member (serial fan-out).
     *
     * The provider validator (and Qwen's endpoint) require the history to end in user/tool input.
     * Member 1 hangs under the user message, so its history already ends correctly; member 2..N hang
     * under the previous member's reply, so their history would end on an assistant turn and be
     * rejected before the request is even sent. Re-stating the user's message as an API-only user
     * turn fixes the shape without adding a visible message to the transcript.
     */
    trailingUserPrompt: String? = null,
    /** 去污染 §3.2: the situation card for L2's front, built by the coordinator. */
    situationCard: String? = null,
    /** Group-mode memory injection; null keeps the legacy no-memory-pipeline behavior. */
    memory: MemoryInjection? = null,
    /** 去污染 §3.3: facts-only provenance notice (the memory section renders its own otherwise). */
    factProvenanceNotice: Boolean = false,
    /**
     * Group overhaul §2.1 S2: the two transcription settings the member's **own** model is checked
     * against. Passed in rather than read here so this function stays pure and testable; the
     * coordinator owns the settings repository.
     */
    transcriptionEnabled: Boolean = false,
    transcriptionEnabledModels: Set<String> = emptySet(),
    /**
     * Group overhaul §5.2 / §10.5: the `<image_protocol>` block, or null when this member may not draw
     * this turn. The coordinator decides (group model configured + the member's own switch + the
     * turn budget), so the same switch gates the UI entry and the prompt.
     */
    imageProtocol: String? = null,
    /** Group overhaul §10.6: this turn's group budget, shared by reference across every member. */
    imageQuota: GroupTurnImageQuota? = null,
): GroupMemberAdmission? {
    if (endpoint.providerName !in base.providerInstances) return null
    val trailing = trailingUserPrompt?.trim()?.takeIf { it.isNotEmpty() }
    val assembled = GroupContextAssembler.assemble(
        member = member,
        trigger = trigger,
        recentMessages = recentMessages,
        hardRules = hardRules,
        facts = facts,
        groupMemory = null,
        situationCard = situationCard,
        factProvenanceNotice = factProvenanceNotice,
    )
    // §2.3 F3: concatenate, never `?:`. With `?:` a member that carried its own userPrompt silently
    // dropped the trailing turn, which is what keeps a continuation member's history ending in user
    // input — the request was then rejected before it was ever sent.
    val combinedUserPrompt = listOfNotNull(
        assembled.userPromptMessage?.text?.trim()?.takeIf { it.isNotEmpty() },
        trailing,
    ).joinToString("\n\n").takeIf { it.isNotEmpty() }
    // §3.1: the same capability gate the 1:1 path uses, and it fails **closed** — a member whose
    // model cannot search sends no search switch even if the UI toggle is on.
    val searchSupported = DomesticRequestAdapter.webSearchModelSupported(
        explicit = endpoint.vendorFlavor,
        baseUrl = endpoint.baseUrl,
        modelId = endpoint.apiModelId,
    )
    // §5.2: the protocol rides the memory injection so it lands **after** L4 (facts + memory), which
    // keeps the prompt-cache prefix stable — the block never changes with the conversation.
    val effectiveMemory = when {
        memory != null -> if (imageProtocol == null) memory else memory.copy(imageProtocol = imageProtocol)
        imageProtocol != null -> MemoryInjection.DISABLED.copy(imageProtocol = imageProtocol)
        else -> null
    }
    // §2.1: every field is named on purpose. `GenerationConfig` gives almost everything a default,
    // so a field left out here would *silently* take that default instead of inheriting the
    // conversation — which is exactly how a session's thinking budget used to overwrite a Qwen
    // member's `reasoning_effort` (F2). The behaviour tests pin the fields that matter.
    val memberConfig = GenerationConfig(
        // —— 身份 ——
        providerName = endpoint.providerName,
        modelId = endpoint.apiModelId,
        apiKey = endpoint.apiKey,
        baseUrl = endpoint.baseUrl,
        // —— 提示词 ——
        effectiveSystemPrompt = MemoryPromptSection.applyTo(assembled.systemText, effectiveMemory)
            ?.takeIf { it.isNotBlank() },
        initialUserPrompt = combinedUserPrompt,
        // Groups build the prompt from the member's role prompt, so the conversation's
        // prompt-template resolver must not run: with a resolver the request path skips
        // `projectGenerationInputMessages`, which (a) drops the assembled system prompt and
        // (b) drops the trailing USER turn — and a continuation member's history would then end
        // on an assistant reply and be rejected before sending ("history does not end in
        // user/tool input").
        promptTemplate = null,
        requestResolver = null,
        userPrepend = null,
        userPostpend = null,
        assistantPrepend = null,
        assistantPostpend = null,
        // —— 生成参数 ——
        temperature = member.temperature,
        maxTokens = member.maxOutput,
        // §1-J: the user's window, not a per-model one — the project has no model→window table, and
        // leaving this out would hand the member `ContextBudget.DEFAULT_TOKENS` instead.
        maxContextWindow = base.config.maxContextWindow,
        topP = null,
        frequencyPenalty = null,
        presencePenalty = null,
        // —— 思考 ——
        // 思考档位可以关闭——"off" 就是这个成员的思考开关。
        thinkingEnabled = !member.thinkingLevel.equals("off", ignoreCase = true),
        thinkingLevel = member.thinkingLevel,
        // F2: the conversation's budget must never reach a member. Domestic adapters treat
        // `thinking_budget` and `reasoning_effort` as mutually exclusive.
        thinkingBudgetEnabled = false,
        thinkingBudgetTokens = 0,
        // —— 联网 ——
        deepseekWebSearchEnabled = member.webSearch && searchSupported,
        // —— 方言 ——
        // The wire dialects follow the member's own endpoint, never the conversation's model:
        // search tool declaration and thinking fields are both flavor-keyed downstream.
        vendorFlavor = endpoint.vendorFlavor,
        thinkingDialect = endpoint.thinkingDialect,
        // —— 群专属 ——
        // §1-K: the conversation's low-context switch would make a member silently drop its
        // structured prompt.
        lowContextModeEnabled = false,
        // The group injection is the only one this member saw; the conversation's ref maps address
        // rows that are not in this request, so `update`/`delete` must not be able to reach them.
        memoryInjection = effectiveMemory,
        // §4: group memory records which role saved the fact.
        senderMemberId = member.id,
        // §10.6: the turn budget travels with every member's request, so the bridge can charge it
        // when the reply settles — even for a member that was never told it may draw.
        groupImageQuota = imageQuota,
    )
    val snapshot = base.copy(
        selectedModelId = endpoint.selectedModelId,
        config = memberConfig,
        // §2.1 S2: transcription was decided for the *conversation's* model. Re-decide it for this
        // member's model, or a member whose model is not on the allowlist silently drops its images
        // (and one that is on it never gets transcription at all).
        context = base.context.copy(
            imageTranscriptionEnabled = transcriptionEnabled &&
                transcriptionEnabledModels.contains(endpoint.selectedModelId),
        ),
        // The registry snapshot is frozen at admission and already holds every live provider; a
        // rename mid-turn therefore cannot revoke a member that was routed before it.
        providerInstances = base.providerInstances,
    )
    return GroupMemberAdmission(
        snapshot = snapshot,
        senderName = member.name.trim(),
        senderAvatar = member.avatarUri?.takeIf { it.isNotBlank() },
        userPrompt = combinedUserPrompt,
    )
}
