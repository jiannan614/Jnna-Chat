package uk.jnna.chat.viewmodel
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.data.CustomEndpointProtocol
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.local.ChatEntity
import uk.jnna.chat.data.local.MessageEntity
import uk.jnna.chat.data.local.MessageContextTopology
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository

import uk.jnna.chat.model.AttachmentItem
import uk.jnna.chat.model.AttachmentMeta
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.MessageStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTitleGeneratorTest {
    @Test
    fun titleRequestsUseTheirOwnProvidersCacheSelection() = runTest {
        val custom = CustomProviderConfig(
            "Relay", CustomEndpointProtocol.ANTHROPIC,
            id = "custom-provider-00000000-0000-4000-8000-000000000001",
            anthropicCacheEnabled = false, anthropicCacheTtl = "5m",
        )
        val settings = mockk<SettingsRepository>(relaxed = true)
        val conversations = mockk<ConversationRepository>(relaxed = true)
        val registry = mockk<ProviderRegistry>(relaxed = true)
        val provider = mockk<LlmProvider>()
        val captured = mutableListOf<ProviderConfig>()
        val user = MessageEntity(
            id = "user", conversationId = "conversation", text = "Hello",
            participant = Participant.USER, status = MessageStatus.SUCCESS,
            timestamp = 1L, runId = "run", runSequence = 0L,
        )
        coEvery { conversations.getConversation("conversation") } returns ChatEntity("conversation", "Old")
        coEvery { conversations.getMessageTopologySnapshot("conversation") } returns listOf(
            MessageContextTopology(
                user.id, user.conversationId, null, user.status, user.participant,
                user.timestamp, modelName = null, runId = user.runId,
                runSequence = user.runSequence, consumedAtPass = null,
            ),
        )
        coEvery { conversations.getMessage("user") } returns user
        coEvery { conversations.updateConversationTitleIfUnchanged(any(), any(), any()) } returns true
        every { settings.titleGenerationPrompt } returns MutableStateFlow("Title prompt")
        every { settings.anthropicCacheEnabled } returns MutableStateFlow(true)
        every { settings.anthropicCacheTtl } returns MutableStateFlow("1h")
        every { settings.customProviders } returns MutableStateFlow(listOf(custom))
        every { registry.canonicalModelId(any()) } answers { firstArg() }
        every { registry.isConfigured(any(), any()) } returns true
        every { registry.getInstanceOrNull(any()) } returns provider
        every { registry.getEffectiveBaseUrl(any()) } returns null
        every { provider.generateResponse(any(), capture(captured)) } returns flowOf(StreamEvent.TextChunk("Title"))
        val generator = ConversationTitleGenerator(conversations, settings, registry)
        for (name in listOf("Anthropic", custom.providerId)) {
            every { settings.titleGenerationModel } returns MutableStateFlow("$name:model")
            every { registry.providerForModel("$name:model") } returns name
            assertEquals(ConversationTitleGenerator.Result.Success("Title"), generator.generateAndPersist("conversation"))
        }
        assertEquals(listOf(true, false), captured.map { it.anthropicCacheEnabled })
        assertEquals(listOf("1h", "5m"), captured.map { it.anthropicCacheTtl })
    }
    @Test
    fun initialTitleCollapsesWhitespaceAndFitsThirtyTwoCodePoints() {
        val prompt = "  " + "a".repeat(20) + "\n" + "b".repeat(20) + "  "

        val title = initialConversationTitle(prompt, fallback = "New Chat")

        assertEquals("a".repeat(20) + " " + "b".repeat(10) + "…", title)
        assertEquals(32, title.codePointCount(0, title.length))
    }

    @Test
    fun initialTitleDoesNotSplitSupplementaryCharacters() {
        val emoji = "\uD83D\uDE00"

        val title = initialConversationTitle(emoji.repeat(40), fallback = "New Chat")

        assertEquals(emoji.repeat(31) + "…", title)
        assertEquals(32, title.codePointCount(0, title.length))
    }

    @Test
    fun initialTitleFallsBackForBlankPrompt() {
        assertEquals("New Chat", initialConversationTitle(" \n\t ", fallback = "New Chat"))
    }

    @Test
    fun fallbackTitleCollapsesWhitespaceAndTruncates() {
        val response = "  First line\n\nSecond\tline  " + "x".repeat(80)

        val title = fallbackConversationTitle(response)

        assertEquals(60, title.length)
        assertEquals("First line Second line " + "x".repeat(37), title)
    }

    @Test
    fun fallbackTitleKeepsEmptyResponseEmpty() {
        assertEquals("", fallbackConversationTitle(" \n\t "))
    }

    @Test
    fun attachmentOnlyUserProducesTextualTitleSource() {
        val source = titleSourceText(
            ChatMessage(
                text = "",
                participant = Participant.USER,
                attachmentMeta = AttachmentMeta(
                    items = listOf(
                        AttachmentItem(
                            type = "file",
                            fileName = "requirements.pdf",
                            mimeType = "application/pdf",
                            textContent = "Release constraints",
                        ),
                    ),
                ),
            ),
        )

        assertTrue(source.contains("--- File: requirements.pdf ---"))
        assertTrue(source.contains("Release constraints"))
    }

    @Test
    fun projectedAttachmentTextIsNotDuplicated() {
        val projectedText = "--- File: requirements.pdf ---\nRelease constraints"
        val source = titleSourceText(
            ChatMessage(
                text = projectedText,
                participant = Participant.USER,
                attachmentMeta = AttachmentMeta(
                    items = listOf(
                        AttachmentItem(
                            type = "file",
                            fileName = "requirements.pdf",
                            textContent = "Release constraints",
                        ),
                    ),
                ),
            ),
        )

        assertEquals(projectedText, source)
    }

    @Test
    fun imageOnlyUserProducesStableMetadataTitleSource() {
        val source = titleSourceText(
            ChatMessage(
                text = "",
                participant = Participant.USER,
                attachmentMeta = AttachmentMeta(
                    items = listOf(
                        AttachmentItem(
                            type = "image",
                            fileName = "architecture.png",
                            mimeType = "image/png",
                        ),
                    ),
                ),
            ),
        )

        assertTrue(source.contains("architecture.png"))
        assertTrue(source.contains("image/png"))
    }
}
