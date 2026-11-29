package uk.jnna.chat.ui.chat.bottombar

import androidx.compose.foundation.ScrollState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import uk.jnna.chat.model.ContextBudget
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import uk.jnna.chat.ui.motion.rememberIdentityClipWidth
import uk.jnna.chat.R
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.components.AgoraExposedDropdownMenu
import uk.jnna.chat.ui.components.IosIconButton

internal const val CHAT_DROPDOWN_MENU_ICON_SIZE_DP = 24

private val MODEL_SELECTOR_HEIGHT = 32.dp
private val MODEL_SELECTOR_PADDING = 6.dp
internal val COMPOSER_SEND_BUTTON_GAP = 12.dp

/** The only flexible child of the control row; the space left in the row caps its width. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RowScope.ComposerModelSelector(
    displayText: String,
    isModelValid: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    onDismissRequest: () -> Unit,
    enabled: Boolean = true,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp)
    BoxWithConstraints(modifier = Modifier.weight(1f, fill = false)) {
        val availableWidth = if (constraints.hasBoundedWidth) maxWidth else Dp.Unspecified
        val labelMaxWidth = if (availableWidth.isSpecified) availableWidth - MODEL_SELECTOR_PADDING * 2 else Dp.Unspecified
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        // The final button width, measured on its own so that no animated value ever constrains the
        // button or its label: 8 dp padding on each side, the button's minimum width, and the space
        // left in the controls group.
        val targetWidth = with(density) {
            val labelWidth = textMeasurer.measure(
                text = AnnotatedString(displayText),
                style = labelStyle,
                maxLines = 1,
                softWrap = false,
            ).size.width.toDp()
            (labelWidth + MODEL_SELECTOR_PADDING * 2)
                .coerceAtLeast(ButtonDefaults.MinWidth)
                .let { width -> if (availableWidth.isSpecified) width.coerceAtMost(availableWidth) else width }
        }
        val clipWidth = rememberIdentityClipWidth(
            identity = displayText,
            targetWidth = targetWidth,
            allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions,
        )
        ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = {}) {
            // The slot takes the clip width, so the controls after it follow the visible edge, and one
            // start-anchored rounded clip cuts the whole button, ripple included, at that edge.
            Box(
                modifier = Modifier
                    .height(MODEL_SELECTOR_HEIGHT)
                    .width(clipWidth)
                    .clip(RoundedCornerShape(50)),
            ) {
                TextButton(
                    onClick = onClick,
                    enabled = enabled,
                    modifier = Modifier
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .size(targetWidth, MODEL_SELECTOR_HEIGHT)
                        .menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled),
                    contentPadding = PaddingValues(MODEL_SELECTOR_PADDING),
                ) {
                    Crossfade(
                        targetState = displayText,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        label = "composerModelSelector",
                    ) { label ->
                        // Each label keeps its own width while it fades, so an outgoing longer name is
                        // cut only by the moving clip; it ellipsizes only past the space left.
                        Text(
                            text = label,
                            style = labelStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isModelValid) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier
                                .wrapContentWidth(Alignment.Start, unbounded = true)
                                .widthIn(max = labelMaxWidth),
                        )
                    }
                }
            }
            AgoraExposedDropdownMenu(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                expanded = expanded && enabled,
                onDismissRequest = onDismissRequest,
                matchAnchorWidth = false,
                content = menuContent,
            )
        }
    }
}

/**
 * Compact capability switch shown beside the model name.
 *
 * State is carried by colour only: an enabled capability is drawn in the theme accent, a disabled
 * one drops to a low-contrast grey. That keeps the composer row narrow while still answering "what
 * will this request actually carry?" without opening the drawer.
 */
@Composable
internal fun ComposerCapabilityToggle(
    active: Boolean,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconRes: Int? = null,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }
    IosIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(28.dp),
    ) {
        when {
            iconRes != null -> Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(17.dp),
            )
            icon != null -> Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
internal fun ComposerModelMenuItem(displayText: String, selected: Boolean, onClick: () -> Unit) {
    AgoraDropdownMenuItem(
        text = { Text(displayText) },
        leadingIcon = {
            if (selected) Icon(Icons.Default.Check, null, Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
            else Spacer(Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp))
        },
        onClick = onClick,
    )
}

/**
 * The ring in the control row. It reports usage, not detail: tapping it opens the context
 * breakdown dialog, where the same numbers are broken down. The old dropdown duplicated that card
 * above the input.
 */
@Composable
internal fun ComposerContextIndicator(
    estimatedTokens: Int?,
    tokenBudget: Int?,
    compactThresholdPercent: Int = 90,
    compactEnabled: Boolean = true,
    systemPromptTokens: Int = 0,
    toolTokens: Int = 0,
    showBreakdown: Boolean = true,
    expanded: Boolean,
    onClick: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val available = estimatedTokens != null && tokenBudget != null
    val overCompactThreshold = showBreakdown && estimatedTokens != null && tokenBudget != null &&
        contextUsageExceedsCompactThreshold(estimatedTokens, tokenBudget, compactThresholdPercent)
    val contextProgressColor = if (overCompactThreshold) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val contextProgressTarget = if (estimatedTokens == null || tokenBudget == null || tokenBudget <= 0) 0f
        else (estimatedTokens.toFloat() / tokenBudget).coerceIn(0f, 1f)
    val contextProgress by animateFloatAsState(
        targetValue = contextProgressTarget,
        animationSpec = if (motionPolicy.allowContinuousMotion) tween(durationMillis = 400) else snap(),
        label = "contextProgress",
    )
    val title = stringResource(R.string.context_title)
    val usage = if (available) stringResource(
        R.string.context_usage_messages,
        ContextBudget.compactLabel(estimatedTokens),
        ContextBudget.compactLabel(tokenBudget),
    ) else stringResource(R.string.unknown)
    IosIconButton(
        onClick = onClick,
        enabled = available,
        modifier = Modifier
            .size(28.dp)
            .semantics { contentDescription = title; stateDescription = usage },
    ) {
        CircularProgressIndicator(
            progress = { if (available) contextProgress else 0f },
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.5.dp,
            color = contextProgressColor,
        )
    }
}

/**
 * Usage headline plus the segmented bar. Shared by the context indicator's own popup and the plus
 * card, so the two readouts can never drift apart.
 */
@Composable
internal fun ContextUsageCard(
    estimatedTokens: Int?,
    tokenBudget: Int?,
    compactThresholdPercent: Int = 90,
    compactEnabled: Boolean = true,
    systemPromptTokens: Int = 0,
    toolTokens: Int = 0,
    showBreakdown: Boolean = true,
    compactLegend: Boolean = false,
    /**
     * Exact counts and a one-decimal percentage. The drawer is the detail surface, so it shows the
     * real numbers instead of the compact "~230K" transcription used on the composer ring.
     */
    exact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val available = estimatedTokens != null && tokenBudget != null
    val overCompactThreshold = showBreakdown && estimatedTokens != null && tokenBudget != null &&
        contextUsageExceedsCompactThreshold(estimatedTokens, tokenBudget, compactThresholdPercent)
    val usage = if (available) {
        if (exact) {
            val numbers = java.text.NumberFormat.getIntegerInstance()
            stringResource(
                R.string.context_usage_exact,
                numbers.format(estimatedTokens),
                numbers.format(tokenBudget),
            )
        } else {
            stringResource(
                R.string.context_usage_messages,
                ContextBudget.compactLabel(estimatedTokens),
                ContextBudget.compactLabel(tokenBudget),
            )
        }
    } else {
        stringResource(R.string.unknown)
    }
    val usagePercent = if (available) {
        if (exact) {
            val share = if (tokenBudget <= 0) 0.0 else estimatedTokens * 100.0 / tokenBudget
            String.format(java.util.Locale.getDefault(), "%.1f%%", share)
        } else {
            java.text.NumberFormat.getPercentInstance()
                .format(contextUsagePercent(estimatedTokens, tokenBudget) / 100.0)
        }
    } else {
        null
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // "Context" stays the anchor's accessibility label; the usage heads the card.
            Text(text = usage, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.weight(1f))
            if (usagePercent != null) {
                Spacer(Modifier.width(12.dp))
                Text(text = usagePercent, style = MaterialTheme.typography.titleSmall)
            }
        }
        ContextCompositionBar(
            systemPromptTokens = systemPromptTokens,
            toolTokens = toolTokens,
            messageTokens = ((estimatedTokens ?: 0) - systemPromptTokens - toolTokens).coerceAtLeast(0),
            tokenBudget = tokenBudget ?: 0,
            compactThresholdPercent = compactThresholdPercent,
            compactEnabled = compactEnabled,
            overCompactThreshold = overCompactThreshold,
            showBreakdown = showBreakdown,
            compactLegend = compactLegend,
        )
    }
}

fun Modifier.verticalScrollbar(
    scrollState: ScrollState,
    color: Color,
    width: androidx.compose.ui.unit.Dp = 3.dp,
    // The track starts this far below the top edge, e.g. to stay clear of a rounded container corner.
    topInset: androidx.compose.ui.unit.Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    if (scrollState.maxValue > 0) {
        val viewPortHeight = size.height
        val trackTop = topInset.toPx().coerceAtMost(viewPortHeight)
        val trackHeight = viewPortHeight - trackTop
        val totalHeight = scrollState.maxValue + viewPortHeight
        val thumbHeight = (viewPortHeight / totalHeight) * trackHeight
        val thumbOffset = trackTop + (scrollState.value / totalHeight.toFloat()) * trackHeight
        drawRoundRect(color = color, topLeft = Offset(size.width - width.toPx() - 4.dp.toPx(), thumbOffset), size = Size(width.toPx(), thumbHeight), cornerRadius = CornerRadius(width.toPx() / 2))
    }
}

@Composable
internal fun NativeSearchMenuItem(
    checked: Boolean,
    provider: String,
    enabled: Boolean = true,
    iconRes: Int = R.drawable.provider_openai,
    labelRes: Int = R.string.openai_search,
    hint: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    AgoraDropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(CHAT_DROPDOWN_MENU_ICON_SIZE_DP.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(stringResource(labelRes))
                    if (hint != null) {
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                ProviderBadge(provider)
            }
        },
        trailingIcon = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                modifier = Modifier.scale(0.7f),
            )
        },
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
    )
}

@Composable
internal fun ProviderBadge(provider: String) {
    val badgeColor = when (provider.lowercase()) {
        "google", "gemini", "openai" -> MaterialTheme.colorScheme.onPrimaryContainer
        "anthropic" -> Color(0xFFD97757)
        else -> MaterialTheme.colorScheme.primary
    }
    val badgeBackground = when (provider.lowercase()) {
        "google", "gemini", "openai" -> MaterialTheme.colorScheme.primaryContainer
        else -> badgeColor.copy(alpha = 0.15f)
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = badgeBackground
    ) {
        Text(
            provider,
            style = ChatType.micro,
            color = badgeColor,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

/**
 * Share of the whole window already used by the system prompt, tools and messages, rounded to a
 * whole percent. The compaction reserve is not usage, so it is not counted.
 */
internal fun contextUsagePercent(estimatedTokens: Int, tokenBudget: Int): Int =
    if (tokenBudget <= 0) 0 else Math.round(estimatedTokens.coerceAtLeast(0) * 100.0 / tokenBudget).toInt()

internal fun contextUsageAtCapacity(estimatedTokens: Int, tokenBudget: Int): Boolean =
    tokenBudget > 0 && estimatedTokens >= tokenBudget
