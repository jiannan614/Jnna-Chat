package uk.jnna.chat.viewmodel

import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.data.ThinkingDialect
import uk.jnna.chat.data.VendorFlavor
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.group.GroupFactCard
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant

/**
 * §6.2 / §8 / D7 / D8 / D15: a member owns its model, its prompts, its temperature, its maxOutput,
 * its thinking level and its search switch — and nothing else of the conversation's request.
 */
class GroupMemberAdmissionTest {

    private val provider: LlmProvider = mockk(relaxed = true)

    private fun baseSnapshot() = testGenerationAdmissionSnapshot(
        conversationId = "conv-1",
        runId = "run-1",
        selectedModelId = "Qwen:qwen-plus",
    ).copy(
        config = GenerationConfig(
            providerName = "Qwen",
            modelId = "qwen-plus",
            apiKey = "conv-key",
            effectiveSystemPrompt = "会话自己的系统提示",
            thinkingEnabled = false,
            thinkingLevel = "low",
            deepseekWebSearchEnabled = false,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            temperature = 0.2f,
            maxTokens = 512,
        ),
        providerInstances = mapOf("Qwen" to provider, "DeepSeek" to provider),
    )

    private fun member(
        id: String = "m1",
        name: String = "张三",
        role: String = "你是张三，产品负责人",
        user: String = "回答控制在三句以内",
        avatar: String? = null,
        temperature: Float = 0.9f,
        maxOutput: Int = 4096,
        thinkingLevel: String = "high",
        webSearch: Boolean = true,
    ) = GroupMemberEntity(
        id = id,
        groupId = "conv-1",
        name = name,
        rolePrompt = role,
        userPrompt = user,
        model = "DeepSeek:deepseek-v4-flash",
        temperature = temperature,
        maxOutput = maxOutput,
        thinkingLevel = thinkingLevel,
        webSearch = webSearch,
        avatarUri = avatar,
        roleLabel = "产品",
        color = 1,
    )

    private fun endpoint(modelId: String = "DeepSeek:deepseek-v4-flash") = GroupMemberEndpoint(
        selectedModelId = modelId,
        providerName = "DeepSeek",
        apiModelId = modelId.substringAfter(':'),
        apiKey = "member-key",
        baseUrl = "https://api.deepseek.com",
    )

    private val trigger = ChatMessage(id = "u1", text = "这轮怎么定", participant = Participant.USER)

    @Test
    fun theMemberOwnsItsModelEndpointPromptsAndCostKnobs() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(),
                endpoint = endpoint(),
                hardRules = listOf("不要提价格"),
                trigger = trigger,
            ),
        )

        val config = admission.snapshot.config
        // Model, provider, key and endpoint come from the member's own model selection.
        assertEquals("DeepSeek", config.providerName)
        assertEquals("deepseek-v4-flash", config.modelId)
        assertEquals("member-key", config.apiKey)
        assertEquals("https://api.deepseek.com", config.baseUrl)
        assertEquals("DeepSeek:deepseek-v4-flash", admission.snapshot.selectedModelId)
        // D7 stability = the member's temperature; D15 maxOutput is per member.
        assertEquals(0.9f, config.temperature!!, 0.0001f)
        assertEquals(4096, config.maxTokens)
        // The member's own thinking level and search switch.
        assertTrue(config.thinkingEnabled)
        assertEquals("high", config.thinkingLevel)
        assertTrue(config.deepseekWebSearchEnabled)
    }

    @Test
    fun theRolePromptReplacesTheConversationSystemPromptInTheSystemPosition() {
        val admission = requireNotNull(
            groupMemberAdmission(base = baseSnapshot(), member = member(), endpoint = endpoint(), trigger = trigger),
        )

        val system = admission.snapshot.config.effectiveSystemPrompt.orEmpty()
        assertTrue(system.startsWith("你是张三，产品负责人"))
        // The conversation's own system prompt is not re-injected: the role prompt *is* this
        // member's system instruction (§8 L1).
        assertFalse(system.contains("会话自己的系统提示"))
    }

    @Test
    fun theUserPromptTravelsAsAnApiOnlyUserTurnAndNeverAsSystemText() {
        val admission = requireNotNull(
            groupMemberAdmission(base = baseSnapshot(), member = member(), endpoint = endpoint(), trigger = trigger),
        )

        assertEquals("回答控制在三句以内", admission.snapshot.config.initialUserPrompt)
        assertFalse(admission.snapshot.config.effectiveSystemPrompt.orEmpty().contains("回答控制在三句以内"))
        assertEquals("回答控制在三句以内", admission.userPrompt)
    }

    @Test
    fun aBlankUserPromptAddsNoExtraTurn() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(user = "   "),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )

        assertNull(admission.snapshot.config.initialUserPrompt)
        assertNull(admission.userPrompt)
    }

    @Test
    fun hardRulesAndFactsRideInTheSystemPosition() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(),
                endpoint = endpoint(),
                hardRules = listOf("必须用中文"),
                facts = listOf(GroupFactCard("f1", GroupFactCard.KIND_DECISION, "采用 A 方案", updatedAt = 1)),
                trigger = trigger,
            ),
        )

        val system = admission.snapshot.config.effectiveSystemPrompt.orEmpty()
        assertTrue(system.contains("【硬性约束】"))
        assertTrue(system.contains("- 必须用中文"))
        assertTrue(system.contains("【群事实·已定】采用 A 方案"))
    }

    @Test
    fun aContinuationMemberGetsATrailingUserTurnSoTheHistoryStaysValid() {
        // Serial fan-out: member 2+ hang under the previous member's reply, so the provider history
        // would end on an assistant turn and be rejected ("history does not end in user/tool
        // input"). The trigger text is re-stated as an API-only user turn.
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(user = ""),
                endpoint = endpoint(),
                trigger = trigger,
                trailingUserPrompt = "这轮怎么定",
            ),
        )

        assertEquals("这轮怎么定", admission.snapshot.config.initialUserPrompt)
        assertEquals("这轮怎么定", admission.userPrompt)
        // The resolver path skips the trailing user turn entirely, so it must not survive here.
        assertNull(admission.snapshot.config.requestResolver)
        assertNull(admission.snapshot.config.promptTemplate)
    }

    @Test
    fun theFirstMemberNeedsNoTrailingTurn() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(user = ""),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )

        assertNull(admission.snapshot.config.initialUserPrompt)
    }

    @Test
    fun thinkingOffIsExpressedByTheMemberLevel() {
        val off = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(thinkingLevel = "off"),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )
        val high = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(thinkingLevel = "high"),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )

        assertFalse(off.snapshot.config.thinkingEnabled)
        assertTrue(high.snapshot.config.thinkingEnabled)
        assertEquals("high", high.snapshot.config.thinkingLevel)
    }

    @Test
    fun theReplyCarriesTheMembersIdentityForTheMessageHeader() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(name = "张三", avatar = "file:///avatar.png"),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )

        assertEquals("张三", admission.senderName)
        assertEquals("file:///avatar.png", admission.senderAvatar)
    }

    @Test
    fun aMemberWithoutAnAvatarCarriesNoAvatarSoTheHeaderFallsBackToNameOnly() {
        val admission = requireNotNull(
            groupMemberAdmission(
                base = baseSnapshot(),
                member = member(avatar = "   "),
                endpoint = endpoint(),
                trigger = trigger,
            ),
        )

        assertNull(admission.senderAvatar)
    }

    @Test
    fun aMemberWhoseProviderWasDeletedIsSkippedInsteadOfCrashingTheTurn() {
        val admission = groupMemberAdmission(
            base = baseSnapshot(),
            member = member(),
            endpoint = endpoint("Kimi:kimi-k3").copy(providerName = "Kimi"),
            trigger = trigger,
        )

        assertNull(admission)
    }

    @Test
    fun theConversationIdentityAndRunArePreservedSoTheReplyLandsInTheSameTurn() {
        val base = baseSnapshot()
        val admission = requireNotNull(
            groupMemberAdmission(base = base, member = member(), endpoint = endpoint(), trigger = trigger),
        )

        assertEquals("conv-1", admission.snapshot.conversationId)
        assertEquals("run-1", admission.snapshot.runId)
        assertEquals(base.context.conversationId, admission.snapshot.context.conversationId)
        // The frozen provider map is carried over untouched.
        assertEquals(base.providerInstances.keys, admission.snapshot.providerInstances.keys)
    }

    @Test
    fun theMemberOwnsItsVendorFlavorAndThinkingDialectInsteadOfTheConversations() {
        // Regression: the conversation is pinned to Qwen (explicit flavor wins over URL/model
        // inference). A DeepSeek member must not inherit that pin, or its hosted search tool is
        // never declared and the search switch silently does nothing for member 2..N.
        val base = baseSnapshot().let { snap ->
            snap.copy(
                config = snap.config.copy(
                    vendorFlavor = VendorFlavor.QWEN,
                    thinkingDialect = ThinkingDialect.ENABLE_THINKING,
                ),
            )
        }
        val admission = requireNotNull(
            groupMemberAdmission(
                base = base,
                member = member(),
                endpoint = endpoint().copy(
                    vendorFlavor = VendorFlavor.DEEPSEEK,
                    thinkingDialect = ThinkingDialect.THINKING_OBJECT,
                ),
                trigger = trigger,
            ),
        )

        assertEquals(VendorFlavor.DEEPSEEK, admission.snapshot.config.vendorFlavor)
        assertEquals(ThinkingDialect.THINKING_OBJECT, admission.snapshot.config.thinkingDialect)
    }

    @Test
    fun unpinnedMemberDialectsStayAutoSoTheEndpointInfersThemPerRequest() {
        val base = baseSnapshot().let { snap ->
            snap.copy(config = snap.config.copy(vendorFlavor = VendorFlavor.QWEN))
        }
        val admission = requireNotNull(
            groupMemberAdmission(base = base, member = member(), endpoint = endpoint(), trigger = trigger),
        )

        // AUTO lets the builder infer from the member's own baseUrl/modelId.
        assertEquals(VendorFlavor.AUTO, admission.snapshot.config.vendorFlavor)
        assertEquals(ThinkingDialect.AUTO, admission.snapshot.config.thinkingDialect)
    }
}
