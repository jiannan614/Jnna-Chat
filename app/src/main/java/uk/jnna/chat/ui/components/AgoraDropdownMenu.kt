package uk.jnna.chat.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import uk.jnna.chat.ui.motion.pressFeedback
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.LocalAppearanceEffects
import uk.jnna.chat.ui.theme.PopupBackdropBlur
import uk.jnna.chat.ui.theme.glassSurface

/*
 * Every dropdown in the app goes through these wrappers, which own the menu geometry: a 24dp menu
 * corner and a 24dp item highlight corner (a capsule at the 48dp item height). Each item's ripple is
 * inset by DROPDOWN_ITEM_INSET from the menu's sides; Material already leaves the same 8dp above the
 * first and below the last item.
 */

/** Corner radius shared by every menu container and every item highlight. */
internal val DROPDOWN_CORNER = 24.dp

internal val DROPDOWN_MENU_SHAPE = RoundedCornerShape(DROPDOWN_CORNER)

internal val DROPDOWN_ITEM_SHAPE = RoundedCornerShape(DROPDOWN_CORNER)

/** Gap between a menu's edge and its items' highlight; equals Material's fixed vertical padding. */
internal val DROPDOWN_ITEM_INSET = 8.dp

/** Material's horizontal item padding (12dp) less the inset, so item text stays where it was. */
private val DROPDOWN_ITEM_CONTENT_PADDING = PaddingValues(horizontal = 12.dp - DROPDOWN_ITEM_INSET)

@Composable
fun AgoraDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = false),
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Every menu in the app goes through here, so the glass material reaches the top-bar menu, the
    // model picker, the attachment card and every settings dropdown at once. The popup window is
    // transparent, which is what lets the pane show the live screen behind it instead of a grey
    // plate; glass off falls back to the caller's solid container colour.
    val glassEnabled = LocalAppearanceEffects.current.glassEnabled
    // A focusable popup steals window focus, and Android then dismisses the IME: opening the top-bar
    // menu while typing closed the keyboard. Menus are pointer-only surfaces, so they run as
    // non-focusable popups and close on outside tap / back press instead.
    if (expanded && !properties.focusable) {
        BackHandler(onBack = onDismissRequest)
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = if (glassEnabled) {
            modifier
                // A near-solid frosted base. Material paints its own faint plate over the Surface
                // (visible as a sharp rectangle inset inside the glass), and any translucent pane
                // shows it; a fill in the same colour as that plate makes it disappear.
                .background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    DROPDOWN_MENU_SHAPE,
                )
                .glassSurface(DROPDOWN_MENU_SHAPE, GlassWeight.THICK, backdrop = true)
        } else {
            modifier
        },
        offset = offset,
        shape = DROPDOWN_MENU_SHAPE,
        containerColor = if (glassEnabled) Color.Transparent else containerColor,
        // Tonal elevation paints a second, rectangular plate inside the glass pane — the "double
        // layer" that made the top-bar menu look like a photo in a frame. The pane owns the fill.
        tonalElevation = if (glassEnabled) 0.dp else tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        // The popup is its own window, so the blur has to be applied from inside it. Menus keep
        // their near-solid base (see the note above) — the blur softens the few percent that does
        // show through, it is not there to make the menu transparent.
        content = {
            PopupBackdropBlur()
            content()
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExposedDropdownMenuBoxScope.AgoraExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    matchAnchorWidth: Boolean = true,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glassEnabled = LocalAppearanceEffects.current.glassEnabled
    ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = if (glassEnabled) {
            modifier
                .background(
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    DROPDOWN_MENU_SHAPE,
                )
                .glassSurface(DROPDOWN_MENU_SHAPE, GlassWeight.THICK, backdrop = true)
        } else {
            modifier
        },
        scrollState = scrollState,
        matchAnchorWidth = matchAnchorWidth,
        shape = DROPDOWN_MENU_SHAPE,
        containerColor = if (glassEnabled) Color.Transparent else containerColor,
        tonalElevation = if (glassEnabled) 0.dp else tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        // The popup is its own window, so the blur has to be applied from inside it. Menus keep
        // their near-solid base (see the note above) — the blur softens the few percent that does
        // show through, it is not there to make the menu transparent.
        content = {
            PopupBackdropBlur()
            content()
        },
    )
}

/**
 * A dropdown item whose highlight is inset from the menu sides and clipped to a capsule. Use only
 * inside [AgoraDropdownMenu] or [AgoraExposedDropdownMenu].
 */
@Composable
fun AgoraDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors = MenuDefaults.itemColors(),
    contentPadding: PaddingValues = DROPDOWN_ITEM_CONTENT_PADDING,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        // Padding and clip come before DropdownMenuItem's own clickable, so the ripple is both
        // inset and clipped to the item shape. The scale layer sits outside both, so the whole
        // cell gives way under the finger instead of just its contents.
        modifier = modifier
            .pressFeedback(source)
            .padding(horizontal = DROPDOWN_ITEM_INSET)
            .clip(DROPDOWN_ITEM_SHAPE),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = source,
    )
}
