package uk.jnna.chat.viewmodel

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract for the wiring that unit tests cannot exercise end-to-end (it needs a provider, a
 * database and a stream). Each assertion corresponds to one way the memory feature has to integrate:
 * the two cost paths, the terminal extraction, and the three strip points.
 */
class MemoryPromptInjectionContractTest {
    private val builder = source("viewmodel/GenerationRequestBuilder.kt")
    private val manager = source("viewmodel/GenerationManager.kt")
    private val apiPath = source("viewmodel/GenerationApiPathBuilder.kt")
    private val bubble = source("ui/chat/message/AssistantMessageContent.kt")

    @Test
    fun `resolver path prices and sends the same memory-appended prompt`() {
        val resolver = builder.substringAfter("private fun createRequestResolver(")
        val applyAt = resolver.indexOf("MemoryPromptSection.applyTo(")
        val estimateAt = resolver.indexOf("estimateFixed(")
        val sendAt = resolver.indexOf("systemPrompt = systemPrompt")

        assertTrue("memory must be applied in the resolver", applyAt >= 0)
        assertTrue("cost must be estimated from the composed prompt", estimateAt > applyAt)
        assertTrue("the wire must carry the same composed prompt", sendAt > applyAt)
        assertTrue(resolver.contains("systemPrompt = systemPrompt,"))
        assertFalse(resolver.contains("systemPrompt = resolved.systemPrompt"))
    }

    @Test
    fun `projection path composes memory for the context indicator`() {
        val projection = builder.substringAfter("captureContextProjectionSnapshot(")
            .substringBefore("private fun buildGenerationPair(")
        assertTrue(projection.contains("MemoryPromptSection.applyTo(resolved.systemPrompt, memory)"))
        assertTrue(projection.contains("memoryInjection = memory"))
    }

    @Test
    fun `non-resolver path composes memory into the effective prompt`() {
        val branch = builder.substringAfter("} else resolvedPromptOverride?.let { override ->")
            .substringBefore("} ?: run {")
        assertTrue(branch.contains("MemoryPromptSection.applyTo(override.systemPrompt, memory)"))
        assertTrue(branch.contains("memoryInjection = memory"))
    }

    @Test
    fun `both switches gate the injection and the master switch wins`() {
        val helper = builder.substringAfter("private suspend fun memoryInjectionFor(")
            .substringBefore("private fun createRequestResolver(")
        assertTrue(helper.contains("if (!settings.memoryEnabled.value) return null"))
        assertTrue(helper.contains("settings.memoryAutoWrite.value"))
    }

    @Test
    fun `compaction and title generation never receive memory`() {
        val compactPath = builder.substringAfter("private suspend fun resolveStandardSystemPromptForCompact(")
            .substringBefore("private suspend fun capturePromptTemplate(")
        assertFalse(compactPath.contains("MemoryPromptSection"))
        assertFalse(source("viewmodel/ConversationTitleGenerator.kt").contains("MemoryPromptSection"))
    }

    @Test
    fun `terminal step strips before persisting and hands ops to the effect executor`() {
        assertTrue(manager.contains("MemoryMarkup.extractAndStrip(projected.text)"))
        assertTrue(manager.contains("projected.copy(text = memoryParse.text)"))
        assertTrue(manager.contains("memoryOps = terminalMemoryOps"))
        assertTrue(manager.contains("memoryRefs = config.memoryInjection?.refToRowId.orEmpty()"))
    }

    @Test
    fun `memory markup never reaches a bubble or a replayed turn`() {
        assertTrue(bubble.contains("MemoryMarkup.stripForDisplay("))
        assertTrue(apiPath.contains("MemoryMarkup.containsMarkup(text)"))
        assertTrue(apiPath.contains("MemoryMarkup.stripForDisplay(text)"))
    }

    private fun source(relative: String): String {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            val candidate = File(directory, "app/src/main/java/uk/jnna/chat/$relative")
            if (candidate.isFile) return candidate.readText()
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate $relative")
    }
}
