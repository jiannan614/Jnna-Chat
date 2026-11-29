package uk.jnna.chat.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import uk.jnna.chat.ui.theme.agoraSheetGlass
import uk.jnna.chat.ui.theme.rememberCrossWindowBlurSupport
import uk.jnna.chat.ui.theme.SheetBackdropBlur

/** Test hook: the pane is the sheet, so its bounds must be the sheet's, never the window's. */
internal const val AGORA_SHEET_PANE_TAG = "agoraSheetPane"

/**
 * The app's modal bottom sheet: one window setup, one pane, one blur probe.
 *
 * Every direct `ModalBottomSheet` call used to repeat the same four lines — transparent container,
 * `agoraSheetGlass()` on the modifier, edge-to-edge, kill the system dim — and they had already
 * drifted. It also could not blur its backdrop, because the glass modifier is *evaluated* at the
 * call site (in the activity window) while it is *applied* inside the sheet's own window.
 *
 * [SheetBackdropBlur] is emitted inside the content, where the sheet window exists, so the blur is
 * real; [rememberCrossWindowBlurSupport] decides how dense the pane is. Splitting the two is the
 * only way to get both right.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgoraModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val blurred = rememberCrossWindowBlurSupport()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        // Never paint material on this modifier: Material3 applies it to the window-filling box,
        // not to the sheet. Doing so turned the pane into a full-screen plate — under the native
        // style the sheet colour covered the status bar (a black/white window with the sheet
        // floating transparent on top), and under glass the whole screen ran the material and its
        // blur every frame, which is what froze the sheet until the app was killed.
        modifier = modifier,
        sheetState = sheetState,
        shape = BOTTOM_SHEET_SHAPE,
        containerColor = Color.Transparent,
        // The pane below is the sheet. No second surface, no second dim.
        dragHandle = null,
        // Insets belong to the padded content, not to the pane: with the default the glass stops
        // above the navigation bar and leaves a transparent strip under it. Every caller already
        // pads its own content, so the sheet contributes nothing.
        contentWindowInsets = { WindowInsets(0) },
    ) {
        DialogWindowEdgeToEdge()
        DialogWindowKeepKeyboard()
        // The platform dim is replaced by the shell's own translucent pane; leaving it on makes a
        // blurred backdrop look dirty instead of frosted.
        DialogWindowNoSystemDim()
        SheetBackdropBlur()
        // Exactly the sheet's own area, never the window's: this is the surface the material was
        // always meant to describe.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(AGORA_SHEET_PANE_TAG)
                .agoraSheetGlass(behindBlurred = blurred),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BottomSheetDefaults.DragHandle()
                content()
            }
        }
    }
}
