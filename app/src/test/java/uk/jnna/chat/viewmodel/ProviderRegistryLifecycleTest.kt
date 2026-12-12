package uk.jnna.chat.viewmodel
import uk.jnna.chat.data.repository.renameConfiguredProviderModelReferences

import uk.jnna.chat.data.ApiKeyEntry
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.CustomProviderIdentityMigration
import uk.jnna.chat.data.CustomProviderIdentityPolicy
import uk.jnna.chat.data.LocalProviderPresets
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderRegistryLifecycleTest {
    @Test
    fun awaitInitialSyncStartsOrderedLifecycleAndRepeatedStartsAreIdempotent() = runTest {
        val fixture = Fixture(this)
        val loadGate = CompletableDeferred<Unit>()
        val migration = CustomProviderIdentityMigration("Relay X", fixture.providerId)
        coEvery { fixture.settings.normalizeCustomProviderIdentities() } answers {
            fixture.events += "normalize"
            listOf(migration)
        }
        // 53: the preset rename runs first, because it is the only step that still sees a provider
        // name; normalization only rewrites model references.
        coEvery { fixture.settings.retireLegacyPresetNames() } answers {
            fixture.events += "retire"
            emptyList()
        }
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay X", fixture.providerId)
        } answers {
            fixture.events += "migrate"
        }
        coEvery { fixture.settings.clearLegacyCustomProviderNames(listOf(migration)) } answers {
            fixture.events += "clear"
        }
        coEvery { fixture.settings.awaitInitialLoad() } coAnswers {
            fixture.events += "settings-wait"
            loadGate.await()
            fixture.events += "settings-ready"
        }
        coEvery { fixture.settings.getProviderBaseUrls() } answers {
            fixture.events += "base-urls"
            mapOf("Relay X" to "https://relay.invalid/v1")
        }

        val waiting = async {
            fixture.registry.awaitInitialSync()
            fixture.events += "ready"
        }
        runCurrent()

        assertEquals(
            listOf("retire", "normalize", "migrate", "clear", "settings-wait"),
            fixture.events,
        )
        assertFalse("Relay X" in fixture.registry.all)

        fixture.registry.ensureStarted()
        fixture.registry.ensureStarted()
        loadGate.complete(Unit)
        runCurrent()
        waiting.await()

        assertEquals(
            listOf(
                "retire",
                "normalize",
                "migrate",
                "clear",
                "settings-wait",
                "settings-ready",
                "base-urls",
                "ready",
            ),
            fixture.events,
        )
        assertNotNull(fixture.registry.getInstanceOrNull("Relay X"))
        coVerify(exactly = 1) { fixture.settings.normalizeCustomProviderIdentities() }
        fixture.close()
    }

    @Test
    fun failedRoomMigrationClearsOnlyCompletedMarkersAndNeverPublishesLiveMap() = runTest {
        val fixture = Fixture(this, aliases = listOf("Relay A", "Relay B"))
        val first = CustomProviderIdentityMigration("Relay A", fixture.providerId)
        val second = CustomProviderIdentityMigration("Relay B", fixture.secondProviderId)
        var cleared = emptyList<CustomProviderIdentityMigration>()
        coEvery { fixture.settings.normalizeCustomProviderIdentities() } returns listOf(first, second)
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay A", fixture.providerId)
        } just Runs
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay B", fixture.secondProviderId)
        } throws IllegalStateException("room migration failed")
        coEvery { fixture.settings.clearLegacyCustomProviderNames(any()) } answers {
            cleared = firstArg()
        }

        val result = async { runCatching { fixture.registry.awaitInitialSync() } }
        runCurrent()

        assertEquals("room migration failed", result.await().exceptionOrNull()?.message)
        assertEquals(listOf(first), cleared)
        assertFalse("Relay A" in fixture.registry.all)
        assertFalse("Relay B" in fixture.registry.all)
        coVerify(exactly = 0) { fixture.settings.awaitInitialLoad() }
        coVerify(exactly = 0) { fixture.settings.getProviderBaseUrls() }
        assertTrue(fixture.uncaught.any { it.message == "room migration failed" })
        fixture.close()
    }

    @Test
    fun `a model list seeded by an older build is cleared when no key was ever stored`() = runTest {
        val fixture = Fixture(this)
        val localName = LocalProviderPresets.ollama.displayName
        // The upgrade state: the old build seeded Claude's preset models, no key was ever saved,
        // and the local endpoint's list came from a sync that legitimately needs no key.
        val seeded = mapOf(
            "Claude" to listOf("claude-opus-5-5"),
            localName to listOf("llama3.2"),
        )
        val cleared = mutableListOf<String>()
        var enabledAfter: Set<String>? = null

        coEvery { fixture.settings.getAvailableModels() } answers {
            seeded.mapValues { (name, models) -> if (name in cleared) emptyList() else models }
        }
        coEvery { fixture.settings.getProviderBaseUrls() } returns
            mapOf("Claude" to "https://api.anthropic.com/v1")
        coEvery { fixture.settings.awaitActiveKey(any()) } returns null
        coEvery { fixture.settings.saveAvailableModels(any(), any()) } answers {
            cleared += firstArg<String>()
        }
        every { fixture.settings.customModels } returns MutableStateFlow(emptySet())
        every { fixture.settings.enabledModels } returns MutableStateFlow(
            setOf("claude-opus-5-5", "llama3.2"),
        )
        every { fixture.settings.setEnabledModels(any()) } answers { enabledAfter = firstArg() }

        fixture.registry.pruneUnusableModelLists()

        // Only the credentialed-but-unkeyed provider loses its list; the keyless local endpoint
        // keeps its models because they really are usable without a key.
        assertEquals(listOf("Claude"), cleared)
        assertEquals(setOf("llama3.2"), enabledAfter)
        fixture.close()
    }

    private class Fixture(
        testScope: kotlinx.coroutines.test.TestScope,
        aliases: List<String> = listOf("Relay X"),
    ) {
        val providerId = CustomProviderIdentityPolicy.legacyId(aliases.first())
        val secondProviderId = CustomProviderIdentityPolicy.legacyId(aliases.last())
        val events = mutableListOf<String>()
        val uncaught = mutableListOf<Throwable>()
        val settings = mockk<SettingsRepository>()
        val conversations = mockk<ConversationRepository>()
        private val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        private val scope = CoroutineScope(
            SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> uncaught += error },
        )
        private val customProviders = MutableStateFlow(
            aliases.map { alias ->
                CustomProviderConfig(
                    name = alias,
                    id = CustomProviderIdentityPolicy.legacyId(alias),
                )
            },
        )
        val registry: ProviderRegistry

        init {
            every { settings.customProviders } returns customProviders
            every { settings.apiKeys } returns MutableStateFlow<List<ApiKeyEntry>>(emptyList())
            every { settings.activeApiKeyIds } returns MutableStateFlow(emptyMap())
            every { settings.providerBaseUrls } returns MutableStateFlow(emptyMap())
            // Startup prunes the picker before it can be read; the default fixture stores no lists.
            coEvery { settings.getAvailableModels() } returns emptyMap()
            // Preset names retired by the 53 row rename; the default fixture has nothing to rename.
            coEvery { settings.retireLegacyPresetNames() } returns emptyList()
            registry = ProviderRegistry(
                settings = settings,
                conversations = conversations,
                scope = scope,
            )
        }

        fun close() {
            scope.cancel()
        }
    }
}
