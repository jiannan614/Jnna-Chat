package uk.jnna.chat.viewmodel

import android.app.Application
import uk.jnna.chat.util.DebugLog
import uk.jnna.chat.api.LlmProvider
import uk.jnna.chat.api.ProviderConfig
import uk.jnna.chat.api.StreamEvent
import uk.jnna.chat.api.resolveRequest
import uk.jnna.chat.api.openai.OpenAiImagesProvider
import uk.jnna.chat.api.util.GeneratedImageStore
import uk.jnna.chat.api.util.GeneratedVideoStore
import uk.jnna.chat.api.video.VideoGenerationProvider
import uk.jnna.chat.data.CustomProviderConfig
import uk.jnna.chat.data.ImageGenerationUsage
import uk.jnna.chat.data.VideoGenerationSettings
import uk.jnna.chat.data.VideoGenerationUsage
import uk.jnna.chat.data.ModelImageCapabilityResolver
import uk.jnna.chat.data.ModelVideoCapabilityResolver
import uk.jnna.chat.data.replaceCustomProviderIdsForDisplay

import uk.jnna.chat.data.local.MessageEntity
import uk.jnna.chat.model.ChatMessage
import uk.jnna.chat.model.MessageStatus
import uk.jnna.chat.model.Participant
import uk.jnna.chat.model.RunEffectIdentity
import uk.jnna.chat.model.ToolExecutionStates
import uk.jnna.chat.R
import uk.jnna.chat.service.AgoraForegroundService
import uk.jnna.chat.service.AppForegroundTracker
import uk.jnna.chat.api.util.ContextTokenEstimator
import uk.jnna.chat.api.util.tokens.FixedContextComposition
import uk.jnna.chat.util.AttachmentFiles
import uk.jnna.chat.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal suspend fun acquireGenerationForegroundLease(
    managedExternally: Boolean,
    acquire: suspend () -> Boolean,
): Boolean {
    if (managedExternally) return false
    return acquire()
}

class GenerationManager internal constructor(
    private val app: Application,
    private val conversations: uk.jnna.chat.data.repository.ConversationRepository,
    private val context: android.content.Context,
    private val customProviders: () -> List<CustomProviderConfig> = { emptyList() },
    memoryDao: uk.jnna.chat.data.local.MemoryDao? = null,
    userProfileDao: uk.jnna.chat.data.local.UserProfileDao? = null,
    globalWriteEnabled: () -> Boolean = { false },
    /** §10 bridge; null disables markup-driven image jobs entirely. */
    private val imageBridge: ImageBridgeDispatcher? = null,
) {
    private val providerPassEffects = ProviderPassEffectExecutor()
    private val runFinalizationExecutor = GenerationRunFinalizationExecutor(conversations)
    private val apiPathBuilder = GenerationApiPathBuilder(
        conversations = conversations,
        generationErrorFormatter = { raw ->
            normalizePersistedGenerationErrorText(context, raw)
        },
    )
    private val completionEffects = GenerationCompletionEffectsExecutor(
        isAppInForeground = { AppForegroundTracker.isInForeground },
        releaseForegroundLease = AgoraForegroundService::release,
        notify = ::showTerminalNotification,
        memoryRunner = memoryDao?.let {
            MemoryEffectRunner(
                dao = it,
                profileDao = userProfileDao,
                globalWriteEnabled = globalWriteEnabled,
            )
        },
    )

    internal fun showTerminalNotification(
        text: String,
        conversationId: String,
        status: MessageStatus,
    ) {
        AgoraForegroundService.showTerminalNotification(
            context = app,
            responseText = replaceCustomProviderIdsForDisplay(text, customProviders()),
            conversationId = conversationId,
            isError = status == MessageStatus.ERROR,
        )
    }

    internal fun fixedContextTokenCost(
        config: GenerationConfig,
    ): Int = ContextTokenEstimator.forModel(config.modelId).estimateFixed(
        systemPrompt = config.effectiveSystemPrompt,
        tools = emptyList(),
        initialUserPrompt = config.initialUserPrompt,
    )
    /** The same cost as [fixedContextTokenCost], split for the context indicator. */
    internal fun fixedContextComposition(
        config: GenerationConfig,
    ): FixedContextComposition =
        ContextTokenEstimator.forModel(config.modelId).estimateFixedComposition(
            systemPrompt = config.effectiveSystemPrompt,
            tools = emptyList(),
            initialUserPrompt = config.initialUserPrompt,
        )

    internal suspend fun resolvedFixedContextTokenCost(
        config: GenerationConfig,
        context: GenerationContext,
    ): Int {
        val resolver = config.requestResolver ?: return fixedContextTokenCost(config)
        val providerConfig = ProviderConfig(
            apiKey = config.apiKey,
            modelId = config.modelId,
            maxContextWindow = config.maxContextWindow,
            tools = emptyList(),
            includeImages = !context.imageTranscriptionEnabled,
            requestResolver = resolver,
        )
        val resolvedRequest = providerConfig.resolveRequest(emptyList())
        return ContextTokenEstimator.forModel(config.modelId).estimateFixed(
            systemPrompt = resolvedRequest.systemPrompt,
            tools = emptyList(),
            initialUserPrompt = config.initialUserPrompt,
        )
    }

    internal suspend fun buildApiPath(request: GenerationApiPathRequest): GenerationApiPath =
        apiPathBuilder.build(request)

    internal suspend fun generate(
        conversationId: String,
        modelMessageId: String,
        startTime: Long,
        modelName: String,
        runId: String,
        pass: Int,
        ownerToken: Long,
        config: GenerationConfig,
        ctx: GenerationContext,
        providerInstances: Map<String, LlmProvider>,
        generationJob: kotlinx.coroutines.Job?,
        callbacks: GenerationCallbacks,
        streamScope: StreamScope? = null,
        requestTrace: uk.jnna.chat.api.HttpClient.RequestTrace? = null,
    ): GenerationExecutionResult =
        uk.jnna.chat.api.HttpClient.withStreamScope(streamScope, requestTrace) {
        // Bind every provider/tool stream opened by this generation to its coroutine-local
        // StreamScope. Parallel conversations therefore cannot overwrite one another's Stop
        // ownership, while child dispatcher hops inherit the same context element.
        // Destructure into locals so the body below reads exactly as before.
        val (onStreamUpdate, onLoadingChange, onStreamClear, isLatestPersist) = callbacks

        var foregroundLeaseAcquired = false
        // Set when this Run reaches a tool-round boundary with guidance waiting for a fresh Run.
        val output = GenerationOutputAccumulator(config.providerName)
        var parentId: String? = null
        var modelRunSequence = -1L
        val transcriptionManager = TranscriptionManager(providerInstances, conversations, context)
        val transcriptionExecution =
            GenerationTranscriptionStage(transcriptionManager).newExecution()
        val checkpoints = StreamingMessageCheckpoints(
            scope = CoroutineScope(currentCoroutineContext()),
            isLatestPersist = isLatestPersist,
            persist = { message ->
                conversations.updateStreamingMessageCheckpoint(message)
            },
            onFailure = { error ->
                DebugLog.e("AgoraVM", "Failed to persist streaming checkpoint", error)
            },
        )
        var terminalPersisted = false
        var terminalConversationVisible: Boolean? = null
        var terminalOutputText = ""
        // Parsed from the raw reply before the clean text is persisted: the same single parse
        // produces both halves, so the bubble, the database and the executed ops can never diverge.
        var terminalMemoryOps: List<uk.jnna.chat.api.MemoryOp> = emptyList()
        var terminalMemoryDropped = 0
        /** Raw reply text kept only when it carried `<image_ops>`; the bridge re-parses it. */
        var terminalImageMarkupText: String? = null
        // Captured while the request path is in scope; the terminal write lives in `finally` and
        // cannot see it. See the no-sources diagnostic below.
        var terminalSearchEffective = false
        var terminalSearchFlavor = uk.jnna.chat.data.VendorFlavor.AUTO

        fun projectOutput(message: ChatMessage): ChatMessage =
            message.withBoundedOutputTextTransform(callbacks.transformFinalText)

        fun adoptIncompleteTranscriptionSnapshot() {
            transcriptionExecution.incompleteSnapshot()?.let { snapshot ->
                output.totalText.clear()
                output.totalText.append(snapshot.text)
                output.totalThoughts = snapshot.thoughts.orEmpty()
                output.totalThoughtTitle = snapshot.thoughtTitle
                output.totalTokenCount = snapshot.tokenCount
                output.totalTokenUsage = snapshot.tokenUsage
                output.thoughtTiming.adoptTotalDuration(snapshot.thoughtTimeMs)
                output.generatedImages.clear()
                output.generatedImages.addAll(snapshot.images)
                output.toolOverlay.replaceAll(snapshot.segments.orEmpty())
            }
        }

        // Generated images are claimed by this object until the terminal row owns them; the
        // finally block releases the claim, so a path is never both unreferenced and undeletable.
        val generatedImageOwner = Any()

        try {
            val chatProvider = requireRegisteredProvider(providerInstances, config.providerName)
            onLoadingChange(true)
            // Slot ownership (generating flag / active set) is claimed synchronously by the
            // controller before this coroutine runs — GenerationManager no longer touches it.
            uk.jnna.chat.util.CrashReporter.note("generate provider=${config.providerName}")
            output.thinkingPlaceholder = context.getString(R.string.thinking_ellipsis)
            val placeholder = checkNotNull(conversations.getMessage(modelMessageId)) {
                "Generation placeholder $modelMessageId does not exist"
            }
            check(placeholder.runId == runId) {
                "Generation placeholder $modelMessageId is not owned by Run $runId"
            }
            check(conversations.getRun(runId)?.currentPass == pass) {
                "Generation pass $pass is not current for Run $runId"
            }
            modelRunSequence = placeholder.runSequence
            parentId = placeholder.parentId
            requestTrace?.mark("generation_state_ready")
            foregroundLeaseAcquired = acquireGenerationForegroundLease(
                managedExternally = ctx.foregroundServiceManagedExternally,
                acquire = {
                    withContext(Dispatchers.Main) {
                        AgoraForegroundService.acquire(app, modelMessageId, conversationId)
                    }
                },
            )

            // Stage 1: Image Transcription
            val transcription = transcriptionExecution.execute(
                request = GenerationTranscriptionStageRequest(
                    conversationId = conversationId,
                    runId = runId,
                    pass = pass,
                    parentId = parentId,
                    context = ctx,
                    generationJob = generationJob,
                    modelMessageId = modelMessageId,
                    startTime = startTime,
                ),
                onSnapshot = { snapshot, forceCheckpoint ->
                    val projected = projectOutput(snapshot)
                    onStreamUpdate(projected)
                    checkpoints.persist(projected, forceCheckpoint)
                },
            )
            if (transcription.segments.isNotEmpty()) {
                output.toolOverlay.prependAll(transcription.segments)
            }
            if (transcription.error != null) {
                output.generationErrorMessage = transcription.error
                output.currentStatus = MessageStatus.ERROR
            }

            if (output.currentStatus != MessageStatus.ERROR && ModelImageCapabilityResolver.isImageModel(config.modelId)) {
                // §3.4 daily cap: this is the one place a direct image request is authorised to
                // spend. Refusing here leaves the Run to settle as an error without any request.
                val verdict = ImageGenerationUsage(context).tryConsume()
                if (verdict is ImageGenerationQuota.Verdict.Rejected) {
                    output.generationErrorMessage = imageQuotaMessage(context, verdict)
                    output.currentStatus = MessageStatus.ERROR
                }
            }

            if (output.currentStatus != MessageStatus.ERROR &&
                ModelVideoCapabilityResolver.isVideoModel(config.modelId)
            ) {
                // Design decision: the video ledger is separate from the image ledger, and this is the one
                // place a video job is authorised to spend — immediately before submission, because
                // a job the user stops afterwards still costs the vendor.
                val cap = VideoGenerationSettings(context).dailyCapNow()
                val verdict = VideoGenerationUsage(context).tryConsume(dailyCap = cap)
                if (verdict is VideoGenerationQuota.Verdict.Rejected) {
                    output.generationErrorMessage = videoQuotaMessage(context, verdict, cap)
                    output.currentStatus = MessageStatus.ERROR
                }
            }

            if (output.currentStatus != MessageStatus.ERROR) {
            val (currentPath, rawProviderConfig) = apiPathBuilder.build(
                GenerationApiPathRequest(
                    parentId = parentId,
                    conversationId = conversationId,
                    config = config,
                    context = ctx,
                ),
            )
            requestTrace?.mark(
                "api_path_ready",
                "messages=${currentPath.size} tools=${rawProviderConfig.tools.orEmpty().size}",
            )
            val providerConfig = rawProviderConfig
            // A model that answers with images keeps the same mailbox, Run identity and terminal
            // path; only the endpoint behind the provider slot changes. Text models never match,
            // so their request path is byte-for-byte the one that shipped.
            //
            // A chat-integrated image model (Gemini "Nano Banana") is the exception: its picture
            // arrives inside the ordinary chat stream, so the chat provider stays and is only handed
            // somewhere to write the image parts.
            val chatInlineImage = ModelImageCapabilityResolver.isChatInlineImageModel(config.modelId)
            val videoModel = ModelVideoCapabilityResolver.isVideoModel(config.modelId)
            val effectiveConfig = if (chatInlineImage) {
                providerConfig.copy(
                    inlineImageStore = GeneratedImageStore(app.filesDir),
                    inlineImageOwner = generatedImageOwner,
                )
            } else {
                providerConfig
            }
            val provider = when {
                videoModel -> VideoGenerationProvider(
                    name = chatProvider.name,
                    defaultBaseUrl = chatProvider.defaultBaseUrl,
                    apiKey = providerConfig.apiKey,
                    store = GeneratedVideoStore(app.filesDir),
                    owner = generatedImageOwner,
                    vendorFlavor = providerConfig.vendorFlavor,
                    // Design decision: the length the user picked in the confirmation dialog. It is read here,
                    // at submission time, because the dialog has already written it by then.
                    seconds = VideoSecondsSelection.seconds,
                )

                ModelImageCapabilityResolver.isImageModel(config.modelId) && !chatInlineImage ->
                    OpenAiImagesProvider(
                        name = chatProvider.name,
                        defaultBaseUrl = chatProvider.defaultBaseUrl,
                        apiKey = providerConfig.apiKey,
                        store = GeneratedImageStore(app.filesDir),
                        owner = generatedImageOwner,
                        vendorFlavor = providerConfig.vendorFlavor,
                    )

                else -> chatProvider
            }
            // `deepseekWebSearchEnabled` already holds the capability answer (the builder narrows
            // the raw switch to "this request really searches"), so the diagnostic reuses it
            // instead of deriving a second opinion.
            terminalSearchEffective = providerConfig.deepseekWebSearchEnabled
            terminalSearchFlavor = uk.jnna.chat.api.resolvedSearchFlavor(providerConfig)

            val providerRequestOrdinal = 0

            val uiUpdateGate = StreamingUiUpdateGate()
            var firstUiPublishPending = true

            fun modelMessage() = ChatMessage(
                id = modelMessageId, parentId = parentId,
                text = output.totalText.toString(), thoughts = output.totalThoughts.ifBlank { null },
                thoughtTitle = output.totalThoughtTitle, tokenCount = output.totalTokenCount,
                tokenUsage = output.totalTokenUsage,
                status = output.currentStatus, participant = Participant.MODEL,
                timestamp = startTime, thoughtTimeMs = output.thoughtTiming.totalDurationMs,
                modelName = modelName,
                images = output.generatedImages.toList(),
                segments = buildLiveSegments(
                    output.toolOverlay.snapshot(),
                    output.currentAnswerBuf,
                    output.currentThoughtBuf,
                    output.currentThoughtSignature,
                    output.currentThoughtSignatureProvider,
                    output.thoughtTiming.liveDurationMs(),
                    output.generationErrorMessage,
                    output.generationErrorCode,
                    answerDeltas = output.currentAnswerDeltas,
                ),
                retryText = output.retryText,
                runId = runId,
                runSequence = modelRunSequence,
            )

            suspend fun publishStreamUpdate(forceCheckpoint: Boolean = false) {
                val snapshot = projectOutput(modelMessage())
                onStreamUpdate(snapshot)
                if (firstUiPublishPending) {
                    firstUiPublishPending = false
                    requestTrace?.mark("first_ui_publish")
                }
                checkpoints.persist(snapshot, force = forceCheckpoint)
            }

            suspend fun collectProviderRequest(
                messages: List<ChatMessage>,
                onFirstEvent: (() -> Unit)? = null,
            ): ProviderPassOutcome {
                val providerAnswerStart = output.totalText.length
                output.tokenUsageAccumulator.beginRequest()
val providerRequestIndex = providerRequestOrdinal
                val providerRequestTrace = if (providerRequestIndex == 0) {
                    requestTrace
                } else {
                    requestTrace?.child(
                        requestKind = "tool_continuation",
                        requestIdSuffix = "provider-$providerRequestIndex",
                    )
                }
                val proposedIdentity = RunEffectIdentity(
                    conversationId = conversationId,
                    ownerToken = ownerToken,
                    runId = runId,
                    pass = pass,
                    effectId = "provider-$pass-$providerRequestIndex",
                )
                try {
                    return providerPassEffects.execute(
                        request = ProviderPassExecutionRequest(
                            proposedIdentity = proposedIdentity,
                            provider = provider,
                            messages = messages,
                            config = effectiveConfig,
                            requestTrace = providerRequestTrace,
                        ),
                        callbacks = ProviderPassExecutionCallbacks(
                            requestEffect = callbacks.onProviderPassRequested,
                            returnConsumerFailure = { identity, result ->
                                callbacks.onProviderPassCompleted(identity, result)
                            },
                            onFirstEvent = onFirstEvent,
                            onEvent = { event ->
                                output.handleStreamEvent(
                                    event = event,
                                    providerAnswerStart = providerAnswerStart,
                                    provider = provider,
                                    context = context,
                                        uiUpdateGate = uiUpdateGate,
                                    publishStreamUpdate = ::publishStreamUpdate,
                                    publishRetrySnapshot = {
                                        onStreamUpdate(projectOutput(modelMessage()))
                                    },
                                )
                            },
                        ),
                    )
                } finally {
                    output.tokenUsageAccumulator.finishRequest()
                    output.totalTokenUsage = output.tokenUsageAccumulator.snapshot()
                    output.totalTokenCount = output.totalTokenUsage?.totalTokenCount ?: output.totalTokenCount
                }
            }

            suspend fun acceptProviderPass(outcome: ProviderPassOutcome) {
                val result = outcome.resultType()
                callbacks.onProviderPassCompleted(outcome.identity, result)
                    ?.takeIf { it.identity == outcome.identity && it.result == result }
                    ?: throw CancellationException(
                        "Provider pass ${outcome.identity.effectId} outcome is no longer current",
                    )
                when (outcome) {
                    is ProviderPassOutcome.CompletedText -> Unit
                    // The app never advertises tools, so a Provider that still reports tool
                    // calls has produced output this client cannot execute. The pass itself is
                    // well formed, so it is accepted as a completed text turn; the unauthorized
                    // calls are dropped instead of opening a tool round that owns nothing.
                    is ProviderPassOutcome.CompletedToolCalls -> Unit
                    is ProviderPassOutcome.Truncated,
                    is ProviderPassOutcome.Failed,
                    -> check(output.currentStatus == MessageStatus.ERROR) {
                        "A failed Provider pass must publish its error before closing"
                    }
                    is ProviderPassOutcome.Cancelled -> throw CancellationException(
                        "Provider pass ${outcome.identity.effectId} was cancelled",
                    )
                }
            }

            val apiPath = if (providerConfig.requestResolver != null) {
                currentPath
            } else {
                projectGenerationInputMessages(
                    messages = currentPath,
                    includeImages = providerConfig.includeImages,
                    userPrepend = config.userPrepend,
                    userPostpend = config.userPostpend,
                    assistantPrepend = config.assistantPrepend,
                    assistantPostpend = config.assistantPostpend,
                    initialUserPrompt = config.initialUserPrompt,
                )
            }
            requestTrace?.mark("provider_dispatch")
            acceptProviderPass(collectProviderRequest(apiPath) {
                requestTrace?.mark("first_semantic_event")
            })
            output.thoughtTiming.finishCurrent()
            output.currentStatus = statusAfterThoughtPhaseFinished(output.currentStatus)
            // Publish the final in-memory snapshot without waiting for another Room round trip.
            // The terminal transaction below persists this exact state after fencing the
            // checkpoint writer.
            if (generationJob?.isCancelled != true) {
                publishStreamUpdate()
            }

            if (!currentCoroutineContext().isActive) {
                output.currentStatus = MessageStatus.STOPPED
            }

            if (output.currentStatus != MessageStatus.ERROR) {
                // A queue-steered interruption is a SUCCESSFUL turn even with no answer text, and
                // so is a turn whose whole output is images.
                output.currentStatus = if (
                    output.totalText.isNotEmpty() ||
                    output.totalThoughts.isNotEmpty() ||
                    output.generatedImages.isNotEmpty()
                ) {
                    MessageStatus.SUCCESS
                } else MessageStatus.ERROR
            }
            output.generationErrorMessage = terminalGenerationErrorMessage(
                status = output.currentStatus,
                currentError = output.generationErrorMessage,
                fallbackError = context.getString(R.string.failed_to_generate),
            )
            if (generationJob?.isCancelled == true && output.currentStatus != MessageStatus.ERROR) {
                output.currentStatus = MessageStatus.STOPPED
            }
            } // else { // called buildApiPath when output.currentStatus == ERROR
        } catch (e: CancellationException) {
            // transcribe() owns its mutable segment list until it returns. If cancellation lands
            // mid-transcription, copy the latest durable/UI snapshot into the terminal accumulator
            // so the final upsert does not overwrite that checkpoint with empty content.
            adoptIncompleteTranscriptionSnapshot()
            output.currentStatus = MessageStatus.STOPPED
            throw e
        } catch (e: Exception) {
            adoptIncompleteTranscriptionSnapshot()
            val isCancelled = generationJob?.isCancelled == true
            output.currentStatus = if (isCancelled) MessageStatus.STOPPED else MessageStatus.ERROR
            if (!isCancelled) {
                output.generationErrorMessage =
                    "Error: ${e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName}"
            }
        } finally {
            // Fence the asynchronous checkpoint lane before any terminal transaction. Without
            // this join, an older SENDING snapshot could finish after SUCCESS/STOPPED and revive
            // the exact UI state the terminal write just closed.
            withContext(NonCancellable) {
                checkpoints.close()
            }
            // The mailbox, rather than a mutable token check in this finally block, chooses the
            // one terminal effect that may write Room. A concurrent Stop wins by entering
            // Stopping first; a natural completion wins by entering Finalizing first.
            withContext(NonCancellable) {
                try {
                    val conversationExists = conversations.getConversation(conversationId) != null
                    if (conversationExists) {
                        output.thoughtTiming.finishCurrent()
                        // A job that never delivered an image must not be persisted as still
                        // running: the row would show a spinner nothing can ever resolve.
                        output.toolOverlay.settleImagePlaceholders(
                            if (output.currentStatus == MessageStatus.ERROR) {
                                ToolExecutionStates.FAILED
                            } else {
                                ToolExecutionStates.STOPPED
                            }
                        )
                        // Bound the row's toolCallJson aggregate (#51) and the unbounded answer
                        // text column — together they can exceed the 2MB CursorWindow otherwise.
                        val generatedMessage = GenerationFinalSnapshot(
                            messageId = modelMessageId,
                            parentId = parentId,
                            text = output.totalText.toString(),
                            images = output.generatedImages.toList(),
                            thoughts = output.totalThoughts,
                            thoughtTitle = output.totalThoughtTitle,
                            tokenCount = output.totalTokenCount,
                            tokenUsage = output.totalTokenUsage,
                            status = output.currentStatus,
                            timestamp = startTime,
                            thoughtTimeMs = output.thoughtTiming.totalDurationMs,
                            modelName = modelName,
                            flushedSegments = output.toolOverlay.snapshot(),
                            answerBuffer = output.currentAnswerBuf.toString(),
                            thoughtBuffer = output.currentThoughtBuf.toString(),
                            thoughtSignature = output.currentThoughtSignature,
                            thoughtSignatureProvider = output.currentThoughtSignatureProvider,
                            thoughtDurationMs = output.thoughtTiming.currentDurationMs.takeIf { it > 0L },
                            errorMessage = output.generationErrorMessage,
                            errorCode = output.generationErrorCode,
                            runId = runId,
                            runSequence = modelRunSequence,
                            answerDeltas = output.currentAnswerDeltas.toList(),
                        ).toMessage()
                        val projected = projectOutput(generatedMessage)
                        val memoryParse = uk.jnna.chat.api.MemoryMarkup.extractAndStrip(projected.text)
                        terminalMemoryOps = memoryParse.ops
                        terminalMemoryDropped = memoryParse.dropped
                        // The assistant turn is stored without the protocol block: replaying it
                        // would teach the model to copy its own markup back into the next reply.
                        val memoryStripped = if (memoryParse.text == projected.text) {
                            projected
                        } else {
                            projected.copy(text = memoryParse.text)
                        }
                        // §10.1: same treatment for the image protocol — the row must not keep the
                        // block, or a replay would teach the model to write it again.
                        val imageParse = uk.jnna.chat.api.ImageMarkup.extractAndStrip(memoryStripped.text)
                        val finalMessage = if (imageParse.text == memoryStripped.text) {
                            memoryStripped
                        } else {
                            memoryStripped.copy(text = imageParse.text)
                        }
                        terminalOutputText = finalMessage.text
                        if (imageParse.ops.isNotEmpty()) terminalImageMarkupText = projected.text
                        // "Search is on" now means the request carried the switch. Whether the
                        // vendor actually searched is outside the client's control: Bailian in
                        // particular is documented as returning 200 with no source fields. Record
                        // it (no UI) so a silent no-op is diagnosable instead of invisible.
                        if (
                            uk.jnna.chat.api.hostedSearchReturnedNoSources(
                                searchEffective = terminalSearchEffective,
                                replyHasText = finalMessage.text.isNotBlank(),
                                citationCount = output.citationCount,
                            )
                        ) {
                            DebugLog.w(
                                "AgoraWebSearch",
                                "hosted search returned no sources provider=${config.providerName} " +
                                    "model=${config.modelId} flavor=$terminalSearchFlavor",
                            )
                        }
                        terminalConversationVisible = callbacks.isConversationVisible?.invoke()
                        val terminalDisposition = generationTerminalDisposition(
                            messageStatus = output.currentStatus,
                            hasPendingGuidance = callbacks.hasQueuedSends(),
                            conversationVisible = terminalConversationVisible,
                        )
                        val finalizationIdentity = RunEffectIdentity(
                            conversationId = conversationId,
                            ownerToken = ownerToken,
                            runId = runId,
                            pass = pass,
                            effectId = "finalize-$runId-$pass",
                        )
                        val outcome = runFinalizationExecutor.execute(
                            request = GenerationRunFinalizationRequest(
                                identity = finalizationIdentity,
                                message = finalMessage,
                                status = terminalDisposition.runStatus,
                                reason = terminalDisposition.endReason,
                                markConversationUnread = terminalDisposition.markConversationUnread,
                            ),
                            callbacks = callbacks.runFinalizationCallbacks(),
                        )
                        if (outcome is GenerationRunFinalizationOutcome.Settled) {
                            terminalPersisted = outcome.terminalPersisted
                            // Keep the exact final snapshot as the overlay even when Room failed.
                            // It remains non-authoritative, but gives a later explicit Stop the
                            // complete content to persist instead of an older SENDING checkpoint.
                            onStreamUpdate(finalMessage)
                            // §10.4 phase 1: only after the row is durable may image jobs exist, and
                            // never for a compaction row — a summary must not spend the user's key.
                            val imageMarkupText = terminalImageMarkupText
                            if (terminalPersisted && imageMarkupText != null &&
                                !modelMessageId.startsWith(Constants.COMPACT_MSG_PREFIX)
                            ) {
                                imageBridge?.onMessageSettled(
                                    conversationId,
                                    modelMessageId,
                                    imageMarkupText,
                                    // §10.4 / §10.5: a group member reply carries the turn's budget;
                                    // null is a 1:1 request, which may use the global default model.
                                    config.groupImageQuota,
                                )
                            }
                            if (!terminalPersisted) {
                                val failure =
                                    (outcome.durableResult as? RunFinalizationEffectCoordinator.Result.Failed)
                                        ?.lastFailure
                                val message =
                                    "Terminal generation effect failed after ${outcome.durableResult.attempts} attempts: " +
                                        "message=$modelMessageId run=$runId status=${output.currentStatus}"
                                if (failure != null) DebugLog.e("AgoraVM", message, failure)
                                else DebugLog.e("AgoraVM", message)
                            }
                        }
                    }
                } catch (e: Exception) {
                    DebugLog.e("AgoraVM", "Failed to execute terminal generation effect", e)
                    throw e
                }
            }
            // The terminal row (or its failure) now decides the fate of every generated path, so
            // this generation's ownership claim has done its job. Holding it longer would make the
            // files undeletable after the user removes the message.
            AttachmentFiles.releaseLivePaths(generatedImageOwner)
            completionEffects.execute(
                request = GenerationCompletionEffectsRequest(
                    terminalPersisted = terminalPersisted,
                    status = output.currentStatus,
                    text = terminalOutputText,
                    notificationText = if (output.currentStatus == MessageStatus.ERROR) {
                        output.generationErrorMessage.orEmpty()
                    } else {
                        terminalOutputText
                    },
                    conversationId = conversationId,
                    modelMessageId = modelMessageId,
                    foregroundLeaseAcquired = foregroundLeaseAcquired,
                    isContextCompact = modelMessageId.startsWith(Constants.COMPACT_MSG_PREFIX),
                    conversationVisible = terminalConversationVisible,
                    memoryOps = terminalMemoryOps,
                    memoryRefs = config.memoryInjection?.refToRowId.orEmpty(),
                    memoryGlobalRefs = config.memoryInjection?.gRefToRowId.orEmpty(),
                    memoryDropped = terminalMemoryDropped,
                    memorySource = config.senderMemberId,
                ),
                callbacks = callbacks.completionEffectsCallbacks(),
            )
        }
        GenerationExecutionResult()
    }
}
