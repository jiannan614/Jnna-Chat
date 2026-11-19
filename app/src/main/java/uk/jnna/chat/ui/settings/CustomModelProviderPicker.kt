package uk.jnna.chat.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.ui.components.providerIcon
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.components.AgoraExposedDropdownMenu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomModelProviderPicker(
    customModelProvider: String,
    customModelProviderMenuExpanded: Boolean,
    providerChoices: List<String>,
    onExpandedChange: (Boolean) -> Unit,
    onProviderChange: (String) -> Unit,
) {
    ExposedDropdownMenuBox(
        expanded = customModelProviderMenuExpanded,
        onExpandedChange = { onExpandedChange(it) },
    ) {
        OutlinedTextField(
            value = customModelProvider,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.embedding_provider_label)) },
            leadingIcon = {
                val iconRes = providerIcon(customModelProvider)
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(
                    expanded = customModelProviderMenuExpanded
                )
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .menuAnchor(
                    type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                    enabled = true,
                )
                .fillMaxWidth(),
        )
        AgoraExposedDropdownMenu(
            expanded = customModelProviderMenuExpanded,
            onDismissRequest = {
                onExpandedChange(false)
            },
            matchAnchorWidth = false,
        ) {
            providerChoices.forEach { providerName ->
                AgoraDropdownMenuItem(
                    text = { Text(providerName) },
                    onClick = {
                        onProviderChange(providerName)
                        onExpandedChange(false)
                    },
                    leadingIcon = {
                        val iconRes = providerIcon(providerName)
                        Icon(
                            painterResource(iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            }
        }
    }
}
