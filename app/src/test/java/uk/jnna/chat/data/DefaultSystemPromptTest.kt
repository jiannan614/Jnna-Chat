package uk.jnna.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DefaultSystemPromptTest {
    @Test
    fun sentDateExample_includesEnglishWeekday() {
        assertEquals("2026-05-09 Sat", PredefinedVariables.EXAMPLE_VALUES[PredefinedVariables.SENT_DATE])
    }

    @Test
    fun titleForLocale_usesChineseDefaultForChineseLocale() {
        assertEquals("Default", DefaultSystemPrompt.titleForLocale(Locale.ENGLISH))
        assertEquals("\u9ed8\u8ba4", DefaultSystemPrompt.titleForLocale(Locale.SIMPLIFIED_CHINESE))
        assertEquals("\u9810\u8a2d", DefaultSystemPrompt.titleForLocale(Locale.forLanguageTag("zh-Hant")))
        assertEquals("Predeterminado", DefaultSystemPrompt.titleForLocale(Locale.forLanguageTag("es")))
        assertEquals("Par d\u00e9faut", DefaultSystemPrompt.titleForLocale(Locale.FRENCH))
    }

    @Test
    fun create_usesMinimalDefaultSystemPrompt_withoutLegacyAgentSections() {
        val entry = DefaultSystemPrompt.create(Locale.ENGLISH)
        val systemPrompt = PredefinedVariables.compile(
            entry.systemItems,
            mapOf(
                PredefinedVariables.ACTIVE_MEMORY to "User prefers concise answers."
            )
        )

        assertFalse(systemPrompt.contains("<agora_runtime_context>"))
        assertFalse(systemPrompt.contains("<current_date>"))
        assertFalse(systemPrompt.contains("<current_time>"))
        assertTrue(systemPrompt.contains("你是一个乐于助人的助手。"))
        // 默认提示词已移除「不要声称你能访问工具、文件或实时数据」这句（联网搜索另有提示）。
        assertFalse(systemPrompt.contains("不要声称你能访问工具、文件或实时数据。"))
        // 上游智能体平台的记忆/技能/工具章节已随功能移除，默认提示词不再包含
        assertFalse(systemPrompt.contains("Shell and device files:"))
        assertFalse(systemPrompt.contains("skill_catalog"))
        assertFalse(systemPrompt.contains("<active_memory_context>"))
        // 默认用户提示词已删除：用户模板只剩 {{prompt}} 消息占位符
        assertEquals(
            listOf(
                PredefinedVariables.promptItem().type to PredefinedVariables.promptItem().value
            ),
            entry.resolvedUserItems.map { it.type to it.value },
        )
    }

    @Test
    fun unmodifiedPreviousDefaultIsMigratedInPlace() {
        val previous = DefaultSystemPrompt.previousVersionForMigration(Locale.ENGLISH)
            .copy(id = "default-id")
        val migrated = migrateUnmodifiedBuiltInDefault(
            prompts = listOf(previous),
            locale = Locale.ENGLISH,
        ).single()
        val current = DefaultSystemPrompt.create(Locale.ENGLISH)

        assertEquals("default-id", migrated.id)
        assertEquals(
            current.resolvedSystemItems.map { it.type to it.value },
            migrated.resolvedSystemItems.map { it.type to it.value },
        )
        assertEquals(
            current.resolvedUserItems.map { it.type to it.value },
            migrated.resolvedUserItems.map { it.type to it.value },
        )
        assertEquals(
            current.resolvedAssistantItems.map { it.type to it.value },
            migrated.resolvedAssistantItems.map { it.type to it.value },
        )
        assertTrue(migrated.userPrependItems.isEmpty())
        assertTrue(migrated.userPostpendItems.isEmpty())
    }

    @Test
    fun localizedPreviousDefaultTitlesAreMigrated() {
        val locales = listOf(
            Locale.ENGLISH,
            Locale.forLanguageTag("ar"),
            Locale.GERMAN,
            Locale.forLanguageTag("es"),
            Locale.FRENCH,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.forLanguageTag("pt-BR"),
            Locale.forLanguageTag("ru"),
            Locale.SIMPLIFIED_CHINESE,
            Locale.forLanguageTag("zh-Hant"),
        )
        val previousEntries = locales.mapIndexed { index, locale ->
            DefaultSystemPrompt.previousVersionForMigration(locale)
                .copy(id = "localized-default-$index")
        } + DefaultSystemPrompt.previousVersionForMigration(Locale.ENGLISH)
            .copy(id = "mixed-case-default", title = "dEfAuLt")
        val migrated = migrateUnmodifiedBuiltInDefault(
            prompts = previousEntries,
            locale = Locale.ENGLISH,
        )
        val currentSystem = DefaultSystemPrompt.create(Locale.ENGLISH)
            .resolvedSystemItems.map { it.type to it.value }

        assertEquals(previousEntries.map { it.id }, migrated.map { it.id })
        assertEquals(previousEntries.map { it.title }, migrated.map { it.title })
        migrated.forEach { entry ->
            assertEquals(
                currentSystem,
                entry.resolvedSystemItems.map { it.type to it.value },
            )
        }
    }

    @Test
    fun modifiedPreviousDefaultsAreNotMigrated() {
        val previous = DefaultSystemPrompt.previousVersionForMigration(Locale.ENGLISH)
        val contentModified = previous.copy(
            systemItems = previous.systemItems + PromptTemplateItem(
                type = PromptItemType.CUSTOM,
                value = "custom",
            ),
        )
        val titleModified = previous.copy(title = "My Default")

        assertEquals(
            listOf(contentModified, titleModified),
            migrateUnmodifiedBuiltInDefault(
                prompts = listOf(contentModified, titleModified),
                locale = Locale.ENGLISH,
            ),
        )
    }

    @Test
    fun create_userTemplateCarriesNoDefaultWrapper() {
        val entry = DefaultSystemPrompt.create(Locale.ENGLISH)
        val userTemplate = PredefinedVariables.splitMessageTemplate(entry.resolvedUserItems)
        val assistantTemplate = PredefinedVariables.splitMessageTemplate(entry.resolvedAssistantItems)

        // 默认用户提示词已删除：before/after 都应为空，只保留 {{prompt}} 消息占位本身。
        assertTrue(userTemplate.beforePrompt.isEmpty())
        assertTrue(userTemplate.afterPrompt.isEmpty())
        assertTrue(assistantTemplate.beforePrompt.isEmpty())
        assertTrue(assistantTemplate.afterPrompt.isEmpty())
    }
}
