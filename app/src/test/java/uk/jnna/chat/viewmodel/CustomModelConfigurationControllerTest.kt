package uk.jnna.chat.viewmodel
import uk.jnna.chat.data.local.ChatDao

import uk.jnna.chat.data.ApiKeyEntry
import uk.jnna.chat.data.LocalProviderPresets
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CustomModelConfigurationControllerTest {
    @Test
    fun `model replacement migrates settings then conversations before updating active projection`() =
        runTest {
            val settings = settings(setOf("Old:model"))
            val dao = mockk<ChatDao>(relaxed = true)
            val conversations = ConversationRepository(dao, null)
            val callbacks = mutableListOf<Pair<String, String?>>()
            val controller = controller(
                conversations = conversations,
                settings = settings,
                onReplaced = { old, new -> callbacks += old to new },
            )

            controller.updateModel(
                oldModelId = "Old:model",
                provider = "  New  ",
                modelId = " model-v2 ",
                alias = "Alias",
                showProviderName = false,
            )
            runCurrent()

            coVerifyOrder {
                settings.replaceCustomModel("Old:model", "New:model-v2", "Alias", false)
                dao.replaceConfiguredModelReferences("Old:model", "New:model-v2")
            }
            assertEquals(listOf("Old:model" to "New:model-v2"), callbacks)
        }

    @Test
    fun `missing duplicate and blank replacements are rejected before durable mutation`() =
        runTest {
            val settings = settings(setOf("Old:model", "New:duplicate"))
            val dao = mockk<ChatDao>(relaxed = true)
            val conversations = ConversationRepository(dao, null)
            val callbacks = mutableListOf<Pair<String, String?>>()
            val controller = controller(
                conversations = conversations,
                settings = settings,
                onReplaced = { old, new -> callbacks += old to new },
            )

            controller.updateModel("Missing:model", "New", "value", "")
            controller.updateModel("Old:model", "New", "duplicate", "")
            controller.updateModel("Old:model", " ", "value", "")
            runCurrent()

            coVerify(exactly = 0) { settings.replaceCustomModel(any(), any(), any()) }
            coVerify(exactly = 0) {
                dao.replaceConfiguredModelReferences(any(), any())
            }
            assertEquals(emptyList<Pair<String, String?>>(), callbacks)
        }

    @Test
    fun `custom model replacement uses provider stable identity`() = runTest {
        val oldModel = "custom-provider-00000000-0000-4000-8000-000000000001:old"
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000001"
        val settings = settings(setOf(oldModel))
        every { settings.stableProviderReference("Relay X") } returns providerId
        val dao = mockk<ChatDao>(relaxed = true)
        val conversations = ConversationRepository(dao, null)
        val controller = controller(
            conversations = conversations,
            settings = settings,
            onReplaced = { _, _ -> },
        )

        controller.updateModel(oldModel, "Relay X", "new", "")
        runCurrent()

        coVerify {
            settings.replaceCustomModel(oldModel, "$providerId:new", "")
        }
    }

    @Test
    fun `provider rename keeps stable model identity and model delete preserves durable ordering`() = runTest {
        val providers = mockk<ProviderRegistry>()
        val settings = settings(setOf("Custom:model"))
        val dao = mockk<ChatDao>(relaxed = true)
        val conversations = ConversationRepository(dao, null)
        every { providers.renameCustom("Old", " New ") } returns true
        val callbacks = mutableListOf<Pair<String, String?>>()
        val controller = controller(
            providers = providers,
            conversations = conversations,
            settings = settings,
            onReplaced = { old, new -> callbacks += old to new },
        )

        controller.renameProvider("Old", " New ")
        controller.deleteModel("Custom:model")
        runCurrent()

        coVerify(exactly = 0) {
            dao.renameConfiguredProviderModelReferences(any(), any())
        }
        coVerifyOrder {
            settings.replaceCustomModel("Custom:model", null, "")
            dao.replaceConfiguredModelReferences("Custom:model", null)
        }
        assertEquals(listOf("Custom:model" to null), callbacks)
    }

    private fun kotlinx.coroutines.test.TestScope.controller(
        providers: ProviderRegistry = mockk(),
        conversations: ConversationRepository,
        settings: SettingsRepository,
        onReplaced: (String, String?) -> Unit,
    ) = CustomModelConfigurationController(
        providers = providers,
        conversations = conversations,
        settings = settings,
        scope = this,
        onModelReferenceReplaced = onReplaced,
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )

    private fun kotlinx.coroutines.test.TestScope.seedController(
        settings: SettingsRepository,
    ): CustomModelConfigurationController =
        CustomModelConfigurationController(
            providers = mockk(),
            conversations = ConversationRepository(mockk<ChatDao>(relaxed = true), null),
            settings = settings,
            scope = this,
            onModelReferenceReplaced = { _, _ -> },
        )

    @Test
    fun `preset seed is skipped until the provider holds a key`() = runTest {
        val settings = settings(
            baseUrls = mapOf("Claude" to "https://api.anthropic.com/v1"),
        )

        seedController(settings).seedDefaultModels("Claude", listOf("claude-opus-5-5"))

        coVerify(exactly = 0) { settings.saveAvailableModels(any(), any()) }
    }

    @Test
    fun `preset seed applies once a key is stored`() = runTest {
        val settings = settings(
            baseUrls = mapOf("Claude" to "https://api.anthropic.com/v1"),
            keys = listOf(ApiKeyEntry(id = "k1", name = "main", key = "sk-ant", provider = "Claude")),
            activeKey = "sk-ant",
        )

        seedController(settings).seedDefaultModels("Claude", listOf("claude-opus-5-5"))

        coVerify(exactly = 1) { settings.saveAvailableModels("Claude", listOf("claude-opus-5-5")) }
    }

    @Test
    fun `keyless local endpoint seeds without a key`() = runTest {
        val name = LocalProviderPresets.ollama.displayName
        val settings = settings(baseUrls = mapOf(name to LocalProviderPresets.ollama.baseUrl))

        seedController(settings).seedDefaultModels(name, listOf("llama3.2"))

        coVerify(exactly = 1) { settings.saveAvailableModels(name, listOf("llama3.2")) }
    }

    @Test
    fun `seed never overwrites a model list that sync already filled`() = runTest {
        val settings = settings(
            baseUrls = mapOf("Claude" to "https://api.anthropic.com/v1"),
            keys = listOf(ApiKeyEntry(id = "k1", name = "main", key = "sk-ant", provider = "Claude")),
            activeKey = "sk-ant",
            available = mapOf("Claude" to listOf("claude-sonnet-live")),
        )

        seedController(settings).seedDefaultModels("Claude", listOf("claude-opus-5-5"))

        coVerify(exactly = 0) { settings.saveAvailableModels(any(), any()) }
    }

    private fun settings(
        models: Set<String> = emptySet(),
        available: Map<String, List<String>> = emptyMap(),
        baseUrls: Map<String, String> = emptyMap(),
        keys: List<ApiKeyEntry> = emptyList(),
        activeKey: String? = null,
    ): SettingsRepository =
        mockk<SettingsRepository>().also { settings ->
            every { settings.customModels } returns MutableStateFlow(models)
            every { settings.availableModels } returns MutableStateFlow(available)
            every { settings.providerBaseUrls } returns MutableStateFlow(baseUrls)
            every { settings.apiKeys } returns MutableStateFlow(keys)
            every { settings.resolveActiveKey(any()) } returns activeKey
            every { settings.stableProviderReference(any()) } answers {
                firstArg<String>().trim()
            }
            coEvery { settings.replaceCustomModel(any(), any(), any(), any()) } just Runs
            coEvery { settings.saveAvailableModels(any(), any()) } just Runs
        }
}
