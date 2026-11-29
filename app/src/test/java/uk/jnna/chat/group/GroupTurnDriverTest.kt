package uk.jnna.chat.group

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.viewmodel.GroupMemberAdmission
import uk.jnna.chat.viewmodel.testGenerationAdmissionSnapshot

/**
 * §9.3's driving policy: serial (B), chained, and each member's failure contained.
 *
 * The driver is tested against a fake launcher so the assertions are about order and the parent
 * chain, not about generation internals: "member 2 must not start before member 1 settled" is the
 * property that makes "后发言的成员看得到前者" true.
 */
class GroupTurnDriverTest {

    private fun admission(name: String) = GroupMemberAdmission(
        snapshot = testGenerationAdmissionSnapshot(),
        senderName = name,
        senderAvatar = null,
        userPrompt = null,
    )

    private class FakeLauncher(
        private val outcomes: List<String?>,
        private val cancelOnIndex: Int? = null,
        private val failOnIndex: Set<Int> = emptySet(),
    ) : GroupMemberLauncher {
        val parents = mutableListOf<String>()
        val names = mutableListOf<String>()
        var maxConcurrent = 0
        private var concurrent = 0
        private var calls = 0

        override suspend fun launch(request: GroupMemberLaunchRequest): GroupMemberLaunch? {
            parents += request.parentMessageId
            names += request.admission.senderName
            val index = calls++
            if (failOnIndex.contains(index)) error("launch exploded")
            if (cancelOnIndex == index) throw CancellationException("stopped")
            val id = outcomes.getOrNull(index) ?: return null
            concurrent++
            maxConcurrent = maxOf(maxConcurrent, concurrent)
            return GroupMemberLaunch(
                modelMessageId = id,
                awaitSettled = { concurrent-- },
            )
        }
    }

    @Test
    fun membersAreLaunchedInOrderEachHangingUnderThePreviousReply() = runTest {
        val launcher = FakeLauncher(listOf("reply-1", "reply-2", "reply-3"))

        val result = GroupTurnDriver(launcher).drive(
            conversationId = "conv-1",
            triggerMessageId = "user-1",
            admissions = listOf(admission("张三"), admission("李四"), admission("王五")),
        )

        assertEquals(listOf("张三", "李四", "王五"), launcher.names)
        // The first member answers the user message; every later one answers the previous reply.
        assertEquals(listOf("user-1", "reply-1", "reply-2"), launcher.parents)
        assertEquals(listOf("reply-1", "reply-2", "reply-3"), result.launchedMessageIds)
        assertEquals(0, result.skipped)
        assertFalse(result.cancelled)
    }

    @Test
    fun theNextMemberNeverStartsBeforeThePreviousOneSettles() = runTest {
        val launcher = FakeLauncher(listOf("reply-1", "reply-2", "reply-3"))

        GroupTurnDriver(launcher).drive("conv-1", "user-1", listOf(admission("a"), admission("b"), admission("c")))

        assertEquals(1, launcher.maxConcurrent)
    }

    @Test
    fun aMemberThatCannotLaunchIsSkippedAndTheChainKeepsTheLastReply() = runTest {
        // Member 2 could not start (e.g. its provider was deleted); member 3 must still answer,
        // hanging under member 1's reply.
        val launcher = FakeLauncher(listOf<String?>("reply-1", null, "reply-3"))

        val result = GroupTurnDriver(launcher).drive(
            "conv-1",
            "user-1",
            listOf(admission("a"), admission("b"), admission("c")),
        )

        assertEquals(listOf("reply-1", "reply-3"), result.launchedMessageIds)
        assertEquals(1, result.skipped)
        assertEquals(listOf("user-1", "reply-1", "reply-1"), launcher.parents)
        assertFalse(result.cancelled)
    }

    @Test
    fun anExceptionFromOneMemberDoesNotAbandonTheRest() = runTest {
        val launcher = FakeLauncher(listOf<String?>(null, "reply-2"), failOnIndex = setOf(0))

        val result = GroupTurnDriver(launcher).drive("conv-1", "user-1", listOf(admission("a"), admission("b")))

        assertEquals(listOf("reply-2"), result.launchedMessageIds)
        assertEquals(1, result.skipped)
        // The failed member never produced a reply, so member 2 answers the user message.
        assertEquals(listOf("user-1", "user-1"), launcher.parents)
    }

    @Test
    fun aCancelledTurnStartsNoFurtherMember() = runTest {
        val launcher = FakeLauncher(listOf("reply-1", "reply-2", "reply-3"), cancelOnIndex = 1)

        val result = GroupTurnDriver(launcher).drive(
            "conv-1",
            "user-1",
            listOf(admission("a"), admission("b"), admission("c")),
        )

        assertTrue(result.cancelled)
        assertEquals(listOf("reply-1"), result.launchedMessageIds)
        // The third member was never asked.
        assertEquals(listOf("a", "b"), launcher.names)
    }

    @Test
    fun anEmptyRouteLaunchesNothing() = runTest {
        val launcher = FakeLauncher(emptyList())

        val result = GroupTurnDriver(launcher).drive("conv-1", "user-1", emptyList())

        assertTrue(result.launchedMessageIds.isEmpty())
        assertTrue(launcher.names.isEmpty())
        assertFalse(result.cancelled)
    }
}
