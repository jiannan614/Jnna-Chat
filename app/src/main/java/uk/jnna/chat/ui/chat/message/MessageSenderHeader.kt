package uk.jnna.chat.ui.chat.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.jnna.chat.ui.theme.ChatType

/** The presenter's identity style, resolved from the member table by [name] (§11 item 3). */
internal data class GroupMemberStyle(
    val roleLabel: String,
    val color: Int,
)

/**
 * Member styles for the message headers.
 *
 * A message row only stores `senderName`/`senderAvatar` (§6.3), so the role label and the member's
 * colour cannot come from the row itself. The chat screen publishes them once, keyed by name, and
 * the pure message composables read them — the same seam the memory card uses.
 */
internal val LocalGroupMemberStyles = compositionLocalOf<Map<String, GroupMemberStyle>> { emptyMap() }

/**
 * The header above a group member's reply (§11, D11).
 *
 * The owner's rule is deliberately asymmetric: a member **with** an avatar shows the avatar, the
 * name and the role label, while a member **without** one shows only the name and the message — no
 * colour block, no initial, no generated placeholder. The member colour is only ever used for the
 * name text and the role-label chip, never to fake an avatar.
 */
@Composable
internal fun MessageSenderHeader(name: String, avatarUri: String?, speaking: Boolean = false) {
    val style = LocalGroupMemberStyles.current[name]
    val accent = style?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = 6.dp),
    ) {
        if (!avatarUri.isNullOrBlank()) {
            coil.compose.AsyncImage(
                model = avatarUri,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = name,
            style = ChatType.meta,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
        // §11 状态点：主人 2026-11-28 定为「发言中」而不是在线/离线——应用没有 presence 数据源，
        // 而"这条回复还在生成"是真实且已存在的信号。
        if (speaking) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(accent.copy(alpha = 0.85f), CircleShape),
            )
        }
        val roleLabel = style?.roleLabel?.takeIf { it.isNotBlank() }
        if (roleLabel != null) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = roleLabel,
                style = ChatType.meta,
                color = accent,
                modifier = Modifier
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
