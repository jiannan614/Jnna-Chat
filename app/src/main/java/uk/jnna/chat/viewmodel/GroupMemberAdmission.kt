package uk.jnna.chat.viewmodel

import uk.jnna.chat.api.LlmProvider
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
 * The group memory section is deliberately **not** rendered here: the existing memory pipeline
 * (`MemoryPromptSection`) already injects it into whatever system prompt the request carries, and
 * rendering it twice would duplicate the `[n]` numbering. [GroupContextAssembler] still accepts it
 * because the assembler is also the grammar for a caller that has no memory pipeline.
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
): GroupMemberAdmission? {
    if (endpoint.providerName !in base.providerInstances) return null
    val trailing = trailingUserPrompt?.trim()?.takeIf { it.isNotEmpty() }
    val context = GroupContextAssembler.assemble(
        member = member,
        trigger = trigger,
        recentMessages = recentMessages,
        hardRules = hardRules,
        facts = facts,
        groupMemory = null,
    )
    val memberConfig = base.config.copy(
        providerName = endpoint.providerName,
        modelId = endpoint.apiModelId,
        apiKey = endpoint.apiKey,
        baseUrl = endpoint.baseUrl,
        effectiveSystemPrompt = context.systemText.takeIf { it.isNotBlank() },
        initialUserPrompt = context.userPromptMessage?.text ?: trailing,
        temperature = member.temperature,
        maxTokens = member.maxOutput,
        // §6.2 修订（主人 2026-11-28）：思考档位可以关闭——"off" 就是这个成员的思考开关。
        thinkingEnabled = !member.thinkingLevel.equals("off", ignoreCase = true),
        thinkingLevel = member.thinkingLevel,
        deepseekWebSearchEnabled = member.webSearch,
        // §4: group memory records which role saved the fact.
        senderMemberId = member.id,
        // Groups build the prompt from the member's role prompt, so the conversation's
        // prompt-template resolver must not run: with a resolver the request path skips
        // `projectGenerationInputMessages`, which (a) drops the assembled system prompt and
        // (b) drops the trailing USER turn — and a continuation member's history would then end
        // on an assistant reply and be rejected before sending ("history does not end in
        // user/tool input").
        requestResolver = null,
        promptTemplate = null,
        userPrepend = null,
        userPostpend = null,
        assistantPrepend = null,
        assistantPostpend = null,
    )
    val snapshot = base.copy(
        selectedModelId = endpoint.selectedModelId,
        config = memberConfig,
        // The registry snapshot is frozen at admission and already holds every live provider; a
        // rename mid-turn therefore cannot revoke a member that was routed before it.
        providerInstances = base.providerInstances,
    )
    return GroupMemberAdmission(
        snapshot = snapshot,
        senderName = member.name.trim(),
        senderAvatar = member.avatarUri?.takeIf { it.isNotBlank() },
        userPrompt = context.userPromptMessage?.text ?: trailing,
    )
}
