package uk.jnna.chat.ui.components

import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

internal val BottomSheetMaxWidth = 640.dp

/** Top-corner shape shared by every bottom sheet in the app (Material's 28dp extra-large corner). */
internal val BOTTOM_SHEET_SHAPE = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/**
 * Finds the Window that hosts [view], walking up the view tree.
 *
 * Compose's dialog/sheet content is added to a `DialogLayout`, which *is* the `DialogWindowProvider`
 * and becomes `LocalView.current` itself — not its parent. The old `LocalView.current.parent as?
 * DialogWindowProvider` lookup therefore returned null for every dialog, which silently turned the
 * edge-to-edge fix, the dim reset and (later) the backdrop blur into no-ops. Searching the chain
 * covers both shapes: provider-on-self and provider-on-a-wrapper.
 */
internal fun findDialogWindow(view: android.view.View): android.view.Window? {
    var node: android.view.View? = view
    var depth = 0
    while (node != null && depth < 8) {
        (node as? DialogWindowProvider)?.let { return it.window }
        node = node.parent as? android.view.View
        depth++
    }
    return null
}

/**
 * Restores edge-to-edge / transparent navigation bar inside a Compose dialog window
 * ([ModalBottomSheet], [androidx.compose.ui.window.Dialog], popups).
 *
 * Such composables render in their **own** Window, which does not inherit the Activity window's
 * edge-to-edge config. On API 29+ the new window defaults `isNavigationBarContrastEnforced = true`,
 * so the system paints a translucent scrim behind the nav bar — making it look opaque even though
 * the Activity set it transparent. Call this as the first line inside the dialog/sheet content.
 */
@Composable
fun DialogWindowEdgeToEdge() {
    val window = findDialogWindow(LocalView.current) ?: return
    SideEffect {
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }
}

/**
 * Removes Android's independently applied Dialog dim layer. The owning Compose surface must draw
 * and animate its own backdrop/scrim so window creation cannot introduce a one-frame black flash.
 */
@Composable
fun DialogWindowNoSystemDim() {
    val window = findDialogWindow(LocalView.current) ?: return
    SideEffect {
        window.setDimAmount(0f)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
}

/** Lets Compose own the complete enter/exit motion instead of combining it with a platform
 * window animation whose direction can vary as adjacent dialog windows are removed. */
@Composable
fun DialogWindowNoSystemAnimation() {
    val window = findDialogWindow(LocalView.current) ?: return
    SideEffect {
        window.setWindowAnimations(0)
    }
}

/**
 * Keeps the soft keyboard on screen when a dialog or sheet opens over a text field.
 *
 * A fresh dialog window has `SOFT_INPUT_STATE_UNSPECIFIED`, which lets the system hide the IME as
 * soon as the new window takes focus — the composer collapses under the user's finger and the whole
 * page re-lays out. `STATE_UNCHANGED` leaves the IME exactly as it was; `ADJUST_NOTHING` stops the
 * window from resizing behind our own inset handling.
 */
@Composable
fun DialogWindowKeepKeyboard() {
    val window = findDialogWindow(LocalView.current) ?: return
    SideEffect {
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
        )
    }
}
