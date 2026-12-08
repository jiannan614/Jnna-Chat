package uk.jnna.chat.viewmodel

import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.data.local.GroupMemberEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Group overhaul Step 3 · §3.3 / §5.2 / §10.4 / §10.5 / §10.6: the turn budget and who is told about it.
 *
 * The three things that can silently go wrong here, all of them money:
 *
 *  - a quota that hands out more slots than it has (members 2..N run concurrently);
 *  - a group without an image model quietly spending the 1:1 default;
 *  - a member that was told it may draw being dropped from the turn (members are never trimmed —
 *    the budget is spent by withholding the protocol, §1-I).
 */
class GroupTurnImageQuotaTest {
    private val provider: LlmProvider = mockk(relaxed = true)

    // ---------------------------------------------------------------- quota

    @Test
    fun `turn budget is first come first served and never overdraws`() {
        val quota = GroupTurnImageQuota("Qwen:wanx", maxPerTurn = 2)
        assertTrue(quota.tryTake())
        assertTrue(quota.tryTake())
        assertFalse(quota.tryTake())
        assertEquals(0, quota.remaining())
    }

    @Test
    fun `a group without an image model is disabled, not unlimited`() {
        val quota = GroupTurnImageQuota("", maxPerTurn = 3)
        assertFalse(quota.enabled)
        // The dispatcher returns before it ever asks for a slot, but even if it did not, the budget
        // must still be finite — a disabled group is not a free group.
        assertTrue(quota.tryTake())
        assertTrue(quota.tryTake())
        assertTrue(quota.tryTake())
        assertFalse(quota.tryTake())
    }

    @Test
    fun `zero per turn hands out nothing`() {
        val quota = GroupTurnImageQuota("Qwen:wanx", maxPerTurn = 0)
        assertTrue(quota.enabled)
        assertFalse(quota.tryTake())
    }

    @Test
    fun `concurrent members cannot exceed the turn budget`() {
        val quota = GroupTurnImageQuota("Qwen:wanx", maxPerTurn = 3)
        val won = AtomicInteger()
        val start = CountDownLatch(1)
        val done = CountDownLatch(16)
        val threads = (1..16).map {
            Thread {
                start.await()
                if (quota.tryTake()) won.incrementAndGet()
                done.countDown()
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        done.await()
        assertEquals(3, won.get())
        assertEquals(0, quota.remaining())
    }

    // ---------------------------------------------------------------- who may draw

    private fun member(
        id: String,
        sortOrder: Int,
        imageGeneration: Boolean,
    ) = GroupMemberEntity(
        id = id,
        groupId = "conv-1",
        name = id,
        model = "DeepSeek:deepseek-v4-flash",
        temperature = 0.7f,
        maxOutput = 1_024,
        thinkingLevel = "off",
        color = 1,
        sortOrder = sortOrder,
        imageGeneration = imageGeneration,
    )

    @Test
    fun `the first K switched-on members in display order are told they may draw`() {
        val members = listOf(
            member("a", 0, true),
            member("b", 1, false),
            member("c", 2, true),
            member("d", 3, true),
        )
        assertEquals(
            setOf("a", "c"),
            groupImageMembers(members, listOf("a", "b", "c", "d"), maxPerTurn = 2),
        )
    }

    @Test
    fun `a member that was not routed does not consume a slot`() {
        val members = listOf(
            member("a", 0, true),
            member("b", 1, true),
        )
        // "a" exists and would be first in order, but this turn it is not speaking.
        assertEquals(setOf("b"), groupImageMembers(members, listOf("b"), maxPerTurn = 1))
    }

    @Test
    fun `a turn budget of zero or less tells nobody`() {
        val members = listOf(member("a", 0, true))
        assertEquals(emptySet<String>(), groupImageMembers(members, listOf("a"), maxPerTurn = 0))
        assertEquals(emptySet<String>(), groupImageMembers(members, listOf("a"), maxPerTurn = -1))
    }

    // ---------------------------------------------------------------- admission wiring

    private fun base() = testGenerationAdmissionSnapshot(
        conversationId = "conv-1",
        runId = "run-1",
        selectedModelId = "Qwen:qwen-plus",
        contextWindow = 32_768,
    ).copy(
        config = GenerationConfig(
            providerName = "Qwen",
            modelId = "qwen-plus",
            apiKey = "conv-key",
            effectiveSystemPrompt = "会话自己的系统提示",
            thinkingEnabled = false,
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        ),
        providerInstances = mapOf("Qwen" to provider, "DeepSeek" to provider),
    )

    private val endpoint = GroupMemberEndpoint(
        selectedModelId = "DeepSeek:deepseek-v4-flash",
        providerName = "DeepSeek",
        apiModelId = "deepseek-v4-flash",
        apiKey = "member-key",
        baseUrl = "https://api.deepseek.com",
    )

    private val trigger = ChatMessage(id = "u1", text = "画个猫", participant = Participant.USER)

    private fun admit(
        imageProtocol: String?,
        imageQuota: GroupTurnImageQuota?,
        memory: MemoryInjection? = null,
    ) = requireNotNull(
        groupMemberAdmission(
            base = base(),
            member = member("m1", 0, true),
            endpoint = endpoint,
            trigger = trigger,
            imageProtocol = imageProtocol,
            imageQuota = imageQuota,
            memory = memory,
        ),
    )

    @Test
    fun `a member that may draw gets the protocol block`() {
        val admission = admit(MemoryPromptSection.IMAGE_PROTOCOL_TEXT, GroupTurnImageQuota("Qwen:wanx", 1))
        assertTrue(admission.snapshot.config.effectiveSystemPrompt.orEmpty().contains("<image_protocol>"))
    }

    @Test
    fun `a member that may not draw never sees the protocol block`() {
        val admission = admit(null, GroupTurnImageQuota("Qwen:wanx", 1))
        assertFalse(admission.snapshot.config.effectiveSystemPrompt.orEmpty().contains("<image_protocol>"))
    }

    @Test
    fun `the turn budget travels with the member request by reference`() {
        val quota = GroupTurnImageQuota("Qwen:wanx", 2)
        val admission = admit(MemoryPromptSection.IMAGE_PROTOCOL_TEXT, quota)
        // Same object, not a copy: members 2..N must compete for one budget.
        assertSame(quota, admission.snapshot.config.groupImageQuota)
    }

    @Test
    fun `a group with no image model still carries the disabled budget`() {
        val quota = GroupTurnImageQuota("", 1)
        val admission = admit(null, quota)
        // Null here would mean "1:1", and the bridge would then spend the global default model.
        assertSame(quota, admission.snapshot.config.groupImageQuota)
        assertFalse(admission.snapshot.config.groupImageQuota!!.enabled)
    }

    @Test
    fun `the protocol rides the memory injection without inventing memory refs`() {
        val admission = admit(MemoryPromptSection.IMAGE_PROTOCOL_TEXT, GroupTurnImageQuota("Qwen:wanx", 1))
        val injection = admission.snapshot.config.memoryInjection
        assertNotNull(injection)
        // A group member must not be able to update a 1:1 row it never saw.
        assertEquals(emptyMap<Int, String>(), injection!!.refToRowId)
        assertNull(injection.section)
        assertEquals(MemoryPromptSection.IMAGE_PROTOCOL_TEXT, injection.imageProtocol)
    }

    @Test
    fun `a memory block and the protocol coexist`() {
        val memory = MemoryInjection(
            scope = "conversation:conv-1",
            section = "<memory>已有记忆</memory>",
            refToRowId = mapOf(1 to "42"),
        )
        val admission = admit(
            MemoryPromptSection.IMAGE_PROTOCOL_TEXT,
            GroupTurnImageQuota("Qwen:wanx", 1),
            memory = memory,
        )
        val injection = admission.snapshot.config.memoryInjection!!
        assertEquals(memory.refToRowId, injection.refToRowId)
        val prompt = admission.snapshot.config.effectiveSystemPrompt.orEmpty()
        assertTrue(prompt.contains("已有记忆"))
        assertTrue(prompt.contains("<image_protocol>"))
    }
}
