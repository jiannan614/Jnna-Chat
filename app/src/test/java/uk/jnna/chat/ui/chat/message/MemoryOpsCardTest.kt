package uk.jnna.chat.ui.chat.message

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.jnna.chat.R
import uk.jnna.chat.data.local.MemoryOpRecordEntity
import uk.jnna.chat.data.local.MemoryOpRecordView

/**
 * The card's contract in the reply: collapsed by default, one row per record, and the disable
 * action only on a row that is still being injected.
 *
 * The strike-through itself cannot be asserted through semantics, so what is pinned here is the
 * state that produces it — `enabled=false` both loses the action and (per `MemoryOpsCard`) renders
 * grey + `TextDecoration.LineThrough`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MemoryOpsCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val resources get() = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    private fun record(
        id: String,
        op: String,
        content: String,
        rowId: String = "row-$id",
        enabled: Boolean = true,
    ) = MemoryOpRecordView(
        id = id,
        messageId = "reply-1",
        conversationId = "conv-1",
        op = op,
        rowId = rowId,
        content = content,
        createdAt = 1L,
        enabled = enabled,
    )

    private fun setContent(
        records: List<MemoryOpRecordView>,
        onDisable: (String, String) -> Unit = { _, _ -> },
    ) {
        val presenter = MemoryOpsPresenter(
            opsFor = { flowOf(records) },
            disable = { rowId, conversationId ->
                onDisable(rowId, conversationId)
                true
            },
        )
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMemoryOpsPresenter provides presenter) {
                    MemoryOpsCard(messageId = "reply-1")
                }
            }
        }
    }

    @Test
    fun cardStartsCollapsedAndExpandsToShowTheRememberedText() {
        setContent(listOf(record("1", MemoryOpRecordEntity.OP_SAVE, "主人喜欢深夜写代码")))

        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_saved, 1))
            .assertIsDisplayed()
        // Collapsed: the row's text is not composed at all.
        compose.onNodeWithText("主人喜欢深夜写代码").assertDoesNotExist()

        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_saved, 1))
            .performClick()

        compose.onNodeWithText("主人喜欢深夜写代码").assertIsDisplayed()
    }

    @Test
    fun mixedOperationsUseTheNeutralTitleInsteadOfClaimingEverythingWasRemembered() {
        setContent(
            listOf(
                record("1", MemoryOpRecordEntity.OP_SAVE, "新事实"),
                record("2", MemoryOpRecordEntity.OP_DELETE, "删掉的事实", enabled = false),
            ),
        )

        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_operations, 2))
            .assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_saved, 2))
            .assertDoesNotExist()
    }

    @Test
    fun onlyAnActiveRowOffersTheDisableAction() {
        var disabled: Pair<String, String>? = null
        setContent(
            listOf(
                record("1", MemoryOpRecordEntity.OP_SAVE, "还在记住的", rowId = "row-live"),
                record("2", MemoryOpRecordEntity.OP_SAVE, "已经停用的", rowId = "row-off", enabled = false),
            ),
            onDisable = { rowId, conversationId -> disabled = rowId to conversationId },
        )
        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_saved, 2))
            .performClick()

        // Two rows carry the text, exactly one carries the action.
        compose.onAllNodes(hasContentDescription(resources.getString(R.string.memory_ops_disable)))
            .assertCountEquals(1)
        compose.onNode(hasContentDescription(resources.getString(R.string.memory_ops_disable)))
            .performClick()

        assertEquals("row-live" to "conv-1", disabled)
    }

    @Test
    fun aReplyWithoutRecordsRendersNothing() {
        setContent(emptyList())

        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_saved, 0))
            .assertDoesNotExist()
        compose.onNodeWithText(resources.getString(R.string.memory_ops_card_title_operations, 0))
            .assertDoesNotExist()
    }
}
