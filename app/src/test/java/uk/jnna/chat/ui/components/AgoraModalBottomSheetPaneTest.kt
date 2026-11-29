package uk.jnna.chat.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.jnna.chat.ui.theme.AgoraTheme
import uk.jnna.chat.ui.theme.AppearanceEffects
import uk.jnna.chat.ui.theme.GlassStyle

/**
 * The sheet's material must describe the sheet, not the window.
 *
 * Material3 applies `ModalBottomSheet`'s `modifier` to a window-filling box. Painting the pane
 * there put a full-screen plate behind a transparent sheet: the native style covered the whole
 * screen (the "black/white window with the background above the screen" report) and the glass
 * styles ran the material over every pixel, which read as a frozen, blurred page with no dialog.
 *
 * This asserts the pane's bounds. A bottom sheet sits at the bottom: its top must be well below the
 * screen's midpoint, which is impossible if the material wrapped the window again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class AgoraModalBottomSheetPaneTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun paneIsTheSheetNotTheWindow() {
        compose.setContent {
            AgoraTheme(
                appearanceEffects = AppearanceEffects(
                    glassEnabled = true,
                    glassStyle = GlassStyle.LIQUID,
                ),
            ) {
                AgoraModalBottomSheet(onDismissRequest = {}) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .padding(16.dp),
                    ) {
                        Text("sheet content")
                    }
                }
            }
        }
        compose.waitForIdle()

        // The sheet lives in its own dialog window, so its own root is the window: measuring in
        // that root is what tells a sheet-sized pane from a window-sized one.
        val node = compose.onNodeWithTag(AGORA_SHEET_PANE_TAG).fetchSemanticsNode()
        val windowHeight = compose.activity.resources.displayMetrics.heightPixels.toFloat()
        val bounds = node.boundsInRoot
        assertTrue(
            "pane starts at ${bounds.top} of $windowHeight — it is painting the window again",
            bounds.top > windowHeight / 2f,
        )
        assertTrue(
            "pane is ${bounds.height} tall on a $windowHeight window — it is not a sheet",
            bounds.height < windowHeight / 2f,
        )
    }
}
