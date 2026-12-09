package uk.jnna.chat.ui.chat.bottombar

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import uk.jnna.chat.model.apiModelName
import uk.jnna.chat.model.ContextBudget
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.*
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.Modifier
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import uk.jnna.chat.R
import uk.jnna.chat.model.AttachmentImportState
import uk.jnna.chat.ui.common.LocalAgoraHaptics
import uk.jnna.chat.ui.common.ThinkingEffortCard
import uk.jnna.chat.ui.common.openAiServiceTierShortLabel
import uk.jnna.chat.ui.common.thinkingControlShortLabel
import uk.jnna.chat.ui.motion.LocalAgoraMotionPolicy
import uk.jnna.chat.ui.chat.rememberImageJobSendBlocked
import androidx.compose.ui.text.style.TextOverflow
import uk.jnna.chat.viewmodel.ConversationComposerController
import uk.jnna.chat.viewmodel.ConversationComposerSnapshot
import uk.jnna.chat.viewmodel.ConversationComposerSubmissionController
import uk.jnna.chat.viewmodel.QueuedSend
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.ModelMediaKindResolver
import uk.jnna.chat.data.ModelVideoCapabilityResolver
import uk.jnna.chat.data.thinkingCapabilityForSelectedModel
import uk.jnna.chat.model.ModelId
import uk.jnna.chat.model.OpenAiServiceTiers
import uk.jnna.chat.model.ThinkingResolution
import uk.jnna.chat.util.Constants
import uk.jnna.chat.data.providerDisplayName
import uk.jnna.chat.data.modelDisplayName
import uk.jnna.chat.ui.components.AgoraDropdownMenuItem
import uk.jnna.chat.ui.theme.GlassWeight
import uk.jnna.chat.ui.theme.glassSurface
import uk.jnna.chat.ui.components.AgoraExposedDropdownMenu
internal val CHAT_BOTTOM_BAR_OUTER_RADIUS = 28.dp
internal val CHAT_BOTTOM_BAR_OUTER_SHAPE = RoundedCornerShape(CHAT_BOTTOM_BAR_OUTER_RADIUS)
// Composer geometry, measured from the panel's outer edge. There is no expand mode any more: the
// field grows to a third of the window and then scrolls internally. The row is deliberately short:
// model + plus + send only, so the panel reads as one line of chrome instead of a toolbar.
internal val COMPOSER_CONTROL_HEIGHT = 38.dp
internal val COMPOSER_CONTROLS_INSET = 8.dp
// Text and controls share the panel's corner inset; the two side insets stay equal so a one-line
// draft is optically centred against the send button.
internal val COMPOSER_CORNER_CONTENT_INSET = 16.dp
// The input text starts 16 dp from the start edge and 10 dp from the top, and ends 10 dp above the
// controls row.
internal val COMPOSER_TEXT_START_INSET = 16.dp
internal val COMPOSER_TEXT_TOP_INSET = 10.dp
internal val COMPOSER_TEXT_CONTROLS_GAP = 10.dp
// Host padding shared by the status rows and attachment previews.
internal val COMPOSER_HOST_SIDE_PADDING = 4.dp
internal val COMPOSER_HOST_TOP_PADDING = 6.dp
internal fun contextUsageExceedsCompactThreshold(
    estimatedTokens: Int, tokenBudget: Int, thresholdPercent: Int,
): Boolean {
    val normalizedBudget = tokenBudget.coerceAtLeast(1)
    val normalizedPercent = thresholdPercent.coerceIn(50, 100)
    val threshold = ((normalizedBudget.toLong() * normalizedPercent + 99L) / 100L)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return tokenBudget > 0 && estimatedTokens > threshold
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ChatBottomBar(
    submissionController: ConversationComposerSubmissionController,
    composerOwnerId: String,
    composerController: ConversationComposerController,
    composerSnapshot: ConversationComposerSnapshot,
    onStopGeneration: () -> Unit = {},
    isLoading: Boolean,
    isCompacting: Boolean = false,
    isSwitching: Boolean = false,
    enabledModels: Set<String>,
    selectedModel: String,
    modelAliases: Map<String, String> = emptyMap(),
    modelProviderNames: Map<String, Boolean> = emptyMap(),
    customProviders: List<CustomProviderConfig> = emptyList(),
    deepseekWebSearchAvailable: Boolean = false,
    deepseekWebSearchEnabled: Boolean = false,
    deepseekWebSearchModelSupported: Boolean = false,
    thinkingEnabled: Boolean = true,
    thinkingLevel: String = "medium",
    thinkingBudgetEnabled: Boolean = false,
    thinkingBudgetTokens: Int = 4096,
    openAiServiceTierAvailable: Boolean = false,
    openAiServiceTierEnabled: Boolean = false,
    openAiServiceTier: String = "auto",
    lowContextModeEnabled: Boolean = false,
    onDeepSeekWebSearchToggle: (Boolean) -> Unit = {},
    onThinkingToggle: (Boolean) -> Unit = {},
    onThinkingLevelChange: (String) -> Unit = {},
    onThinkingBudgetEnabledChange: (Boolean) -> Unit = {},
    onThinkingBudgetTokensChange: (Int) -> Unit = {},
    onOpenAiServiceTierToggle: (Boolean) -> Unit = {},
    onOpenAiServiceTierChange: (String) -> Unit = {},
    onModelSelect: (String) -> Unit,
    /**
     * 群聊：模型、联网、思考都由**每个成员**自己配，输入框里再放这三个开关只会与实际请求打架
     * 。隐藏它们，其余（附件、上下文环、发送）保留。
     */
    groupMode: Boolean = false,
    onAllMediaClick: ((urls: List<String>, index: Int) -> Unit)? = null,
    onFileContentClick: ((fileName: String, content: String) -> Unit)? = null,
    onPdfPagesClick: ((pages: List<String>, startIndex: Int) -> Unit)? = null,
    onPdfPreviewSelect: ((pages: List<String>, startIndex: Int) -> Unit)? = null,
    pdfViewerSelection: Set<Int> = emptySet(),
    onTogglePdfSelection: ((Int) -> Unit)? = null,
    onInitPdfSelection: ((Set<Int>) -> Unit)? = null,
    fullScreenViewerUrls: List<String>? = null,
    modifier: Modifier = Modifier,
    textFieldState: TextFieldState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() },
    composerState: ChatComposerState = rememberChatComposerState(),
    /** Launchers published to the function drawer, which is rendered by the chat screen. */
    attachmentActions: ComposerAttachmentActions = remember { ComposerAttachmentActions() },
    focusRequester: FocusRequester = FocusRequester(),
    onInputFocusChanged: (Boolean) -> Unit = {},
    onAdvancedClick: () -> Unit = {},
    compactDefaultModel: String? = null,
    compactDefaultPrompt: String = "",
    compactDefaultRetainCount: Int = 6,
    contextEstimatedTokens: Int = 0,
    contextTokenBudget: Int = ContextBudget.DEFAULT_TOKENS,
    contextCompactThresholdPercent: Int = 90,
    contextCompactEnabled: Boolean = true,
    contextSystemPromptTokens: Int = 0,
    contextToolTokens: Int = 0,
    canCompact: Boolean = false,
    onCompactClick: () -> Unit = {},
    queuedSends: List<QueuedSend> = emptyList(),
    onRemoveQueuedSend: (String) -> Unit = {},
    onSendQueuedNow: () -> Unit = {},
    isStopping: Boolean = false,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val scrollState = rememberScrollState()
    val isModelValid = selectedModel.isNotBlank() && enabledModels.contains(selectedModel)
    val modelId = ModelId.parse(selectedModel)
    val thinkingCapability = remember(selectedModel, customProviders) {
        thinkingCapabilityForSelectedModel(selectedModel, customProviders)
    }
    // An image model answers with pixels: it has no reasoning switch and no web-search switch, so
    // neither control is offered for it. Hiding beats disabling — a control that cannot do anything
    // reads as a bug, and the request side would ignore both anyway. A video model is the same case
    // with a job endpoint instead of an image endpoint.
    val selectedModelIsImageModel = ModelImageCapabilityResolver.isImageModel(selectedModel) ||
        ModelVideoCapabilityResolver.isVideoModel(selectedModel)
    val displayedThinking = ThinkingResolution.resolve(
        thinkingCapability,
        thinkingEnabled,
        thinkingLevel,
        thinkingBudgetEnabled,
        thinkingBudgetTokens,
    )
    val displayedThinkingLevel = displayedThinking.effort
        ?: thinkingCapability.nearestEffort(thinkingLevel) ?: thinkingLevel
    val displayedThinkingEnabled = displayedThinking.enabled
    val displayedThinkingBudgetEnabled = displayedThinking.budgetTokens != null
    val displayedThinkingBudgetTokens = displayedThinking.budgetTokens ?: thinkingBudgetTokens
    val availableServiceTiers = OpenAiServiceTiers.availableTiers(
        modelId.modelName,
        officialProvider = modelId.providerName == Constants.PROVIDER_OPENAI,
    )
    val displayedServiceTier = OpenAiServiceTiers.mappedTier(
        openAiServiceTier,
        modelId.modelName,
        officialProvider = modelId.providerName == Constants.PROVIDER_OPENAI,
    )
    val submissionState = remember(submissionController, composerOwnerId) {
        submissionController.observeState(composerOwnerId)
    }
    DisposableEffect(submissionController, composerOwnerId) {
        onDispose { submissionController.releaseState(composerOwnerId) }
    }
    val submission by submissionState.collectAsState()
    val composer = composerState
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val activityLaunchScope = rememberCoroutineScope()
    suspend fun withOwner(ownerId: String, action: suspend () -> Unit): Boolean {
        if (submissionController.snapshot(ownerId).isFrozen) return false
        composerController.load(ownerId)
        return try {
            if (submissionController.snapshot(ownerId).isFrozen) false else {
                action()
                true
            }
        } finally {
            withContext(NonCancellable) { composerController.release(ownerId) }
        }
    }
    fun importUris(ownerId: String, uris: List<Uri>, forcedType: String? = null, emitSuccessHaptic: Boolean = true) {
        if (uris.isEmpty() || submissionController.snapshot(ownerId).isFrozen) return
        activityLaunchScope.launch {
            val (attachments, rejected) = inspectAttachmentIngress(
                context,
                uris,
                forcedType,
                composer.acceptsLocalSandboxAttachments(),
            )
            if (submissionController.snapshot(ownerId).isFrozen) return@launch
            composer.reportUnsupportedFiles(rejected)
            if (attachments.isEmpty()) return@launch
            var imported = false
            if (withOwner(ownerId) {
                for (attachment in attachments) {
                    if (submissionController.snapshot(ownerId).isFrozen) break
                    imported = composerController.importAttachment(ownerId, attachment) || imported
                }
            } && imported && emitSuccessHaptic) haptics.selection()
        }
    }
    val clipboardImageReceiver = remember(context, composerOwnerId, composer) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                val imageUris = mutableListOf<Uri>()
                val advertisesImages = transferableContent.hasMediaType(MediaType.Image)
                val remaining = transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    val resolvedMime = context.contentResolver.getType(uri)
                    val isImage = resolvedMime?.startsWith("image/") == true ||
                        (resolvedMime == null && advertisesImages)
                    if (isImage) imageUris += uri
                    isImage
                }
                importUris(composerOwnerId, imageUris, "image", emitSuccessHaptic = false)
                return remaining
            }
        }
    }
    val showThinkingSheetState = rememberSaveable { mutableStateOf(false) }
    var showThinkingSheet by showThinkingSheetState
    LaunchedEffect(fullScreenViewerUrls) {
        if (
            fullScreenViewerUrls == null &&
            composer.pdfDialogHiddenForPreview &&
            composer.pendingPdfAttachmentId != null
        ) {
            composer.showPdfPageDialog = true
            composer.pdfDialogHiddenForPreview = false
        }
    }
    LaunchedEffect(openAiServiceTierAvailable) {
        if (!openAiServiceTierAvailable) composer.showServiceTierSheet = false
    }
    LaunchedEffect(composerOwnerId, composerSnapshot.attachments, submission.isFrozen) {
        if (submission.isFrozen) {
            composer.resetPendingPdfState()
            composer.resetPendingVideoState()
            return@LaunchedEffect
        }
        if (composer.pendingPdfOwnerId != null && composer.pendingPdfOwnerId != composerOwnerId) {
            composer.resetPendingPdfState()
        }
        if (
            composer.pendingPdfOwnerId == composerOwnerId &&
            composer.pendingPdfAttachmentId != null &&
            composerSnapshot.attachments.none {
                it.localId == composer.pendingPdfAttachmentId &&
                    it.type == "pdf" && it.importState == AttachmentImportState.PROCESSING &&
                    it.selectedPages == null
            }
        ) composer.resetPendingPdfState()
        if (composer.pendingPdfAttachmentId == null) {
            composerSnapshot.attachments.firstOrNull {
                it.type == "pdf" && it.importState == AttachmentImportState.PROCESSING &&
                    it.selectedPages == null && (it.pageCount ?: 0) > 0
            }?.let { attachment ->
                composer.pendingPdfOwnerId = composerOwnerId
                composer.pendingPdfAttachmentId = attachment.localId
                composer.showPdfPageDialog = true
                onInitPdfSelection?.invoke((0 until minOf(attachment.pageCount ?: 0, 5)).toSet())
            }
        }
        if (composer.pendingVideoOwnerId != null && composer.pendingVideoOwnerId != composerOwnerId) {
            composer.resetPendingVideoState()
        }
        if (
            composer.pendingVideoOwnerId == composerOwnerId &&
            composer.pendingVideoAttachmentId != null &&
            composerSnapshot.attachments.none {
                it.localId == composer.pendingVideoAttachmentId &&
                    it.type == "video" && it.importState == AttachmentImportState.PROCESSING &&
                    it.frameCount == null
            }
        ) composer.resetPendingVideoState()
        if (composer.pendingVideoAttachmentId == null && composer.pendingPdfAttachmentId == null) {
            composerSnapshot.attachments.firstOrNull {
                it.type == "video" && it.importState == AttachmentImportState.PROCESSING &&
                    it.frameCount == null && it.localPath != null
            }?.let { attachment ->
                composer.pendingVideoOwnerId = composerOwnerId
                composer.pendingVideoAttachmentId = attachment.localId
                composer.showVideoSliceDialog = true
            }
        }
    }

    var pendingPhotoOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVideoPickerOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFileOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    val photoLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> pendingPhotoOwnerId?.let { importUris(it, uris, "image") }; pendingPhotoOwnerId = null }
    val videoLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> pendingVideoPickerOwnerId?.let { importUris(it, uris, "video") }; pendingVideoPickerOwnerId = null }
    val fileLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()
    ) { uris -> pendingFileOwnerId?.let { importUris(it, uris) }; pendingFileOwnerId = null }
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraPermissionPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraPermissionOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    var internalCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var internalCameraOwnerId by rememberSaveable { mutableStateOf<String?>(null) }
    val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture()
    ) { captured ->
        val path = pendingCameraPath
        val ownerId = pendingCameraOwnerId
        pendingCameraPath = null
        pendingCameraOwnerId = null
        if (path != null && ownerId != null) composer.completeCameraCapture(
            ownerId, composerController, submissionController, path, captured,
        )
    }
    val cameraPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val path = pendingCameraPermissionPath
        val ownerId = pendingCameraPermissionOwnerId
        pendingCameraPermissionPath = null
        pendingCameraPermissionOwnerId = null
        if (granted && path != null && ownerId != null && !submissionController.snapshot(ownerId).isFrozen) {
            internalCameraPath = path
            internalCameraOwnerId = ownerId
        } else if (path != null && ownerId != null) {
            composer.completeCameraCapture(
                ownerId, composerController, submissionController, path, captured = false,
            )
            if (!granted) composer.reportCameraPreparationFailure()
        }
    }
    fun launchInternalCamera(ownerId: String, privatePath: String) {
        if (
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.CAMERA,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            internalCameraPath = privatePath
            internalCameraOwnerId = ownerId
        } else {
            pendingCameraPermissionPath = privatePath
            pendingCameraPermissionOwnerId = ownerId
            cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
        }
    }
    // Hoisted here because the panel is rendered inside the composer, above the input, and not
    // as a popup. A focusable popup steals the window focus and collapses the IME mid-typing.
    var showThinkingCard by remember { mutableStateOf(false) }
    // The function drawer is rendered below the composer by the chat screen; this row owns the
    // launchers, so it publishes them for the drawer's attachment tiles.
    SideEffect {
        attachmentActions.onCamera = {
            activityLaunchScope.launch {
                val target = composer.createCameraCaptureTarget()
                if (target == null) {
                    composer.reportCameraPreparationFailure()
                    return@launch
                }
                if (canLaunchSystemImageCapture(context)) {
                    pendingCameraPath = target.privatePath
                    pendingCameraOwnerId = composerOwnerId
                    runCatching { cameraLauncher.launch(target.uri) }
                        .onFailure {
                            pendingCameraPath = null
                            pendingCameraOwnerId = null
                            launchInternalCamera(composerOwnerId, target.privatePath)
                        }
                } else {
                    launchInternalCamera(composerOwnerId, target.privatePath)
                }
            }
        }
        attachmentActions.onPhotos = {
            pendingPhotoOwnerId = composerOwnerId
            photoLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                ),
            )
        }
        attachmentActions.onVideos = {
            pendingVideoPickerOwnerId = composerOwnerId
            videoLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.VideoOnly,
                ),
            )
        }
        attachmentActions.onFiles = {
            pendingFileOwnerId = composerOwnerId
            fileLauncher.launch("*/*")
        }
    }
    val activeMenuState = remember { mutableStateOf<String?>(null) }
    var activeMenu by activeMenuState
    var lastModelDismissTime by remember { mutableLongStateOf(0L) }
    val capabilityControlsEnabled = !lowContextModeEnabled

    // Resolved once and reused by both the composer prompt and the model chip, so the two can
    // never disagree about which endpoint the next send reaches.
    val composerModelLabel = if (isModelValid) {
        modelDisplayName(
            selectedModel,
            modelAliases,
            customProviders,
            modelProviderNames[selectedModel] != false,
        )
    } else {
        ""
    }
    ChatComposerLayout(
        textFieldState = textFieldState,
        focusRequester = focusRequester,
        onInputFocusChanged = { focused ->
            if (focused) composer.showFunctionDrawer = false
            onInputFocusChanged(focused)
        },
        modifier = modifier,
        inputModifier = Modifier.contentReceiver(clipboardImageReceiver),
        scrollState = scrollState,
        placeholderModelName = composerModelLabel,
        statusContent = {
            ComposerStatusColumn(
                queuedSends = queuedSends,
                onRemoveQueuedSend = onRemoveQueuedSend,
                modifier = Modifier.zIndex(0f),
            )
            AnimatedVisibility(
                visible = showThinkingCard && !groupMode,
                enter = fadeIn(tween(160)) + expandVertically(tween(200)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
            ) {
                // No panel of its own: the composer already paints one, and a second pane inside
                // it read as two nested frames. A hairline separator does the dividing instead.
                Box(modifier = Modifier.fillMaxWidth()) {
                    ThinkingEffortCard(
                        enabled = displayedThinkingEnabled,
                        level = displayedThinkingLevel,
                        availableEfforts = thinkingCapability.supportedEfforts,
                        canDisable = thinkingCapability.canDisableThinking,
                        onEnabledChange = onThinkingToggle,
                        onLevelChange = onThinkingLevelChange,
                    )
                }
            }
        },
        attachmentContent = {
        if (composerSnapshot.attachments.isNotEmpty()) {
            AttachmentPreviewRow(
                attachments = composerSnapshot.attachments,
                editable = !submission.isFrozen,
                onRemove = { id -> activityLaunchScope.launch { withOwner(composerOwnerId) { composerController.remove(composerOwnerId, id) } } },
                onRetry = { id -> activityLaunchScope.launch { withOwner(composerOwnerId) { composerController.retry(composerOwnerId, id) } } },
                onAllMediaClick = onAllMediaClick,
                onFileContentClick = onFileContentClick,
                onPdfPagesClick = onPdfPagesClick,
            )
        }
        },
    ) {
        // Left: the model pill. Right: plus and send. Everything else the composer used to carry
        // moved into the plus card, which is what turns this row from a toolbar into one line.
        Row(
            modifier = Modifier.weight(1f).height(COMPOSER_CONTROL_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val displayText = when {
                isModelValid -> composerModelLabel
                enabledModels.isNotEmpty() -> stringResource(R.string.select_model)
                else -> stringResource(R.string.no_model_selected)
            }
            if (!groupMode) ComposerModelSelector(
                displayText = displayText,
                isModelValid = isModelValid,
                expanded = activeMenu == "model",
                onClick = {
                    val now = System.currentTimeMillis()
                    if (activeMenu == "model") activeMenu = null
                    else if (now - lastModelDismissTime > 200) activeMenu = "model"
                },
                onDismissRequest = {
                    if (activeMenu == "model") {
                        activeMenu = null
                        lastModelDismissTime = System.currentTimeMillis()
                    }
                },
            ) {
                if (enabledModels.isEmpty()) {
                    AgoraDropdownMenuItem(
                        text = { Text(stringResource(R.string.models_no_models)) },
                        onClick = {
                            activeMenu = null
                            lastModelDismissTime = 0L
                        },
                        enabled = false,
                    )
                } else {
                    // Grouped by provider, then alphabetical: the enabled set is insertion-ordered,
                    // which would otherwise scramble providers together in the picker.
                    //
                    // Design decision: the conversation picker offers chat models only. A standalone image
                    // model or a pure video model answers a turn with no text at all, which reads as
                    // a broken chat; those two families are reachable from the drawer's own cells.
                    // The validity check above still reads the full enabled set, so a model picked
                    // from a media slot stays sendable.
                    val chatSelectableModels = remember(enabledModels) {
                        ModelMediaKindResolver.chatSelectable(enabledModels)
                    }
                    val sortedModels = remember(chatSelectableModels, customProviders) {
                        chatSelectableModels.sortedWith(
                            compareBy(
                                {
                                    providerDisplayName(
                                        ModelId.parse(it).providerName,
                                        customProviders,
                                    ).lowercase()
                                },
                                { ModelId.parse(it).apiModelName.lowercase() },
                            ),
                        )
                    }
                    sortedModels.forEach { model ->
                        ComposerModelMenuItem(
                            displayText = modelDisplayName(
                                model,
                                modelAliases,
                                customProviders,
                                modelProviderNames[model] != false,
                            ),
                            selected = model == selectedModel,
                            onClick = {
                                haptics.selection()
                                onModelSelect(model)
                                activeMenu = null
                                lastModelDismissTime = 0L
                            },
                        )
                    }
                }
            }
            // Capabilities sit next to the model, not next to Send: they describe the next request,
            // so they belong to the "what will be sent" cluster on the left.
            // Group chats: thinking is per member (member settings own the level), so the
            // conversation-level toggle would edit a value no member request reads — hide it.
            if (!groupMode && !selectedModelIsImageModel &&
                (thinkingCapability.canDisableThinking || displayedThinkingEnabled)
            ) {
                ComposerCapabilityToggle(
                    iconRes = R.drawable.neurology_24,
                    active = displayedThinkingEnabled,
                    enabled = capabilityControlsEnabled,
                    contentDescription = stringResource(R.string.thinking),
                    onClick = { showThinkingCard = !showThinkingCard },
                )
            }
            // Model-level support belongs in the render condition, not only in the enabled state: a
            // visible icon that cannot be switched on is a dead control, and the user cannot tell it
            // apart from a broken one. The two booleans answer different questions — availability
            // asks whether this endpoint offers search at all (an unrecognised relay host answers
            // no and never reaches here), model support asks whether this model accepts it
            // (official DeepSeek Pro, Doubao, Kimi, Step: no).
            if (deepseekWebSearchAvailable && deepseekWebSearchModelSupported &&
                !groupMode && !selectedModelIsImageModel
            ) {
                ComposerCapabilityToggle(
                    icon = Icons.Default.TravelExplore,
                    active = deepseekWebSearchEnabled && deepseekWebSearchModelSupported,
                    enabled = capabilityControlsEnabled && deepseekWebSearchModelSupported,
                    contentDescription = stringResource(R.string.deepseek_web_search),
                    onClick = { onDeepSeekWebSearchToggle(!deepseekWebSearchEnabled) },
                )
            }
            ComposerContextIndicator(
                estimatedTokens = contextEstimatedTokens,
                tokenBudget = contextTokenBudget,
                compactThresholdPercent = contextCompactThresholdPercent,
                compactEnabled = contextCompactEnabled,
                systemPromptTokens = contextSystemPromptTokens,
                toolTokens = contextToolTokens,
                expanded = false,
                onClick = {
                    composer.showFunctionDrawer = false
                    composer.showContextBreakdown = true
                },
                onDismissRequest = {},
            )
        }
        // §16: a blocked send button needs a visible reason, or it reads as a frozen app.
        if (rememberImageJobSendBlocked(composerOwnerId)) {
            Text(
                text = stringResource(R.string.image_gen_waiting_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ComposerPlusButton(
                expanded = composer.showFunctionDrawer,
                enabled = !submission.isFrozen,
                onClick = { composer.showFunctionDrawer = !composer.showFunctionDrawer },
            )
            Spacer(Modifier.width(COMPOSER_SEND_BUTTON_GAP))
            ComposerSendButton(
                textFieldState = textFieldState,
                ownerId = composerOwnerId,
                snapshot = composerSnapshot,
                submissionController = submissionController,
                submission = submission,
                isLoading = isLoading,
                isSwitching = isSwitching,
                isStopping = isStopping,
                isModelValid = isModelValid,
                hasQueuedSends = queuedSends.isNotEmpty(),
                onSendQueued = onSendQueuedNow,
                onStopGeneration = onStopGeneration,
            )
        }
    }

    ChatBottomBarOverlayHost(
        showThinkingSheet = showThinkingSheet,
        onDismissThinkingSheet = { showThinkingSheet = false },
        thinkingEnabled = displayedThinkingEnabled,
        thinkingLevel = displayedThinkingLevel,
        thinkingCapability = thinkingCapability,
        thinkingBudgetEnabled = displayedThinkingBudgetEnabled,
        thinkingBudgetTokens = displayedThinkingBudgetTokens,
        onThinkingToggle = onThinkingToggle,
        onThinkingLevelChange = onThinkingLevelChange,
        onThinkingBudgetEnabledChange = onThinkingBudgetEnabledChange,
        onThinkingBudgetTokensChange = onThinkingBudgetTokensChange,
        showOpenAiServiceTierSheet = composer.showServiceTierSheet,
        openAiServiceTierAvailable = openAiServiceTierAvailable,
        onDismissOpenAiServiceTierSheet = { composer.showServiceTierSheet = false },
        openAiServiceTierEnabled = openAiServiceTierEnabled,
        openAiServiceTier = displayedServiceTier,
        availableServiceTiers = availableServiceTiers,
        onOpenAiServiceTierToggle = onOpenAiServiceTierToggle,
        onOpenAiServiceTierChange = onOpenAiServiceTierChange,
        internalCameraPath = internalCameraPath,
        internalCameraOwnerId = internalCameraOwnerId,
        onInternalCameraCleared = { internalCameraPath = null; internalCameraOwnerId = null },
        composerOwnerId = composerOwnerId,
        composerController = composerController,
        submissionController = submissionController,
        composerSnapshot = composerSnapshot,
        composer = composer,
        pdfViewerSelection = pdfViewerSelection,
        onTogglePdfSelection = onTogglePdfSelection,
        onPdfPreviewSelect = onPdfPreviewSelect,
    )

}
