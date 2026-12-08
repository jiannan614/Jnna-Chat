package uk.jnna.chat.viewmodel

import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.ContextBudget

/**
 * Group overhaul §2.1 / §2.3 / §3.1 / §10.3: a member's request must not inherit the conversation's.
 *
 * `GenerationConfig` gives almost every field a default, so a field the admission forgets to name
 * **silently** takes that default instead of erroring — no compiler help, no runtime warning. These
 * tests therefore assert the individual fields, not "the config is explicit": a generic test cannot
 * fail, because nothing can fail to compile.
 */
class GroupMemberIsolationTest {
    private val provider: LlmProvider = mockk(relaxed = true)

    private fun base(
        thinkingBudgetEnabled: Boolean = true,
        thinkingBudgetTokens: Int = 8_192,
        maxContextWindow: Int = 32_768,
        lowContextModeEnabled: Boolean = true,
        transcriptionEnabled: Boolean = true,
        memoryInjection: MemoryInjection? = null,
    ) = testGenerationAdmissionSnapshot(
        conversationId = "conv-1",
        runId = "run-1",
        selectedModelId = "Qwen:qwen-plus",
        contextWindow = maxContextWindow,
    ).copy(
        config = GenerationConfig(
            providerName = "Qwen",
            modelId = "qwen-plus",
            apiKey = "conv-key",
            effectiveSystemPrompt = "会话自己的系统提示",
            thinkingEnabled = true,
            thinkingLevel = "low",
            thinkingBudgetEnabled = thinkingBudgetEnabled,
            thinkingBudgetTokens = thinkingBudgetTokens,
            lowContextModeEnabled = lowContextModeEnabled,
            maxContextWindow = maxContextWindow,
            topP = 0.9f,
            frequencyPenalty = 0.5f,
            presencePenalty = 0.25f,
            deepseekWebSearchEnabled = true,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            memoryInjection = memoryInjection,
        ),
        context = GenerationContext(
            conversationId = "conv-1",
            imageTranscriptionEnabled = transcriptionEnabled,
        ),
        providerInstances = mapOf("Qwen" to provider, "DeepSeek" to provider),
    )

    private fun member(
        model: String = "DeepSeek:deepseek-v4-flash",
        user: String = "回答控制在三句以内",
        webSearch: Boolean = true,
    ) = GroupMemberEntity(
        id = "m1",
        groupId = "conv-1",
        name = "张三",
        rolePrompt = "你是张三，产品负责人",
        userPrompt = user,
        model = model,
        temperature = 0.9f,
        maxOutput = 4_096,
        thinkingLevel = "high",
        webSearch = webSearch,
        roleLabel = "产品",
        color = 1,
    )

    private fun endpoint(modelId: String = "DeepSeek:deepseek-v4-flash") = GroupMemberEndpoint(
        selectedModelId = modelId,
        providerName = modelId.substringBefore(':'),
        apiModelId = modelId.substringAfter(':'),
        apiKey = "member-key",
        baseUrl = if (modelId.startsWith("Qwen")) {
            "https://dashscope.aliyuncs.com/compatible-mode/v1"
        } else {
            "https://api.deepseek.com"
        },
    )

    private val trigger = ChatMessage(id = "u1", text = "这轮怎么定", participant = Participant.USER)

    private fun admit(
        base: GenerationAdmissionSnapshot = base(),
        member: GroupMemberEntity = member(),
        endpoint: GroupMemberEndpoint = endpoint(),
        trailingUserPrompt: String? = null,
        memory: MemoryInjection? = null,
        transcriptionEnabled: Boolean = false,
        transcriptionEnabledModels: Set<String> = emptySet(),
    ) = requireNotNull(
        groupMemberAdmission(
            base = base,
            member = member,
            endpoint = endpoint,
            trigger = trigger,
            trailingUserPrompt = trailingUserPrompt,
            memory = memory,
            transcriptionEnabled = transcriptionEnabled,
            transcriptionEnabledModels = transcriptionEnabledModels,
        ),
    )

    @Test
    fun `member never inherits the conversation thinking budget`() {
        // F2: domestic adapters treat thinking_budget and reasoning_effort as mutually exclusive, so
        // a session-level budget used to overwrite a Qwen member's档位.
        val config = admit().snapshot.config

        assertFalse(config.thinkingBudgetEnabled)
        assertEquals(0, config.thinkingBudgetTokens)
        assertTrue(config.thinkingEnabled)
        assertEquals("high", config.thinkingLevel)
    }

    @Test
    fun `member keeps the user configured context window`() {
        val config = admit().snapshot.config

        assertEquals(32_768, config.maxContextWindow)
        assertFalse(config.maxContextWindow == ContextBudget.DEFAULT_TOKENS)
    }

    @Test
    fun `member never inherits the conversation low context mode`() {
        assertFalse(admit().snapshot.config.lowContextModeEnabled)
    }

    @Test
    fun `member never inherits the conversation sampling penalties`() {
        val config = admit().snapshot.config

        assertNull(config.topP)
        assertNull(config.frequencyPenalty)
        assertNull(config.presencePenalty)
    }

    @Test
    fun `member never inherits the conversation memory injection`() {
        // The conversation's ref maps address rows this member never saw; keeping them would let a
        // group reply update or delete a 1:1 memory row.
        val base = base(memoryInjection = MemoryInjection.DISABLED.copy(refToRowId = mapOf(1 to "row-1")))

        assertNull(admit(base = base).snapshot.config.memoryInjection)
    }

    @Test
    fun `transcription follows the member model not the conversation model`() {
        // The conversation's model is on the allowlist, the member's is not.
        val off = admit(
            base = base(transcriptionEnabled = true),
            transcriptionEnabled = true,
            transcriptionEnabledModels = setOf("Qwen:qwen-plus"),
        )
        assertFalse(off.snapshot.context.imageTranscriptionEnabled)

        val on = admit(
            base = base(transcriptionEnabled = false),
            transcriptionEnabled = true,
            transcriptionEnabledModels = setOf("DeepSeek:deepseek-v4-flash"),
        )
        assertTrue(on.snapshot.context.imageTranscriptionEnabled)

        // The master switch still wins.
        val masterOff = admit(
            base = base(transcriptionEnabled = true),
            transcriptionEnabled = false,
            transcriptionEnabledModels = setOf("DeepSeek:deepseek-v4-flash"),
        )
        assertFalse(masterOff.snapshot.context.imageTranscriptionEnabled)
    }

    @Test
    fun `web search fails closed when the member model cannot search`() {
        // DeepSeek only searches on its flash models; a pro member's switch must not reach the wire.
        val pro = admit(member = member(model = "DeepSeek:deepseek-v4-pro"), endpoint = endpoint("DeepSeek:deepseek-v4-pro"))
        assertFalse(pro.snapshot.config.deepseekWebSearchEnabled)

        val flash = admit()
        assertTrue(flash.snapshot.config.deepseekWebSearchEnabled)

        // The member's own switch still gates it.
        val switchedOff = admit(member = member(webSearch = false))
        assertFalse(switchedOff.snapshot.config.deepseekWebSearchEnabled)
    }

    @Test
    fun `member user prompt and trailing turn are concatenated not chosen`() {
        // F3: with `?:` the member's own userPrompt silently dropped the trailing turn, which is what
        // keeps a continuation member's history ending in user input.
        val admission = admit(trailingUserPrompt = "请以张三的身份回答用户的这条消息：\n这轮怎么定")

        assertEquals(
            "回答控制在三句以内\n\n请以张三的身份回答用户的这条消息：\n这轮怎么定",
            admission.snapshot.config.initialUserPrompt,
        )
        assertEquals(admission.snapshot.config.initialUserPrompt, admission.userPrompt)
    }

    @Test
    fun `a member without either prompt gets no extra user turn`() {
        val admission = admit(member = member(user = "   "))

        assertNull(admission.snapshot.config.initialUserPrompt)
        assertNull(admission.userPrompt)
    }
}
