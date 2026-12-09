package uk.jnna.chat.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import uk.jnna.chat.R
import uk.jnna.chat.TopLevelPresentation
import uk.jnna.chat.api.DebugProvider
import uk.jnna.chat.data.forDisplay
import uk.jnna.chat.data.replaceCustomProviderIdsForDisplay
import uk.jnna.chat.util.gradientBlur
import uk.jnna.chat.ui.chat.bottombar.CHAT_BOTTOM_BAR_OUTER_SHAPE
import uk.jnna.chat.ui.chat.bottombar.ChatBottomBar
import uk.jnna.chat.ui.components.AnimatedBlobBackground
import uk.jnna.chat.ui.components.clearFocusOnTap
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.ui.common.rememberAgoraHaptics
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.chat.bottombar.ComposerAttachmentActions
import uk.jnna.chat.model.StableMessageList
import uk.jnna.chat.model.StableModelAliases
import uk.jnna.chat.viewmodel.ChatViewModel
import uk.jnna.chat.viewmodel.validChatModels
import kotlinx.coroutines.launch

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun ChatApp(
    viewModel: ChatViewModel,
    onNavigateBack: (() -> Unit)? = null,
    drawerEnabled: Boolean = true,
    openDrawerOnStart: Boolean = false, initialScrollToTop: Boolean = false,
    onOpenSettings: () -> Unit,
    onMediaClick: (List<String>, Int) -> Unit,
    onFileContentClick: ((String, String) -> Unit)? = null,
    onPdfPagesClick: ((List<String>, Int) -> Unit)? = null, onPdfPreviewSelect: ((List<String>, Int) -> Unit)? = null,
    pdfViewerSelection: Set<Int> = emptySet(),
    onTogglePdfSelection: ((Int) -> Unit)? = null,
    onInitPdfSelection: ((Set<Int>) -> Unit)? = null,
    fullScreenViewerUrls: List<String>? = null,
    topLevelPresentation: TopLevelPresentation = TopLevelPresentation.CHAT,
    onSnackbarOffsetChanged: (androidx.compose.ui.unit.Dp) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    ConversationShareEffect(viewModel, context)
    val drawerState = rememberChatDrawerState()
    LaunchedEffect(openDrawerOnStart, drawerEnabled) {
        if (openDrawerOnStart && drawerEnabled) drawerState.openImmediately()
    }
    val conversations by viewModel.conversations.collectAsState()
    val chatBackgroundPath by viewModel.settings.chatBackgroundPath.collectAsState()
    val chatBackgroundDim by viewModel.settings.chatBackgroundDim.collectAsState()
    // Defer value reads to the narrow composition regions that actually render messages. The
    // State objects themselves are stable, so stream snapshots no longer recompose all ChatApp.
    val messagesState = viewModel.messages.collectAsState()
    val allMessagesState = viewModel.allMessages.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val isCompacting by viewModel.compactUi.isCompacting.collectAsState()
    val compactModel by viewModel.settings.contextCompactModel.collectAsState()
    val compactPrompt by viewModel.settings.contextCompactPrompt.collectAsState()
    val compactRetainCount by viewModel.settings.contextCompactRetainCount.collectAsState()
    val compactThresholdPercent by viewModel.settings.contextCompactThresholdPercent.collectAsState()
    val compactEnabled by viewModel.settings.contextCompactEnabled.collectAsState()
    val manualCompactDialogVisible = rememberSaveable { mutableStateOf(false) }
    val dialogState = rememberChatAppDialogState(manualCompactDialogVisible)
    val queuedSends by viewModel.queuedSends.collectAsState()
    val isStopping by viewModel.isStopping.collectAsState()
    val currentConversationId by viewModel.currentConversationId.collectAsState()
    var pendingForkRequest by remember(currentConversationId) { mutableStateOf<ForkConversationRequest?>(null) }
    val currentConversation by viewModel.currentConversation.collectAsState()
    val loadedMessagesConversationId by viewModel.loadedMessagesConversationId.collectAsState()
    val generationSnapshot by viewModel.generationSnapshot.collectAsState()
    val selectedConversationGenerationSnapshot by viewModel.selectedConversationGenerationSnapshot.collectAsState()
    val selectedModel by viewModel.currentActiveModel.collectAsState()
    val enabledModels by viewModel.settings.enabledModels.collectAsState()
    val developerOptionsEnabled by viewModel.settings.developerOptionsEnabled.collectAsState()
    val debugModelEnabled by viewModel.settings.debugModelEnabled.collectAsState()
    val showTokenStats by viewModel.settings.showTokenStats.collectAsState()
    val modelAliases by viewModel.settings.modelAliases.collectAsState()
    val modelProviderNames by viewModel.settings.modelProviderNames.collectAsState()
    val chatEnabledModels = validChatModels(
        enabledModels,
        developerOptionsEnabled,
        debugModelEnabled,
    )
    val chatModelAliases = if (DebugProvider.MODEL_ID in chatEnabledModels) {
        modelAliases + (DebugProvider.MODEL_ID to DebugProvider.PROVIDER_NAME)
    } else {
        modelAliases
    }
    val thoughtExpandedStates = remember(currentConversationId) { mutableStateMapOf<String, Boolean>() }
    val isNewChatMode by viewModel.isNewChatMode.collectAsState()
    val newChatEntryId by viewModel.newChatEntryId.collectAsState()
    val isSwitching by viewModel.isSwitching.collectAsState()
    val regenerationTransition by viewModel.regenerationTransitions.request.collectAsState()
    val isTransitioningToNewChat by viewModel.isTransitioningToNewChat.collectAsState()
    val visualizeContextRollout by viewModel.settings.visualizeContextRollout.collectAsState()
    val customProviders by viewModel.settings.customProviders.collectAsState()
    val displayConversations = remember(conversations, customProviders) { conversations.orEmpty().map { it.forDisplay(customProviders) } }
    val displayMessagesState = remember(messagesState, customProviders) { derivedStateOf { messagesState.value.map { it.forDisplay(customProviders) } } }
    val webSearchApiKeys by viewModel.settings.webSearchApiKeys.collectAsState()
    val shellDevices by viewModel.settings.shellDevices.collectAsState()
    val amoledEnabled by viewModel.settings.amoledEnabled.collectAsState()
    val toolCallDisplayMode by viewModel.settings.toolCallDisplayMode.collectAsState()
    val thinkingSegmentDisplayMode by viewModel.settings.thinkingSegmentDisplayMode.collectAsState()
    val autoExpandActiveGroup by viewModel.settings.autoExpandActiveGroup.collectAsState()

    val parseInlineDollarMath by viewModel.settings.parseInlineDollarMath.collectAsState()
    val autoWrapCodeBlocks by viewModel.settings.autoWrapCodeBlocks.collectAsState()
    val conversationControls = effectiveConversationControls(
        viewModel = viewModel,
        isNewChatMode = isNewChatMode,
        currentConversationId = currentConversationId,
        selectedModel = selectedModel,
        customProviders = customProviders,
    )
    // Enhanced search (search + deep thinking) is documented as unstable: warn once per conversation.
    var deepSearchWarningShown by rememberSaveable(currentConversationId) { mutableStateOf(false) }
    val contextProjectionKey = rememberContextProjectionInvalidationKey(
        viewModel,
        listOf(
            conversationControls.codeExecutionEnabled,
            conversationControls.googleSearchEnabled,
            conversationControls.webSearchEnabled,
            conversationControls.shellEnabled,
            shellDevices,
            currentConversation?.systemPromptId,
            conversationControls.lowContextModeEnabled,
        ),
    )
    val contextProjection by viewModel.conversationContextProjection.collectAsState()
    LaunchedEffect(currentConversationId, currentConversation?.selectedBranchesJson, selectedModel, conversationControls.contextWindow, allMessagesState.value, contextProjectionKey) {
        viewModel.requestConversationContext(currentConversationId, currentConversation?.selectedBranchesJson, selectedModel, conversationControls.contextWindow)
    }
    val contextProjectionReady = contextProjection.completed && !contextProjection.loading && !contextProjection.failed && contextProjection.conversationId == currentConversationId && contextProjection.selectedBranchesJson == currentConversation?.selectedBranchesJson
    val contextUsage = contextProjection.usage ?: uk.jnna.chat.api.util.ContextWindowUsage(0, conversationControls.contextWindow, 0, false)
    val blurEffectsEnabled by viewModel.settings.blurEffectsEnabled.collectAsState()
    val dynamicBackdrop by viewModel.settings.dynamicBackdrop.collectAsState()
    val glassEffectsEnabled by viewModel.settings.glassEffectsEnabled.collectAsState()
    val stickToBottom by viewModel.settings.stickToBottom.collectAsState()
    val reduceMotion = motionPolicy.reduceMotion
    val hapticsEnabled by viewModel.settings.hapticsEnabled.collectAsState()
    val haptics = rememberAgoraHaptics(hapticsEnabled && topLevelPresentation == TopLevelPresentation.CHAT)
    val chatWindow = LocalWindowInfo.current
    val chatHapticActive = topLevelPresentation == TopLevelPresentation.CHAT &&
        chatWindow.isWindowFocused && !drawerState.shouldHandleBack
    // The three send paths (manual Send, queue drain, loop cycle) converge in the Controller at
    // notifySendAccepted, the single choke point for Direct + Queued send acceptances. Wiring the
    // haptics there gives each visible accepted send one confirm(), independent of its send path.
    // Covered acceptances are consumed silently instead of replaying feedback after an overlay exits.
    SendAcceptedHapticBindingEffect(viewModel, haptics, chatHapticActive)

    val windowSize = LocalWindowInfo.current.containerSize
    val windowHeightDp = with(density) {
        windowSize.height.toDp().value.coerceAtLeast(1f)
    }
    var bottomBarHeightPx by rememberSaveable { mutableFloatStateOf(0f) }
    val bottomBarHeight = with(density) { bottomBarHeightPx.toDp() }
    // Measured by the interaction bar so the scroll-to-bottom button clears it as well.
    var drawerProgress by remember { mutableFloatStateOf(0f) }
    // Bottom offset to clear the Settings button in the drawer.
    var settingsButtonTopDp by remember { mutableFloatStateOf(80f) }
    SnackbarOffsetEffect(
        drawerProgress = drawerProgress,
        bottomBarHeight = bottomBarHeight,
        settingsButtonTopDp = settingsButtonTopDp,
        onOffsetChanged = onSnackbarOffsetChanged,
    )
    val scrollCoordinator = rememberChatScrollCoordinator(currentConversationId)
    scrollCoordinator.BindLayoutObservation(
        currentConversationId = currentConversationId,
        loadedMessagesConversationId = loadedMessagesConversationId,
        density = density,
    )
    val listState = scrollCoordinator.listState
    ScreenshotInitialScrollEffect(initialScrollToTop, currentConversationId, loadedMessagesConversationId, listState)
    val absoluteBottomScrollPhase = scrollCoordinator.absoluteBottomScrollPhase
    val isNearAbsoluteBottom = scrollCoordinator.isNearAbsoluteBottom
    // Opening the keyboard shrinks the list viewport from the bottom. If the reader was already at
    // the tail, pin it there — otherwise the newest message slides under the IME instead of being
    // pushed up with it.
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible, currentConversationId) {
        if (imeVisible && isNearAbsoluteBottom) {
            scrollCoordinator.requestAbsoluteBottomScroll()
        }
    }
    val isWithinAbsoluteBottomAttachThreshold =
        scrollCoordinator.isWithinAbsoluteBottomAttachThreshold
    val streamingTailController = scrollCoordinator.streamingTailController
    val messageLifecycleAppearanceRegistry = scrollCoordinator.messageLifecycleAppearanceRegistry
    val messageHeights = scrollCoordinator.messageHeights
    val viewportHeightPx = scrollCoordinator.viewportHeightPx
    val renderMessagesState = rememberScrollIsolatedMessages(
        conversationId = currentConversationId,
        upstream = messagesState,
        listState = listState,
        bypassScrollIsolation =
            streamingTailController.isAutoFollowing || absoluteBottomScrollPhase.isActive,
    )
    val messageHydration = rememberChatMessageHydrationBindings(viewModel, customProviders)
    val conversationInteraction = rememberConversationInteractionState(
        currentConversationId = currentConversationId,
        messages = displayMessagesState,
        listState = listState,
        searchMessages = messageHydration.searchMessages,
    )
    val conversationSearchActive = conversationInteraction.searchActive
    val conversationSearchQuery = conversationInteraction.searchQuery
    val conversationSearchMatchIndex = conversationInteraction.searchMatchIndex
    val shareSelectionActive = conversationInteraction.shareSelectionActive
    val selectedShareMessageIds = conversationInteraction.selectedShareMessageIds
    val selectableShareMessageIds = conversationInteraction.selectableShareMessageIds
    val shareSelectionBarSpace = if (shareSelectionActive) 68.dp else 0.dp
    val conversationSearchMatches = conversationInteraction.searchMatches
    val textFieldState = rememberSaveable(saver = androidx.compose.foundation.text.input.TextFieldState.Saver) { androidx.compose.foundation.text.input.TextFieldState() }
    val sandboxEnabled by viewModel.settings.sandboxEnabled.collectAsState()
    val composer = uk.jnna.chat.ui.chat.bottombar.rememberChatComposerState(
        sandboxEnabled,
        false,
    )
    val attachmentActions = remember { ComposerAttachmentActions() }
    val drawerBackdrop =
        if (composer.showFunctionDrawer) Modifier.functionDrawerBackdrop() else Modifier
    val inputFocusRequester = remember { FocusRequester() }

    scrollCoordinator.BindTransitionEffects(
        currentConversationId = currentConversationId,
        currentConversation = currentConversation,
        loadedMessagesConversationId = loadedMessagesConversationId,
        messages = messagesState,
        density = density,
        motionPolicy = motionPolicy,
        bottomBarHeight = bottomBarHeight,
        shareSelectionBarSpace = shareSelectionBarSpace,
        viewModel = viewModel,
        haptics = haptics,
        chatPresented = topLevelPresentation == TopLevelPresentation.CHAT,
    )

    val composerOwnerId = if (isNewChatMode) uk.jnna.chat.viewmodel.NEW_CHAT_WORKSPACE_ID else currentConversationId ?: uk.jnna.chat.viewmodel.NEW_CHAT_WORKSPACE_ID
    val composerSnapshot by rememberComposerDraftSnapshot(
        ownerId = composerOwnerId,
        controller = viewModel.conversationComposer,
        viewModel = viewModel,
        textFieldState = textFieldState,
    )

    val animatedScrollRequest by viewModel.scrollRequests.request.collectAsState()
    scrollCoordinator.BindRequestEffects(
        currentConversationId = currentConversationId,
        isNewChatMode = isNewChatMode,
        isLoading = isLoading,
        isStopping = isStopping,
        isSwitching = isSwitching,
        conversationSearchActive = conversationSearchActive,
        shareSelectionActive = shareSelectionActive,
        regenerationTransition = regenerationTransition,
        animatedScrollRequest = animatedScrollRequest,
        messages = messagesState,
        density = density,
        motionPolicy = motionPolicy,
        bottomBarHeight = bottomBarHeight,
        shareSelectionBarSpace = shareSelectionBarSpace,
        onRegenerationScrollFinished = viewModel.regenerationTransitions::acknowledgeScroll,
        onRegenerationTransitionFinished = viewModel.regenerationTransitions::complete,
        onAnimatedScrollFinished = viewModel.scrollRequests::complete,
    )

    ChatNavigationEffects(
        drawerState = drawerState,
        focusManager = focusManager,
        scope = scope,
        motionPolicy = motionPolicy,
        onNavigateBack = onNavigateBack,
        conversationInteraction = conversationInteraction,
    )

    AnsweringHapticEffect(
        generationSnapshot = selectedConversationGenerationSnapshot,
        topLevelPresentation = topLevelPresentation,
        hapticsEnabled = hapticsEnabled && chatHapticActive,
        haptics = haptics,
    )

    CompositionLocalProvider(LocalAgoraHaptics provides haptics) {
    ChatDrawerHost(
        state = drawerState,
        drawerEnabled = drawerEnabled && !composer.showFunctionDrawer,
        motionPolicy = motionPolicy,
        onDrawerProgress = { drawerProgress = it },
        drawerContent = { drawerWidth, onRequestClose ->
            ChatDrawerContent(
                viewModel = viewModel,
                drawerWidth = drawerWidth,
                scope = scope,
                inputFocusRequester = inputFocusRequester,
                onRequestClose = onRequestClose,
                onSettingsButtonTop = { settingsButtonTopDp = it },
                onOpenSettings = onOpenSettings,
                onRequestRename = dialogState::requestRename,
                onRequestDelete = { conversationId ->
                    if (!viewModel.isConversationDeleteLocked(conversationId)) {
                        dialogState.requestDelete(conversationId)
                    }
                },
            )
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clearFocusOnTap()
                .onSizeChanged { scrollCoordinator.recordViewportHeight(it.height) }
        ) {
            val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
            val (targetCa, targetQa) = chatFieldAlphas(
                dark = dark,
                newChat = isNewChatMode,
                dynamicBackdrop = dynamicBackdrop,
                glassField = glassEffectsEnabled,
            )
            val ca by animateFloatAsState(targetCa, tween(800))
            val qa by animateFloatAsState(targetQa, tween(800))
            val newChatMotion = newChatMotionPolicy(
                reduceMotion = reduceMotion,
                isNewChatMode = isNewChatMode,
                isLoading = isLoading,
                isSwitching = isSwitching,
                newChatEntryId = newChatEntryId,
            )
            if (!amoledEnabled) {
                AnimatedBlobBackground(
                    centerAlpha = ca,
                    quarterAlpha = qa,
                    blurRadius = 40f,
                    dark = dark,
                    blurEnabled = blurEffectsEnabled,
                    motionEnabled = newChatMotion.animateBackground ||
                        (dynamicBackdrop && !reduceMotion),
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                    // Painted first so it sits under the message list, top bar and composer.
                    ChatBackground(
                        path = chatBackgroundPath,
                        dim = chatBackgroundDim,
                    )
                    val topBarH = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + ChatTopBarContentHeight
                    val pivotY =
                        ((windowHeightDp + topBarH.value / 2f - bottomBarHeight.value) / 2f)
                            .coerceAtLeast(0f) / windowHeightDp
                    AnimatedContent(
                        targetState = isNewChatMode,
                        transitionSpec = {
                            chatMainContentTransition(motionPolicy, pivotY)
                        },
                        label = "MainContentTransition",
                        modifier = Modifier.fillMaxSize()
                    ) { targetNewChat ->
                        if (!targetNewChat) {
                            val streamingFollowAvailability = streamingTailAvailability(
                                generationActive = isLoading,
                                blocked =
                                    isStopping ||
                                        isSwitching ||
                                        conversationSearchActive ||
                                        shareSelectionActive ||
                                        !motionPolicy.allowProgrammaticScrollMotion,
                                programmaticHandoff =
                                    absoluteBottomScrollPhase.isActive ||
                                        animatedScrollRequest?.conversationId ==
                                            currentConversationId ||
                                        regenerationTransition?.conversationId ==
                                            currentConversationId,
                            )
                            Box(
                        modifier = Modifier
                            .imePadding()
                            .fillMaxSize()
                            .then(drawerBackdrop),
                    ) {
                        ProvideMemoryOps(viewModel) {
                            MessageList(
                                messages = StableMessageList(renderMessagesState.value),
                                authoritativeMessages = StableMessageList(displayMessagesState.value),
                                allMessages = StableMessageList(allMessagesState.value),
                                conversationId = currentConversationId,
                                modifier = Modifier.align(Alignment.Center)
                                    .fillMaxHeight().widthIn(max = 840.dp).fillMaxWidth()
                                    .gradientBlur(
                                    blurAtTopDp = if (blurEffectsEnabled) 8f else 0f,
                                    blurAtBottomDp = 0f,
                                    fadeHeightDp = 40f,
                                    bottomOverlayHeight = bottomBarHeight + 12.dp,
                                ),
                                state = listState,
                                // Per-conversation generation gate: isLoading mirrors the OPEN
                                // conversation's slot only (ConversationGenerationState.onActive
                                // gates on current == id), so message actions freeze while THIS
                                // conversation generates — background conversations don't affect it.
                                isLoading = isLoading,
                                isCompacting = isCompacting,
                                compactPreview = viewModel.compactUi.compactPreview,
                                isStopping = isStopping,
                                isSwitching = isSwitching,
                                streamingMessage = generationSnapshot.streamingMessage?.forDisplay(customProviders),
                                streamingAutoFollowEnabled =
                                    streamingFollowAvailability.enabled && stickToBottom,
                                streamingAutoFollowPaused =
                                    streamingFollowAvailability.paused,
                                streamingTailWithinAttachThreshold =
                                    isWithinAbsoluteBottomAttachThreshold,
                                programmaticScrollActive =
                                    animatedScrollRequest?.conversationId ==
                                        currentConversationId,
                                streamingTailController = streamingTailController,
                                regenerationTransition = regenerationTransition,
                                onRegenerationFadeOutFinished =
                                    viewModel.regenerationTransitions::acknowledgeFade,
                                visualizeContextRollout = visualizeContextRollout && contextProjectionReady,
                                toolCallDisplayMode = toolCallDisplayMode,
                                thinkingSegmentDisplayMode = thinkingSegmentDisplayMode,
                                showTokenStats = showTokenStats,
                                autoExpandActiveGroup = autoExpandActiveGroup,
                                parseInlineDollarMath = parseInlineDollarMath,
                                autoWrapCodeBlocks = autoWrapCodeBlocks,
                                contextRetainedMessageIds = contextProjection.retainedMessageIds.orEmpty(),
                                modelAliases = StableModelAliases(modelAliases, modelProviderNames),
                                customProviders = customProviders,
                                bottomBarHeight = bottomBarHeight + shareSelectionBarSpace,
                                viewportHeight = viewportHeightPx,
                                messageHeights = messageHeights,
                                observeMessage = messageHydration.observeMessage,
                                onMessageHydrated = scrollCoordinator::recordMessageHydrated,
                                lifecycleAppearanceRegistry = messageLifecycleAppearanceRegistry,
                                lifecycleEntranceTargetMessageId = animatedScrollRequest
                                    ?.takeIf { it.conversationId == currentConversationId }
                                    ?.targetMessageId,
                                onEditMessage = { id, text ->
                                    val accepted = viewModel.editMessage(id, text)
                                    if (accepted) haptics.confirm()
                                    accepted
                                },
                                onSwitchBranch = { parentId, currentMessageId, direction ->
                                    haptics.selection()
                                    viewModel.switchBranch(parentId, currentMessageId, direction)
                                },
                                onRegenerate = { id ->
                                    val accepted = viewModel.regenerate(id)
                                    if (accepted) haptics.confirm()
                                    accepted
                                },
                                onFork = { id -> pendingForkRequest = ForkConversationRequest(messageId = id) },
                                onShare = { id ->
                                    viewModel.shareGeneration(id)
                                },
                                onRecompact = { id ->
                                    viewModel.compactUi.startRecompact(id)
                                },
                                onDelete = { id, result ->
                                    viewModel.deleteMessage(id, result) > 0
                                },
                                onDeleteConversation = { expectedIds, result ->
                                    currentConversationId?.let { id ->
                                        viewModel.deleteConversation(id, expectedIds, result)
                                    } ?: false
                                },
                                searchQuery = if (conversationSearchActive) {
                                    conversationSearchQuery
                                } else {
                                    ""
                                },
                                activeSearchMatch = conversationSearchMatches
                                    .getOrNull(conversationSearchMatchIndex),
                                onSearchMatchDistance =
                                    conversationInteraction::recordSearchMatchDistance,
                                onSearchTurnsChanged = conversationInteraction::recordSearchTurns,
                                selectionMode = shareSelectionActive,
                                selectedMessageIds = selectedShareMessageIds,
                                onToggleMessageSelection = { messageId ->
                                    haptics.selection()
                                    conversationInteraction.toggleShareMessage(messageId)
                                },
                                onMediaClick = { urls, index ->
                                    onMediaClick(urls, index)
                                },
                                onFileContentClick = onFileContentClick?.let { open ->
                                    { name, content ->
                                        open(name, content)
                                    }
                                },
                                onPdfPagesClick = { pages, idx ->
                                    onPdfPagesClick?.invoke(pages, idx)
                                },
                                thoughtExpandedStates = thoughtExpandedStates,
                                contentPadding = PaddingValues(
                                    start = 8.dp,
                                    end = 8.dp,
                                    top = ChatMessagesTopInset,
                                    bottom = bottomBarHeight + shareSelectionBarSpace + 8.dp
                                )
                            )
                        }
                    }
                        } else {
                            ChatWelcomeContent(
                                bottomBarHeight, topBarH, newChatEntryId, newChatMotion,
                            )
                        }
                    }

                    // Recreate for every plain value captured by this derived state.
                    val regenerationScrollActive =
                        regenerationTransition?.conversationId == currentConversationId &&
                            regenerationTransition?.scrollFinished == false
                    val showButton by rememberAbsoluteBottomButtonVisible(
                        conversationId = currentConversationId,
                        loadedMessagesConversationId = loadedMessagesConversationId,
                        isNewChatMode = isNewChatMode,
                        isSwitching = isSwitching,
                        shareSelectionActive = shareSelectionActive,
                        isNearAbsoluteBottom = isNearAbsoluteBottom,
                        absoluteBottomScrollPhase = absoluteBottomScrollPhase,
                        listState = listState,
                        streamingTailController = streamingTailController,
                        regenerationScrollActive = regenerationScrollActive,
                    )
                    ChatBottomScrollButton(showButton, bottomBarHeight) {
                        scrollCoordinator.requestAbsoluteBottomScroll()
                    }

                    ChatSelectionOverlay(
                        shareSelectionActive, motionPolicy, bottomBarHeight,
                        selectableShareMessageIds, selectedShareMessageIds,
                        conversationInteraction, haptics,
                        onShareMessages = { viewModel.shareMessages(it) },
                    )

                    ChatSwitchingOverlay(isSwitching, isTransitioningToNewChat, topBarH, bottomBarHeight)

                    // Painted last: the top bar has to sit above the scrolling message list. This is
                    // the only thing Scaffold's topBar slot was doing, and it cost an ignored
                    // padding parameter plus a second layout node.
                    ChatTopBar(
                        modifier = Modifier.align(Alignment.TopCenter),
                        isNewChatMode = isNewChatMode,
                        conversations = displayConversations,
                        currentConversationId = currentConversationId,
                        currentConversationTitle = currentConversation?.title?.let {
                            replaceCustomProviderIdsForDisplay(it, customProviders)
                        },
                        totalTokens = contextUsage.estimatedTokenCount,
                        contextTokenBudget = contextUsage.tokenBudget,
                        searchActive = conversationSearchActive,
                        searchQuery = conversationSearchQuery,
                        searchMatchIndex = conversationSearchMatchIndex,
                        searchMatchCount = conversationSearchMatches.size,
                        conversationActionsEnabled =
                            !isNewChatMode && currentConversationId != null && !isLoading &&
                                !shareSelectionActive,
                        systemPromptEnabled = !conversationControls.lowContextModeEnabled,
                        onNavigateBack = onNavigateBack,
                        onOpenDrawer = {
                            if (drawerEnabled) {
                                composer.showFunctionDrawer = false
                                scope.launch { drawerState.toggle(motionPolicy) }
                            }
                        },
                        onSearchQueryChange = { query ->
                            conversationInteraction.updateSearchQuery(query)
                        },
                        onSearchPrevious = {
                            if (conversationInteraction.previousSearchMatch()) {
                                haptics.selection()
                            }
                        },
                        onSearchNext = {
                            if (conversationInteraction.nextSearchMatch()) {
                                haptics.selection()
                            }
                        },
                        onSearchDismiss = {
                            conversationInteraction.dismissSearch()
                            focusManager.clearFocus()
                        },
                        onSearchClick = {
                            conversationInteraction.activateSearch()
                        },
                        onSystemPromptClick = dialogState::showPrompt,
                        onForkConversation = { pendingForkRequest = ForkConversationRequest(messageId = null) },
                        onShareConversation = {
                            conversationInteraction.dismissSearch()
                            focusManager.clearFocus()
                            conversationInteraction.activateShareSelection()
                        },
                        onNewChat = {
                            if (!isNewChatMode) {
                                viewModel.createNewChat()
                                inputFocusRequester.requestFocus()
                            }
                        },
                    )
                }

            FunctionDrawerDismissScrim(visible = composer.showFunctionDrawer) {
                composer.showFunctionDrawer = false
            }

            uk.jnna.chat.ui.chat.bottombar.ChatComposerSurface(
                modifier = Modifier.align(Alignment.BottomCenter),
                contentMaxWidth = 840.dp,
                onBarHeightChanged = { bottomBarHeightPx = it },
                drawerOpen = composer.showFunctionDrawer,
                drawer = {
                    ComposerDrawerHost(
                        composer = composer,
                        actions = attachmentActions,
                        viewModel = viewModel,
                        dialogState = dialogState,
                        controls = conversationControls,
                        selectedModel = selectedModel,
                        customProviders = customProviders,
                        shellDevices = shellDevices,
                        isCompacting = isCompacting,
                        isLoading = isLoading,
                        isSwitching = isSwitching,
                        isStopping = isStopping,
                        canCompact = currentConversationId != null && !isLoading &&
                            !isSwitching && !isStopping,
                        haptics = haptics,
                    )
                },
            ) {
                                ChatBottomBar(
                        submissionController = viewModel.conversationComposerSubmission,
                        composerOwnerId = composerOwnerId,
                        composerController = viewModel.conversationComposer,
                        composerSnapshot = composerSnapshot,
                        attachmentActions = attachmentActions,
                        onStopGeneration = {
                            haptics.interrupt()
                            viewModel.stopGeneration()
                        },
                        isLoading = isLoading,
                        isCompacting = isCompacting,
                        isSwitching = isSwitching,
                        enabledModels = chatEnabledModels,
                        selectedModel = selectedModel,
                        modelAliases = chatModelAliases,
                        modelProviderNames = modelProviderNames,
                        customProviders = customProviders,
                        thinkingEnabled = conversationControls.thinkingEnabled, thinkingLevel = conversationControls.thinkingLevel,
                        thinkingBudgetEnabled = conversationControls.thinkingBudgetEnabled, thinkingBudgetTokens = conversationControls.thinkingBudgetTokens,
                        deepseekWebSearchAvailable = conversationControls.deepseekWebSearchAvailable,
                        deepseekWebSearchEnabled = conversationControls.deepseekWebSearchEnabled,
                        deepseekWebSearchModelSupported = conversationControls.deepseekWebSearchModelSupported,
                        onDeepSeekWebSearchToggle = { enabled ->
                            toggleDeepSeekWebSearch(context, viewModel, conversationControls, enabled, deepSearchWarningShown, { deepSearchWarningShown = true }, haptics)
                        },
                        openAiServiceTierAvailable = conversationControls.openAiServiceTierState.available,
                        openAiServiceTierEnabled = conversationControls.openAiServiceTierState.enabled,
                        openAiServiceTier = conversationControls.openAiServiceTierState.tier,
                        onOpenAiServiceTierToggle = { enabled -> updateOpenAiConversationServiceTierEnabled(viewModel, conversationControls.settingsOwnerId, haptics, enabled) },
                        onOpenAiServiceTierChange = { tier -> updateOpenAiConversationServiceTier(viewModel, conversationControls.settingsOwnerId, haptics, tier) },
                        onThinkingToggle = { enabled ->
                            haptics.toggle(enabled)
                            viewModel.updateConversationSetting(conversationControls.settingsOwnerId) { it.copy(thinkingEnabled = enabled) }
                            warnEnhancedSearchOnThinking(
                                context = context,
                                viewModel = viewModel,
                                controls = conversationControls,
                                thinkingEnabled = enabled,
                                warningAlreadyShown = deepSearchWarningShown,
                                onWarningShown = { deepSearchWarningShown = true },
                            )
                        },
                        onThinkingLevelChange = { level -> viewModel.updateConversationSetting(conversationControls.settingsOwnerId) { it.copy(thinkingLevel = level) } },
                        onThinkingBudgetEnabledChange = { enabled -> haptics.toggle(enabled); viewModel.updateConversationSetting(conversationControls.settingsOwnerId) { it.copy(thinkingBudgetEnabled = enabled) } },
                        onThinkingBudgetTokensChange = { tokens -> viewModel.updateConversationSetting(conversationControls.settingsOwnerId) { it.copy(thinkingBudgetTokens = tokens) } },
                        lowContextModeEnabled = conversationControls.lowContextModeEnabled,
                        // The model row owns its selection tick. Repeating it here produced the
                        // previous double buzz for one physical tap.
                        onModelSelect = { viewModel.setActiveModel(it) },
                        groupMode = conversationControls.isGroupChat,
                        onAllMediaClick = { urls, idx -> onMediaClick(urls, idx) },
                        onFileContentClick = { name, content -> viewModel.mediaPreview.showFile(name, content) },
                        modifier = Modifier,
                        textFieldState = textFieldState,
                        composerState = composer,
                        focusRequester = inputFocusRequester,
                        onInputFocusChanged = { focused ->
                            scrollCoordinator.setComposerInputFocused(focused)
                        },
                        onPdfPagesClick = { pages, idx -> onPdfPagesClick?.invoke(pages, idx) },
                        onPdfPreviewSelect = { pages, idx -> onPdfPreviewSelect?.invoke(pages, idx) },
                        pdfViewerSelection = pdfViewerSelection,
                        onTogglePdfSelection = onTogglePdfSelection,
                        onInitPdfSelection = onInitPdfSelection,
                        fullScreenViewerUrls = fullScreenViewerUrls,
                        compactDefaultModel = compactModel,
                        compactDefaultPrompt = compactPrompt,
                        compactDefaultRetainCount = compactRetainCount,
                        contextEstimatedTokens = contextUsage.estimatedTokenCount,
                        contextTokenBudget = contextUsage.tokenBudget,
                        contextCompactThresholdPercent = compactThresholdPercent,
                        contextCompactEnabled = compactEnabled,
                        contextSystemPromptTokens = contextUsage.systemPromptTokens,
                        contextToolTokens = contextUsage.toolTokens,
                        canCompact = currentConversationId != null && !isLoading && !isSwitching && !isStopping,
                        onCompactClick = {
                            dialogState.showManualCompact()
                        },
                        onAdvancedClick = dialogState::showAdvanced,
                        queuedSends = queuedSends,
                        onRemoveQueuedSend = viewModel::removeQueuedSend, onSendQueuedNow = viewModel::sendQueuedNow,
                        isStopping = isStopping,
                    )
            }
            }

            // The breakdown rides in the app window instead of its own dialog window: a dialog
            // takes focus and Android then dismisses the IME, which is exactly what happened when
            // the ring was tapped mid-typing.
            ContextBreakdownOverlay(
                visible = composer.showContextBreakdown,
                estimatedTokens = contextUsage.estimatedTokenCount,
                tokenBudget = contextUsage.tokenBudget,
                systemPromptTokens = contextUsage.systemPromptTokens,
                toolTokens = contextUsage.toolTokens,
                compactThresholdPercent = compactThresholdPercent,
                compactEnabled = compactEnabled,
                onDismiss = { composer.showContextBreakdown = false },
            )
        }
        }

    ChatAppDialogHost(
        state = dialogState,
        viewModel = viewModel,
        haptics = haptics,
        compactModel = compactModel,
        selectedModel = selectedModel,
        compactPrompt = compactPrompt,
        compactRetainCount = compactRetainCount,
        enabledModels = chatEnabledModels,
        modelAliases = chatModelAliases, customProviders = customProviders,
        modelProviderNames = modelProviderNames,
        isCompacting = isCompacting,
    )
    ChatForkConfirmationHost(pendingForkRequest, viewModel) { pendingForkRequest = null }
    VideoSendConfirmHost(viewModel) // Design decision: every video submission is confirmed first.
}

/**
 * Step used to quantise the keyboard inset before it reaches composition.
 *
 * Insets animate, so the raw value changes on nearly every frame of a keyboard open. 16 dp keeps
 * the derived value within a few pixels of the settled position while cutting the number of
 * recompositions from about a dozen to one or two.
 */
