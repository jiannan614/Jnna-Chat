package uk.jnna.chat.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.jnna.chat.data.local.MemoryEntity
import uk.jnna.chat.data.local.MemoryScope
import uk.jnna.chat.data.local.UserProfileEntity
import uk.jnna.chat.data.local.UserProfileKeys
import uk.jnna.chat.viewmodel.FakeMemoryDao
import uk.jnna.chat.viewmodel.FakeUserProfileDao

/**
 * The standalone memory archive contract: round-trip fidelity, merge-by-identity import, and the
 * orphan rule — a conversation memory only lands when its conversation exists on this device.
 */
class MemoryArchiveTest {
    private fun profile(key: String, content: String) =
        UserProfileEntity(key = key, content = content, updatedAt = 100L)

    private fun memory(
        id: String,
        scope: String,
        content: String,
        title: String = "",
        enabled: Boolean = true,
    ) = MemoryEntity(
        id = id,
        scope = scope,
        content = content,
        enabled = enabled,
        createdAt = 10L,
        updatedAt = 20L,
        title = title,
    )

    @Test
    fun `encode then decode preserves every layer and field`() {
        val text = MemoryArchive.encode(
            profile = listOf(profile(UserProfileKeys.IDENTITY, "UU")),
            memories = listOf(
                memory("g1", MemoryScope.USER, "全局事件", title = "事件一", enabled = false),
                memory("c1", MemoryScope.of("conv-a"), "对话事实"),
            ),
            now = 999L,
        )
        val document = MemoryArchive.decode(text)
        assertEquals(MemoryArchive.FORMAT, document.format)
        assertEquals(MemoryArchive.VERSION, document.version)
        assertEquals(999L, document.exportedAt)
        assertEquals(1, document.profile.size)
        assertEquals("UU", document.profile[0].content)
        assertEquals(2, document.memories.size)
        val global = document.memories.first { it.id == "g1" }
        assertEquals("事件一", global.title)
        assertFalse(global.enabled)
        assertEquals(MemoryScope.USER, global.scope)
    }

    @Test
    fun `decode rejects foreign formats and versions`() {
        val text = MemoryArchive.encode(emptyList(), emptyList())
        val wrongFormat = text.replace(MemoryArchive.FORMAT, "something-else")
        assertTrue(runCatching { MemoryArchive.decode(wrongFormat) }.isFailure)
        val wrongVersion = text.replace("\"version\":1", "\"version\":99")
        assertTrue(runCatching { MemoryArchive.decode(wrongVersion) }.isFailure)
        assertTrue(runCatching { MemoryArchive.decode("not json at all") }.isFailure)
    }

    @Test
    fun `import restores profile by whitelist and skips unknown or blank fields`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        val document = MemoryArchive.decode(
            MemoryArchive.encode(
                profile = listOf(
                    profile(UserProfileKeys.IDENTITY, "新身份"),
                    profile("not_a_key", "越权字段"),
                    profile(UserProfileKeys.PREFERENCES, "   "),
                ),
                memories = emptyList(),
            ),
        )
        val result = MemoryArchive.apply(document, dao, profileDao, conversationExists = { true })
        assertEquals(1, result.profileRestored)
        assertEquals(2, result.skipped)
        assertEquals("新身份", profileDao.contentByKey(UserProfileKeys.IDENTITY))
        assertEquals(null, profileDao.contentByKey("not_a_key"))
    }

    @Test
    fun `import keeps global rows and skips orphan conversation rows`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        val document = MemoryArchive.decode(
            MemoryArchive.encode(
                profile = emptyList(),
                memories = listOf(
                    memory("g1", MemoryScope.USER, "全局事件"),
                    memory("c1", MemoryScope.of("here"), "本机对话"),
                    memory("c2", MemoryScope.of("gone"), "失踪对话"),
                    memory("bad", "weird-scope", "非法 scope"),
                ),
            ),
        )
        val result = MemoryArchive.apply(document, dao, profileDao, conversationExists = { it == "here" })
        assertEquals(1, result.globalRestored)
        assertEquals(1, result.conversationRestored)
        assertEquals(2, result.skipped)
        assertEquals(2, dao.rows.size)
        assertTrue(dao.rows.any { it.id == "g1" && it.scope == MemoryScope.USER })
        assertTrue(dao.rows.any { it.id == "c1" && it.scope == MemoryScope.of("here") })
    }

    @Test
    fun `import overwrites by identity instead of duplicating`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        dao.insert(memory("g1", MemoryScope.USER, "旧内容", title = "旧名称"))
        profileDao.upsert(profile(UserProfileKeys.IDENTITY, "旧身份"))
        val document = MemoryArchive.decode(
            MemoryArchive.encode(
                profile = listOf(profile(UserProfileKeys.IDENTITY, "新身份")),
                memories = listOf(memory("g1", MemoryScope.USER, "新内容", title = "新名称")),
            ),
        )
        val result = MemoryArchive.apply(document, dao, profileDao, conversationExists = { true })
        assertEquals(1, result.globalRestored)
        assertEquals(1, result.profileRestored)
        assertEquals(1, dao.rows.size)
        assertEquals("新内容", dao.rows.single().content)
        assertEquals("新名称", dao.rows.single().title)
        assertEquals("新身份", profileDao.contentByKey(UserProfileKeys.IDENTITY))
    }

    @Test
    fun `import caps content and normalizes unknown kind`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        val longContent = "长".repeat(900)
        val raw = MemoryArchive.encode(
            profile = emptyList(),
            memories = listOf(
                MemoryEntity(
                    id = "g1",
                    scope = MemoryScope.USER,
                    content = longContent,
                    kind = "alien",
                    createdAt = 1L,
                    updatedAt = 2L,
                ),
            ),
        )
        val result = MemoryArchive.apply(MemoryArchive.decode(raw), dao, profileDao, conversationExists = { true })
        assertEquals(1, result.globalRestored)
        val row = dao.rows.single()
        assertEquals(500, row.content.length)
        assertEquals(MemoryEntity.KIND_FACT, row.kind)
    }

    @Test
    fun `append keeps both versions and links the conflict`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        dao.insert(memory("g1", MemoryScope.USER, "旧内容"))
        profileDao.upsert(profile(UserProfileKeys.IDENTITY, "旧身份"))
        val document = MemoryArchive.decode(
            MemoryArchive.encode(
                profile = listOf(profile(UserProfileKeys.IDENTITY, "新身份")),
                memories = listOf(memory("g1", MemoryScope.USER, "新内容")),
            ),
        )
        val result = MemoryArchive.apply(
            document, dao, profileDao, conversationExists = { true }, append = true,
        )
        // One memory conflict + one profile conflict; nothing was silently overwritten.
        assertEquals(2, result.conflicts)
        assertEquals(2, dao.rows.size)
        val original = dao.rows.first { it.id == "g1" }
        assertEquals("旧内容", original.content)
        val second = dao.rows.first { it.id != "g1" }
        assertEquals("新内容", second.content)
        assertEquals("g1", second.conflictOf)
        assertEquals("旧身份", profileDao.contentByKey(UserProfileKeys.IDENTITY))
        assertEquals(
            "新身份",
            profileDao.rows.first { it.key == UserProfileKeys.IDENTITY }.altContent,
        )
    }

    @Test
    fun `append is idempotent for identical content`() = runTest {
        val dao = FakeMemoryDao()
        val profileDao = FakeUserProfileDao()
        dao.insert(memory("g1", MemoryScope.USER, "相同内容"))
        profileDao.upsert(profile(UserProfileKeys.IDENTITY, "相同身份"))
        val document = MemoryArchive.decode(
            MemoryArchive.encode(
                profile = listOf(profile(UserProfileKeys.IDENTITY, "相同身份")),
                memories = listOf(memory("g1", MemoryScope.USER, "相同内容")),
            ),
        )
        val result = MemoryArchive.apply(
            document, dao, profileDao, conversationExists = { true }, append = true,
        )
        assertEquals(0, result.conflicts)
        assertEquals(2, result.skipped)
        assertEquals(1, dao.rows.size)
        assertEquals(null, dao.rows.single().conflictOf)
    }
}