package uk.jnna.chat.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.motion.pressFeedback
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface

/**
 * The drawer's primary action.
 *
 * It is a piece of *tinted glass*, not a filled button with a highlight glued on: the pane paints
 * its own blur-backed body (the same slice every other surface uses) and the accent lives in
 * `accentStrength`, which colours the glass instead of covering it. Earlier attempts either left it
 * a solid brand slab — a foreign object inside a single sheet of material — or only added a rim,
 * which is what "就加个阴影效果就完事了" was reacting to.
 */
@Composable
internal fun DrawerNewChatButton(
    disabled: Boolean,
    onClick: () -> Unit,
    onNewGroup: (() -> Unit)? = null,
) {
    if (onNewGroup == null) {
        DrawerActionPill(
            label = stringResource(R.string.new_chat),
            icon = Icons.Default.Add,
            disabled = disabled,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    // §10: the row is split in half — 新建群聊 on the left, 新建对话 on the right, equal weight.
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        DrawerActionPill(
            label = stringResource(R.string.new_group_chat),
            icon = Icons.Default.Groups,
            disabled = disabled,
            onClick = onNewGroup,
            modifier = Modifier.weight(1f),
        )
        DrawerActionPill(
            label = stringResource(R.string.new_chat),
            icon = Icons.Default.Add,
            disabled = disabled,
            onClick = onClick,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * One half of the drawer's primary action.
 *
 * It is a piece of *tinted glass*, not a filled button with a highlight glued on: the pane paints
 * its own blur-backed body (the same slice every other surface uses) and the accent lives in
 * `accentStrength`, which colours the glass instead of covering it.
 */
@Composable
private fun DrawerActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    disabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val press = remember { MutableInteractionSource() }
    val content by animateColorAsState(
        if (disabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        else MaterialTheme.colorScheme.onSurface,
        tween(300),
        label = "newChatContent",
    )

    Surface(
        onClick = onClick,
        enabled = !disabled,
        modifier = modifier
            .height(42.dp)
            .pressFeedback(press)
            .glassSurface(
                shape = CircleShape,
                weight = GlassWeight.THIN,
                tint = MaterialTheme.colorScheme.primary,
                // Was 0.62 with a solid primary fallback: on a dark drawer the pill came out as a
                // near-white slab with white text on it. Half the accent and a translucent fallback
                // keep it the primary action without lighting up the whole sheet.
                accentStrength = 0.30f,
                interactive = true,
                fallbackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
            ),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = content,
        interactionSource = press,
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = content)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = ChatType.drawerButton,
                color = content,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}
