package uk.jnna.chat.tunnel

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jnna.chat.data.StartupAutoEnableStore
import uk.jnna.chat.data.TunnelNodeStore
import uk.jnna.chat.data.TunnelSelectionStore
import uk.jnna.chat.data.TunnelUriParser

/**
 * 48: "上次开着，这次也要开着" — and never silently.
 *
 * The remembered state is the stored selection key, so the cases worth pinning are the ones where it
 * disagrees with reality: the switch is off, no tunnel was on, the node was deleted, the engine
 * refuses. Every one of them must end with a sentence a user can read, not with a tunnel that simply
 * is not there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TunnelAutoStartTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val uri =
        "vless://11111111-2222-3333-4444-555555555555@example.com:443" +
            "?security=tls&sni=example.com&type=tcp#n"

    private class FakeEngine(private val failOnStart: Boolean = false) : TunnelEngine {
        override var isRunning: Boolean = false
            private set

        override fun start(config: String) {
            if (failOnStart) throw IllegalStateException("engine refused the config")
            isRunning = true
        }

        override fun stop() {
            isRunning = false
        }
    }

    private fun autoStart(
        engine: TunnelEngine = FakeEngine(),
    ): Triple<TunnelAutoStart, TunnelEngineController, Pair<TunnelNodeStore, TunnelSelectionStore>> {
        val controller = TunnelEngineController(
            engineFactory = { engine },
            applyProxy = { },
            restoreProxy = { },
        )
        val nodes = TunnelNodeStore(context)
        val selection = TunnelSelectionStore(context)
        val subject = TunnelAutoStart(
            context = context,
            autoEnable = StartupAutoEnableStore(context),
            nodes = nodes,
            selection = selection,
            controller = controller,
        )
        return Triple(subject, controller, nodes to selection)
    }

    @After
    fun tearDown() {
        TunnelAutoStartStatus.clear()
        runBlocking {
            TunnelNodeStore(context).clear()
            TunnelSelectionStore(context).clear()
            StartupAutoEnableStore(context).set(true)
        }
    }

    @Test
    fun `a switch that is off starts nothing`() = runBlocking {
        val (subject, controller, stores) = autoStart()
        val (nodes, selection) = stores
        val added = nodes.import(TunnelUriParser.parseAll(uri))
        selection.select(added.first().dedupeKey)
        StartupAutoEnableStore(context).set(false)

        subject.runIfNeeded()

        assertEquals(TunnelState.Off, controller.state)
        assertNull(TunnelAutoStartStatus.failure.value)
    }

    @Test
    fun `no remembered tunnel means nothing happens at all`() = runBlocking {
        val (subject, controller, stores) = autoStart()
        stores.first.import(TunnelUriParser.parseAll(uri))

        subject.runIfNeeded()

        assertEquals(TunnelState.Off, controller.state)
        assertNull(TunnelAutoStartStatus.failure.value)
        assertNull(TunnelAutoStartStatus.startedNode.value)
    }

    @Test
    fun `the tunnel that was on last time comes back`() = runBlocking {
        val (subject, controller, stores) = autoStart()
        val (nodes, selection) = stores
        val added = nodes.import(TunnelUriParser.parseAll(uri))
        selection.select(added.first().dedupeKey)

        subject.runIfNeeded()

        assertTrue("expected running, was ${controller.state}", controller.state is TunnelState.Running)
        assertEquals(added.first().name, TunnelAutoStartStatus.startedNode.value)
        assertNull(TunnelAutoStartStatus.failure.value)
    }

    @Test
    fun `a deleted node is reported instead of silently skipped`() = runBlocking {
        val (subject, controller, stores) = autoStart()
        val (nodes, selection) = stores
        val added = nodes.import(TunnelUriParser.parseAll(uri))
        selection.select(added.first().dedupeKey)
        nodes.remove(added.first().dedupeKey)

        subject.runIfNeeded()

        assertEquals(TunnelState.Off, controller.state)
        val failure = TunnelAutoStartStatus.failure.value
        assertNotNull("the reason must be recorded", failure)
        assertTrue("must say the node is gone: $failure", failure!!.contains("节点"))
    }

    @Test
    fun `a refused start keeps its reason`() = runBlocking {
        val (subject, controller, stores) = autoStart(FakeEngine(failOnStart = true))
        val (nodes, selection) = stores
        val added = nodes.import(TunnelUriParser.parseAll(uri))
        selection.select(added.first().dedupeKey)

        subject.runIfNeeded()

        assertTrue(controller.state is TunnelState.Failed)
        val failure = TunnelAutoStartStatus.failure.value
        assertTrue("reason must reach the dialog: $failure", failure!!.contains("engine refused the config"))
    }
}
