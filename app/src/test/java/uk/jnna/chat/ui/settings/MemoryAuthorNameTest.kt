package uk.jnna.chat.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.jnna.chat.data.local.MemoryEntity

/**
 * §4: a shared group memory shows "角色名 + 内容". The role comes from the member table by id, so a
 * source that is not a live member must render no author line rather than a raw id or the legacy
 * `model` marker.
 */
class MemoryAuthorNameTest {
    private val members = mapOf("member-1" to "张三", "member-2" to "李四")

    @Test
    fun aMemberIdResolvesToItsRoleName() {
        assertEquals("张三", memoryAuthorName("member-1", members))
    }

    @Test
    fun theLegacyModelSourceHasNoAuthor() {
        assertNull(memoryAuthorName(MemoryEntity.SOURCE_MODEL, members))
        assertNull(memoryAuthorName(MemoryEntity.SOURCE_MANUAL, members))
    }

    @Test
    fun anUnknownOrMissingSourceHasNoAuthor() {
        assertNull(memoryAuthorName("member-deleted", members))
        assertNull(memoryAuthorName(null, members))
        assertNull(memoryAuthorName("   ", members))
    }
}
