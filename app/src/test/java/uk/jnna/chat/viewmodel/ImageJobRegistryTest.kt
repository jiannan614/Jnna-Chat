package uk.jnna.chat.viewmodel

import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageJobRegistryTest {

    @Test
    fun `cancelling one job leaves the others running`() {
        val registry = ImageJobRegistry()
        val first = Job()
        val second = Job()
        registry.register("conv", "msg", "job-1", first)
        registry.register("conv", "msg", "job-2", second)

        val target = registry.cancel("job-1")

        assertEquals("conv", target?.conversationId)
        assertEquals("msg", target?.messageId)
        assertTrue(first.isCancelled)
        assertFalse(second.isCancelled)
        assertEquals(null, registry.cancel("job-1"))
    }

    @Test
    fun `deleting a message cancels only its own jobs`() {
        val registry = ImageJobRegistry()
        val kept = Job()
        val removed = Job()
        registry.register("conv", "msg-a", "job-a", kept)
        registry.register("conv", "msg-b", "job-b", removed)

        assertEquals(1, registry.cancelMessage("conv", "msg-b"))

        assertTrue(removed.isCancelled)
        assertFalse(kept.isCancelled)
    }

    @Test
    fun `removing a conversation cancels every job of that conversation`() {
        val registry = ImageJobRegistry()
        val mine = Job()
        val other = Job()
        registry.register("conv-a", "msg", "job-a", mine)
        registry.register("conv-b", "msg", "job-b", other)

        assertEquals(1, registry.cancelConversation("conv-a"))

        assertTrue(mine.isCancelled)
        assertFalse(other.isCancelled)
    }

    @Test
    fun `a settled job is forgotten and cannot be cancelled twice`() {
        val registry = ImageJobRegistry()
        val job = Job()
        registry.register("conv", "msg", "job", job)
        assertTrue(registry.isActive("job"))

        registry.complete("job")

        assertFalse(registry.isActive("job"))
        assertEquals(null, registry.cancel("job"))
        assertFalse(job.isCancelled)
    }

    @Test
    fun `re-registering an id cancels the previous job`() {
        val registry = ImageJobRegistry()
        val previous = Job()
        val replacement = Job()
        registry.register("conv", "msg", "job", previous)

        registry.register("conv", "msg", "job", replacement)

        assertTrue(previous.isCancelled)
        assertFalse(replacement.isCancelled)
    }
}
