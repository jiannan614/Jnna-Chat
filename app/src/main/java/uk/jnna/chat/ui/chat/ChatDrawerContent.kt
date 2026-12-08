package uk.jnna.chat.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import uk.jnna.chat.R
import uk.jnna.chat.data.replaceCustomProviderIdsForDisplay
import uk.jnna.chat.ui.chat.search.DrawerSearchBar
import uk.jnna.chat.ui.chat.search.SearchResultItem
import uk.jnna.chat.ui.chat.search.rememberDrawerSearchState
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.ui.components.clearFocusOnTap
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import uk.jnna.chat.ui.motion.pressFeedback
import uk.jnna.chat.ui.theme.ChatType
import uk.jnna.chat.ui.theme.GlassStyle
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.LocalAppearanceEffects
import uk.jnna.chat.ui.theme.glassSurface
import uk.jnna.chat.ui.theme.glassMaterialSpec
import uk.jnna.chat.util.verticalEdgeFade
import uk.jnna.chat.viewmodel.ChatViewModel

internal enum class DrawerConversationIndicator {
    NONE,
    GENERATING,
    UNREAD,
}

internal fun resolveDrawerConversationIndicator(
    isGenerating: Boolean,
    isSelected: Boolean,
    hasUnreadGeneration: Boolean,
): DrawerConversationIndicator = when {
    isGenerating -> DrawerConversationIndicator.GENERATING
    hasUnreadGeneration && !isSelected -> DrawerConversationIndicator.UNREAD
    else -> DrawerConversationIndicator.NONE
}

internal val DrawerEdgeFadeTolerance = 2.dp

internal fun isDrawerListAtTop(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffsetPx: Int,
    tolerancePx: Int,
): Boolean =
    firstVisibleItemIndex == 0 &&
        firstVisibleItemScrollOffsetPx <= tolerancePx.coerceAtLeast(0)

internal fun isDrawerListAtBottom(
    totalItemsCount: Int,
    lastVisibleItemIndex: Int?,
    lastVisibleItemEndOffsetPx: Int?,
    viewportEndOffsetPx: Int,
    tolerancePx: Int,
): Boolean {
    if (totalItemsCount == 0) return true
    return lastVisibleItemIndex == totalItemsCount - 1 &&
        lastVisibleItemEndOffsetPx != null &&
        lastVisibleItemEndOffsetPx <= viewportEndOffsetPx + tolerancePx.coerceAtLeast(0)
}

/**
 * How far the drawer's glass plate is pushed past the screen on its top, left and bottom edges.
 *
 * The pane covers the screen exactly, so every rim/bloom/shadow it draws lands *on* a screen edge
 * and reads as a border ("大屏手机上还是能看到边边"). Drawing the plate 20 dp larger moves those
 * strokes off-screen; the window clips the excess. The right edge is deliberately not expanded —
 * that one is faded by [drawerFeather] instead.
 */
internal val DrawerPaneBleed = 20.dp

/**
 * Width of the drawer's right-edge fade, per material.
 *
 * Liquid glass is mostly a thin film over a wallpaper slice (0.30/0.20), so a 32 dp ramp is enough
 * to dissolve it. A film is a real plate at 0.94/0.90 — the same ramp reads as a hard stop, which
 * is exactly the "亚克力仍然看到边" report — so it gets a wider 44 dp band. Both are capped as a
 * fraction of the screen so a 360 dp phone does not lose a fifth of its width to the fade.
 *
 * The numbers belong to the material, not to the drawer: they come from the material's spec, so a
 * new material cannot be added without deciding how wide its fade is.
 */
internal fun drawerFeather(style: GlassStyle, screenWidth: Dp): Dp {
    val spec = glassMaterialSpec(style)
    return minOf(spec.drawerFeatherCap, screenWidth * spec.drawerFeatherFraction)
}

/**
 * The conversation navigation drawer: search box, new-chat button, conversation list with
 * per-item context menu, and the settings button. Reads its own flows from [viewModel];
 * shared host state (drawer slide progress, settings-button position, dialog requests) is
 * written back through callbacks so [ChatApp] keeps owning it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ChatDrawerContent(
    viewModel: ChatViewModel,
    drawerWidth: Dp,
    scope: CoroutineScope,
    inputFocusRequester: FocusRequester,
    onRequestClose: suspend () -> Unit,
    onSettingsButtonTop: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestRename: (String, String) -> Unit,
    onRequestDelete: (String) -> Unit,
) {
    val haptics = LocalAgoraHaptics.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height.toFloat()

    val conversationList by viewModel.conversations.collectAsState()
    val conversations = conversationList.orEmpty()
    val conversationKeys = remember(conversations) { drawerConversationKeys(conversations) }
    val conversationsByKey = remember(conversations) {
        conversations.associateBy { "conversation:${it.id}" }
    }
    val isConversationListLoading = conversationList == null
    val currentConversationId by viewModel.currentConversationId.collectAsState()
    val isSwitching by viewModel.isSwitching.collectAsState()
    val generatingConversationIds by viewModel.generatingConversationIds.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val search = rememberDrawerSearchState(viewModel)

    // Full-width drawers (phones above the old 420 dp threshold now included) must be square:
    // the rounded corners would expose little notches of chat and scrim at the screen's own
    // corners. Rounded only when the drawer is narrower than the screen (360 dp cap on tablets).
    val isFullWidthDrawer = drawerWidth > DRAWER_MAX_WIDTH
    val drawerShape = if (isFullWidthDrawer) {
        RectangleShape
    } else {
        RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    }
    // Edgeless pane: the rim is gone, so the only edge left to see is the pane's own boundary —
    // one hard vertical line down the middle of the chat while the drawer is mid-slide.
    // The fade width is per material: acrylic's film is 0.94/0.90 (liquid is 0.30/0.20), so the same
    // 32 dp ramp reads as a hard stop on a plate and needs a wider band.
    val appearance = LocalAppearanceEffects.current
    val screenWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val feather = drawerFeather(appearance.glassStyle, screenWidth)
    ModalDrawerSheet(
        drawerShape = drawerShape,
        // The pane itself is painted by the glass modifier below, so the sheet only contributes
        // geometry. With glass off that modifier falls back to the previous opaque surface.
        drawerContainerColor = Color.Transparent,
        drawerTonalElevation = 0.dp,
        // Default drawer insets push the whole sheet below the status bar, leaving a strip of
        // wallpaper above the panel. The pane must reach the top edge; the content is padded
        // separately below.
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier
            .width(drawerWidth)
            .graphicsLayer {
                clip = true
            }
    ) {
        val conversationListState = rememberLazyListState()
        val searchListState = rememberLazyListState()
        val activeListState = if (search.isActive) searchListState else conversationListState
        val edgeFadeTolerancePx = with(density) { DrawerEdgeFadeTolerance.roundToPx() }
        val latestConversations by rememberUpdatedState(conversations)
        val latestConversationKeys by rememberUpdatedState(conversationKeys)
        val latestMotionPolicy by rememberUpdatedState(motionPolicy)
        val submittingConversationIds by viewModel.conversationComposerSubmission
            .activeOwnerIds
            .collectAsState()
        LaunchedEffect(viewModel, conversationListState) {
            viewModel.firstMessageCommitted.collect { conversationId ->
                if (viewModel.currentConversationId.value != conversationId) return@collect
                snapshotFlow {
                    val currentConversations = latestConversations
                    currentConversations.firstOrNull()?.id == conversationId &&
                        conversationListState.layoutInfo.totalItemsCount ==
                            latestConversationKeys.size
                }.first { ready -> ready }
                if (viewModel.currentConversationId.value != conversationId) return@collect
                if (latestMotionPolicy.allowProgrammaticScrollMotion) {
                    conversationListState.animateToAbsoluteTop(
                        estimatedItemSizePx = with(density) { 48.dp.toPx() },
                        minimumStepPx = with(density) { 2.dp.toPx() },
                        feedbackSpec = SendFeedbackScrollSpec,
                    )
                } else {
                    conversationListState.scrollToItem(0)
                }
            }
        }
        val requestPinScroll = rememberDrawerPinScroll(
            listState = conversationListState,
            conversations = conversations,
            itemCount = conversationKeys.size,
            searchActive = search.isActive,
        )
        SideEffect {
            val firstVisibleIndex = conversationListState.firstVisibleItemIndex
            val firstVisibleConversationId = conversationListState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == firstVisibleIndex }
                ?.key
                ?.toString()
            val indexedConversationId = conversationKeys.getOrNull(firstVisibleIndex)
            if (
                !search.isActive &&
                conversationListState.layoutInfo.totalItemsCount == conversationKeys.size &&
                firstVisibleConversationId != null &&
                indexedConversationId != null &&
                indexedConversationId != firstVisibleConversationId &&
                firstVisibleConversationId in conversationKeys
            ) {
                conversationListState.requestScrollToItem(
                    firstVisibleIndex,
                    conversationListState.firstVisibleItemScrollOffset,
                )
            }
        }
        val atTop by remember(activeListState, edgeFadeTolerancePx) {
            derivedStateOf {
                isDrawerListAtTop(
                    firstVisibleItemIndex = activeListState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffsetPx =
                        activeListState.firstVisibleItemScrollOffset,
                    tolerancePx = edgeFadeTolerancePx,
                )
            }
        }
        val atBottom by remember(activeListState, edgeFadeTolerancePx) {
            derivedStateOf {
                val layoutInfo = activeListState.layoutInfo
                val lastVisibleItem = layoutInfo.visibleItemsInfo.maxByOrNull { it.index }
                isDrawerListAtBottom(
                    totalItemsCount = layoutInfo.totalItemsCount,
                    lastVisibleItemIndex = lastVisibleItem?.index,
                    lastVisibleItemEndOffsetPx = lastVisibleItem?.let { it.offset + it.size },
                    viewportEndOffsetPx = layoutInfo.viewportEndOffset,
                    tolerancePx = edgeFadeTolerancePx,
                )
            }
        }
        val stw by animateFloatAsState(if (atTop) 0f else 1f, tween(200))
        val sbw by animateFloatAsState(if (atBottom) 0f else 1f, tween(200))
        DrawerPane(
            drawerShape = drawerShape,
            feather = feather,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .imePadding()
                    // The content stops where the fade begins: the normal 16 dp gutter plus the
                    // feather. Nothing — title, row text, the settings pill — is ever cut by the
                    // right edge any more.
                    .padding(
                        start = 16.dp,
                        top = 20.dp,
                        end = 16.dp + feather,
                        // 20 dp of base gutter plus 8 dp of breathing room: the pane reaches 20 dp
                        // past the bottom edge, so the old 20 dp would read as cramped.
                        bottom = 20.dp + 8.dp,
                    )
                    .clearFocusOnTap()
            ) {
                Text(stringResource(R.string.conversations), style = ChatType.conversationsTitle)
                Spacer(modifier = Modifier.height(12.dp))

                val groupConversationIds by viewModel.groupConversationIds
                    .collectAsState(initial = emptyList())

                DrawerSearchBar(
                    query = search.query,
                    onQueryChange = { search.query = it },
                    searching = search.isSearching,
                )
                Spacer(modifier = Modifier.height(12.dp))

                Crossfade(
                    targetState = search.results.takeIf { search.isActive },
                    animationSpec = tween(180),
                    label = "DrawerConversationContentTransition",
                    modifier = Modifier.weight(1f),
                ) { targetResults ->
                    if (targetResults == null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            val newChatDisabled = isSwitching
                            DrawerNewChatButton(
                                disabled = newChatDisabled,
                                onClick = {
                                    viewModel.createNewChat()
                                    scope.launch {
                                        onRequestClose()
                                        inputFocusRequester.requestFocus()
                                    }
                                },
                                // §10: a group conversation is created eagerly so its settings
                                // page (members, listen mode) can be opened right away — and it is
                                // opened right away, because a group with no members answers nothing
                                // and landing in an empty chat window looks like the tap did nothing.
                                onNewGroup = {
                                    viewModel.createNewGroupChat { id ->
                                        viewModel.openGroupSettings(id)
                                    }
                                    scope.launch { onRequestClose() }
                                },
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Box(modifier = Modifier.weight(1f)) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !isConversationListLoading,
                                    modifier = Modifier.fillMaxSize(),
                                    enter = fadeIn(tween(180)),
                                    exit = fadeOut(tween(180)),
                                ) {
                                    LazyColumn(
                                        state = conversationListState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalEdgeFade(
                                            edgeFadeDp = 40f,
                                            topWeight = stw,
                                            bottomWeight = sbw,
                                        ),
                                ) {
                                    itemsIndexed(
                                        conversationKeys,
                                        key = { _, key -> key },
                                    ) { index, key ->
                                        if (key.startsWith("section:")) {
                                            Text(
                                                stringResource(drawerSectionLabelRes(key)),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier
                                                    // Extra top space separates Conversations from the Pinned group.
                                                    .padding(
                                                        start = 16.dp,
                                                        end = 16.dp,
                                                        top = if (key == DRAWER_SECTION_PINNED) 8.dp else 12.dp,
                                                        bottom = 8.dp,
                                                    )
                                                    .semantics { heading() },
                                            )
                                            return@itemsIndexed
                                        }
                                        val conversation = conversationsByKey.getValue(key)
                                        val isSelected = conversation.id == currentConversationId
                                        val visibleConversationTitle = replaceCustomProviderIdsForDisplay(
                                            conversation.title,
                                            customProviders,
                                        )
                                        val isGenerating = conversation.id in generatingConversationIds
                                        val indicator = resolveDrawerConversationIndicator(
                                            isGenerating = isGenerating,
                                            isSelected = isSelected,
                                            hasUnreadGeneration = conversation.hasUnreadGeneration,
                                        )
                                        val menuEnabled = !isSwitching && !isGenerating
                                        val deleteEnabled = menuEnabled &&
                                            conversation.id !in submittingConversationIds
                                        // A rule only runs between two adjacent conversation rows of
                                        // the same group: the next item must be another row, never a
                                        // section header and never the end of the list.
                                        val nextKey = conversationKeys.getOrNull(index + 1)
                                        val showDivider = nextKey != null &&
                                            !nextKey.startsWith("section:")
                                        Box(
                                            modifier = Modifier.animateItem(
                                                fadeInSpec = null,
                                                placementSpec = if (
                                                    motionPolicy.allowSpatialTransitions
                                                ) {
                                                    tween(400)
                                                } else {
                                                    null
                                                },
                                                fadeOutSpec = tween(180),
                                            ),
                                        ) {
                                            DrawerConversationRow(
                                                conversation = conversation,
                                                isSelected = isSelected,
                                                title = visibleConversationTitle,
                                                indicator = indicator,
                                                menuEnabled = menuEnabled,
                                                deleteEnabled = deleteEnabled,
                                                isSwitching = isSwitching,
                                                haptics = haptics,
                                                viewModel = viewModel,
                                                scope = scope,
                                                requestPinScroll = requestPinScroll,
                                                onRequestClose = onRequestClose,
                                                onRequestRename = onRequestRename,
                                                onRequestDelete = onRequestDelete,
                                                showDivider = showDivider,
                                                isGroup = conversation.id in groupConversationIds,
                                            )
                                        }
                                    }
                                }
                                }

                                androidx.compose.animation.AnimatedVisibility(
                                    visible = isConversationListLoading,
                                    modifier = Modifier.fillMaxSize(),
                                    enter = fadeIn(tween(180)),
                                    exit = fadeOut(tween(180)),
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(36.dp),
                                            strokeWidth = 4.dp,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (targetResults.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    Text(
                                        stringResource(R.string.search_no_results),
                                        modifier = Modifier.padding(vertical = 24.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            } else {
                                val grouped = targetResults.groupBy { it.first.conversationId }
                                val titleMap = conversations.associate { it.id to it.title }
                                LazyColumn(
                                    state = searchListState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalEdgeFade(
                                            edgeFadeDp = 40f,
                                            topWeight = stw,
                                            bottomWeight = sbw,
                                        ),
                                ) {
                                    items(
                                        grouped.entries.toList(),
                                        key = { "search:${it.key}" },
                                    ) { (convId, entries) ->
                                        val bestScore = entries.maxOfOrNull { it.second } ?: 0f
                                        Box(modifier = Modifier.fillMaxWidth()) {
                                            SearchResultItem(
                                                title = titleMap[convId]
                                                    ?: stringResource(R.string.unknown),
                                                messages = entries.map { it.first },
                                                score = bestScore,
                                                query = search.query,
                                                customProviders = customProviders,
                                                onClick = {
                                                    viewModel.selectConversation(convId)
                                                    scope.launch {
                                                        onRequestClose()
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                // Trailing edge, not leading: the drawer is opened by a thumb that already sits on the
                // right half of the screen, so the one button in the panel follows it there instead of
                // forcing a reach across to the far side.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    // Tinted glass, the same material as the drawer's new-chat pill — a filled tonal
                    // button read as a foreign object sitting on top of the pane.
                    val settingsPress = remember { MutableInteractionSource() }
                    Surface(
                        onClick = {
                            focusManager.clearFocus()
                            onOpenSettings()
                            scope.launch { onRequestClose() }
                        },
                        modifier = Modifier
                            .height(38.dp)
                            .pressFeedback(settingsPress)
                            .glassSurface(
                                shape = CircleShape,
                                weight = GlassWeight.THIN,
                                interactive = true,
                                fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                            .onGloballyPositioned { coords ->
                                val buttonTopPx = coords.positionInWindow().y
                                onSettingsButtonTop((windowHeightPx - buttonTopPx) / density.density)
                            },
                        shape = CircleShape,
                        color = Color.Transparent,
                        interactionSource = settingsPress,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Settings, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.settings), style = ChatType.drawerButton)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Lays the receiver out [bleed] larger than its parent on the top, left and bottom edges, pinned
 * at `(-bleed, -bleed)`, while still reporting the parent's own size.
 *
 * `requiredWidth`/`requiredHeight` cannot do this: they centre an oversized child, which drags the
 * pane's right edge half a bleed off the drawer's edge and leaves a bare strip of chat. Pinning the
 * child keeps its right edge exactly on the drawer's, so the fade still ends at the screen edge.
 * Nothing about the parent's layout, the drawer's width or its anchors changes; the overflow is
 * clipped by the window (and by the fade layer above).
 */
private fun Modifier.overscanPane(bleed: Dp): Modifier = layout { measurable, constraints ->
    val bleedPx = bleed.roundToPx()
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth + bleedPx else constraints.maxWidth
    val height = if (constraints.hasBoundedHeight) {
        constraints.maxHeight + bleedPx * 2
    } else {
        constraints.maxHeight
    }
    val placeable = measurable.measure(Constraints.fixed(width, height))
    val layoutWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
    val layoutHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
    layout(layoutWidth, layoutHeight) {
        placeable.place(-bleedPx, -bleedPx)
    }
}

/**
 * The drawer's material layer: an overscanned glass plate plus the right-edge fade, with [content]
 * laid out at the drawer's real size.
 *
 * Three separate things have to line up:
 *  - the plate is 20 dp larger than the drawer on the top/left/bottom ([DrawerPaneBleed]), so its
 *    rim is drawn off-screen and the window clips it — no border along those edges;
 *  - the plate keeps the drawer's own width on the right, where [feather] ramps its alpha to zero;
 *  - the fade is applied to the *whole* subtree (plate and content) in one offscreen layer, because
 *    fading only one of the two leaves either a visible pane edge or a strip of text over the chat.
 *
 * Nothing here changes layout: the pane is drawn around the drawer's existing bounds, so the
 * drawer's width, its anchors and its gestures behave exactly as before.
 */
@Composable
internal fun DrawerPane(
    drawerShape: Shape,
    feather: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            // Subtractive fade, never additive: an additive gradient would leave a visible band
            // over a dark wallpaper, and DstOut is what actually reveals the layer underneath.
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = size.width - feather.toPx(),
                        endX = size.width,
                    ),
                    blendMode = BlendMode.DstOut,
                )
            },
    ) {
        Box(
            modifier = Modifier
                // Glass only: 20 dp larger than the drawer on the top/left/bottom, pinned to
                // -20 dp so its right edge still lands exactly on the drawer's own right edge.
                .overscanPane(DrawerPaneBleed)
                .glassSurface(
                    shape = drawerShape,
                    weight = GlassWeight.THICK,
                    backdrop = true,
                    // A visible panel: the thin variant erased the rows into "text floating on
                    // the wallpaper". The lens is what sells the material, not emptiness.
                    magnify = 1.10f,
                    // Both renderers must drop their outline: liquid's rim and acrylic's 1 dp
                    // hairline are the two things that still read as a border.
                    edgeless = true,
                ),
        )
        content()
    }
}
