package uk.jnna.chat.ui.settings.datacontrol

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import uk.jnna.chat.ui.theme.AgoraDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator

@Composable
internal fun NativeDataProgressDialog(title: String) {
    AgoraDialog(
        containerColor = Color.Transparent,
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Box(
                modifier = Modifier.fillMaxWidth().height(64.dp),
                contentAlignment = Alignment.Center,
            ) {
                MotionAwareCircularProgressIndicator()
            }
        },
        confirmButton = { },
    )
}
