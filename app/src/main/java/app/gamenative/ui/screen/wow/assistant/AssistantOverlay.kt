package app.gamenative.ui.screen.wow.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.ui.component.NoExtractOutlinedTextField
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import com.winlator.xenvironment.components.MicrophoneComponent
import com.winlator.xserver.XServer
import com.winlator.winhandler.WinHandler
import java.io.File
import java.util.UUID
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AssistantOverlay(xServer: XServer?, winHandler: WinHandler?) {
    val context = LocalContext.current
    val settings = remember { AssistantSettings(context) }
    if (!BuildConfig.ASSISTANT_ENABLED || !settings.enabled) return
    val inWorld = rememberAssistantWorldState(xServer)
    if (!inWorld) return
    val lifecycle = LocalLifecycleOwner.current
    val client = remember { AssistantClient(context) }
    val scope = rememberCoroutineScope()
    val handler = remember { Handler(Looper.getMainLooper()) }
    var session by remember { mutableStateOf(client.savedSession()) }
    var status by remember { mutableStateOf("") }
    var balance by remember { mutableStateOf<Long?>(null) }
    var recording by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var deliveryPending by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(false) }
    var textEntryOpen by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf<AssistantAction.Answer?>(null) }
    var showSources by remember { mutableStateOf(false) }
    var retryAudio by remember { mutableStateOf<File?>(null) }
    var retryText by remember { mutableStateOf<String?>(null) }
    var retryRequestId by remember { mutableStateOf<String?>(null) }
    var retryContinuation by remember { mutableStateOf<AssistantContinuationRetry?>(null) }
    var retryDuration by remember { mutableStateOf(0.0) }
    var followUpContext by remember { mutableStateOf<String?>(null) }
    val actionMemory = remember { AssistantActionMemory() }
    var captureStartedAt by remember { mutableStateOf(0L) }
    var canRetry by remember { mutableStateOf(false) }
    var panelSources by remember { mutableStateOf(emptyList<AssistantSource>()) }
    var hideVoiceResultPanel by remember { mutableStateOf(false) }
    var activeFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<AssistantWavRecorder?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var streamingAudio by remember { mutableStateOf<AssistantStreamingAudio?>(null) }
    var playbackFile by remember { mutableStateOf<File?>(null) }
    var speaking by remember { mutableStateOf(false) }
    var voiceMonitorJob by remember { mutableStateOf<Job?>(null) }
    var voiceDetected by remember { mutableStateOf(false) }
    var lastVoiceAt by remember { mutableStateOf(0L) }
    var permissionGrantedPending by remember { mutableStateOf(false) }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var deliveryTimeoutJob by remember { mutableStateOf<Job?>(null) }
    val generation = remember { AtomicInteger() }
    var lifecycleResumed by remember { mutableStateOf(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var robotPosition by remember { mutableStateOf<Offset?>(null) }
    var panelHeight by remember { mutableStateOf(100.dp) }
    var dragged by remember { mutableStateOf(false) }
    var downX by remember { mutableStateOf(0f) }
    var downY by remember { mutableStateOf(0f) }
    var lastX by remember { mutableStateOf(0f) }
    var lastY by remember { mutableStateOf(0f) }
    var finishCaptureAction: (() -> Unit)? = null
    fun gameMic() = PluviaApp.xEnvironment?.getComponent(MicrophoneComponent::class.java)

    fun continueToolTurn(
        parentRequestId: String,
        continuation: AssistantContinuation,
        responseMode: AssistantResponseMode,
        outcome: AssistantActionOutcome,
        bridgeStatus: String,
        callGeneration: Int,
        trace: AssistantTrace,
    ) {
        processing = true
        deliveryPending = true
        scope.launch {
            var streamBalance: Long? = null
            val streamAudioFailed = AtomicBoolean(false)
            val responseAudioSink = if (responseMode == AssistantResponseMode.VOICE) {
                lateinit var created: AssistantStreamingAudio
                created = AssistantStreamingAudio(
                    onStarted = { handler.post {
                        trace.event("audio_playback", "started")
                        if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) speaking = true
                    } },
                    onCompleted = { handler.post {
                        trace.event("audio_playback", "completed")
                        if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) {
                            speaking = false
                            status = "Respuesta reproducida${streamBalance?.let { ". Saldo: $it" }.orEmpty()}"
                            streamingAudio = null
                        }
                    } },
                    onError = {
                        trace.event("audio_playback", "error")
                        streamAudioFailed.set(true)
                        handler.post {
                            if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) {
                                speaking = false
                                status = "No se pudo reproducir la respuesta."
                            }
                        }
                    },
                )
                streamingAudio = created
                created
            } else null
            try {
                trace.event("tool_continuation", "started", JSONObject().put("outcome", outcome.value).put("bridgeStatus", bridgeStatus))
                val finalReply = client.continueAction(parentRequestId, continuation, responseMode, outcome, bridgeStatus) { pcm ->
                    if (callGeneration == generation.get()) responseAudioSink?.offer(pcm)
                }
                if (callGeneration != generation.get() || !lifecycleResumed) return@launch
                streamBalance = finalReply.balance
                if (!finalReply.audioStreamed) {
                    responseAudioSink?.close()
                    if (streamingAudio === responseAudioSink) streamingAudio = null
                }
                val finalAnswer = finalReply.result as? AssistantAction.Answer ?: error("La continuación no devolvió una respuesta final.")
                balance = finalReply.balance
                val toolMemoryContext = actionMemory.context
                actionMemory.rememberOrdinary(finalAnswer)
                followUpContext = listOfNotNull(toolMemoryContext, actionMemory.context).distinct().joinToString("; ")
                val audioUnavailable = responseMode == AssistantResponseMode.VOICE && !finalReply.audioStreamed && finalAnswer.audio == null
                answer = finalAnswer.takeIf { responseMode == AssistantResponseMode.TEXT || audioUnavailable }
                panelSources = finalAnswer.sources
                showSources = false
                trace.event("tool_continuation", "succeeded", JSONObject().put("type", "answer"))
                if (audioUnavailable) {
                    panelOpen = true
                    hideVoiceResultPanel = false
                    status = "Respuesta lista; el audio ya no está disponible."
                } else if (responseMode == AssistantResponseMode.VOICE) {
                    if (finalReply.audioStreamed) {
                        if (streamAudioFailed.get()) error("No se pudo reproducir la respuesta.")
                        val audioSink = responseAudioSink ?: error("No se pudo preparar la reproducción.")
                        audioSink.finish()
                        trace.event("audio_playback", "stream_queued")
                    } else {
                        val audio = finalAnswer.audio ?: error("La respuesta final no incluye audio.")
                        val audioFile = File(context.cacheDir, "assistant-response-$parentRequestId")
                        audioFile.writeBytes(android.util.Base64.decode(audio.base64, android.util.Base64.DEFAULT))
                        val oldPlayer = player
                        player = null
                        streamingAudio?.close()
                        streamingAudio = null
                        speaking = false
                        runCatching { oldPlayer?.stop() }
                        runCatching { oldPlayer?.release() }
                        playbackFile?.delete()
                        playbackFile = null
                        val audioPlayer = MediaPlayer()
                        player = audioPlayer
                        playbackFile = audioFile
                        audioPlayer.setDataSource(audioFile.absolutePath)
                        audioPlayer.setOnCompletionListener {
                            if (player === audioPlayer) {
                                trace.event("audio_playback", "completed")
                                player = null
                                speaking = false
                                playbackFile = null
                                runCatching { audioPlayer.release() }
                                audioFile.delete()
                                status = "Respuesta reproducida. Saldo: ${finalReply.balance}"
                            }
                        }
                        audioPlayer.prepare()
                        audioPlayer.start()
                        speaking = true
                    }
                    panelOpen = false
                    status = "Reproduciendo respuesta…"
                } else {
                    panelOpen = true
                    status = "Respuesta lista. Saldo: ${finalReply.balance}"
                }
                settings.markHandled(parentRequestId)
                canRetry = false
                retryAudio?.delete()
                retryAudio = null
                retryText = null
                retryRequestId = null
                retryContinuation = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                responseAudioSink?.close()
                if (streamingAudio === responseAudioSink) streamingAudio = null
                trace.event("tool_continuation", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()))
                if (callGeneration == generation.get() && lifecycleResumed) {
                    status = assistantRequestErrorMessage(error)
                    canRetry = true
                }
            } finally {
                if (callGeneration == generation.get()) {
                    processing = false
                    deliveryPending = false
                }
            }
        }
    }

    fun stopPlayback() {
        val current = player
        player = null
        streamingAudio?.close()
        streamingAudio = null
        speaking = false
        runCatching { current?.stop() }
        runCatching { current?.release() }
        playbackFile?.delete()
        playbackFile = null
    }

    fun stopCapture(keepFile: Boolean) {
        voiceMonitorJob?.cancel()
        voiceMonitorJob = null
        voiceDetected = false
        val current = recorder
        if (current != null) {
            val file = activeFile
            current.requestStop()
            Thread {
                current.stopAndWait()
                if (!keepFile) file?.delete()
                handler.post {
                    if (recorder === current) recorder = null
                    gameMic()?.resumeAfterAssistant()
                }
            }.start()
        } else {
            gameMic()?.resumeAfterAssistant()
        }
        recording = false
        if (!keepFile && current == null) {
            activeFile?.delete()
            activeFile = null
        }
        if (!keepFile) activeFile = null
    }

    fun startCapture() {
        if (recording || recorder != null || processing || deliveryPending) return
        textEntryOpen = false
        hideVoiceResultPanel = false
        if (!settings.enabled) {
            status = "Asistente desactivado. Ve a Launcher > Asistente IA."
            return
        }
        if (session == null) {
            status = "Inicia sesión en Launcher > Asistente IA."
            return
        }
        if (balance == 0L) {
            status = "Sin saldo. Ve a Launcher > Asistente IA para recargar."
            return
        }
        if (!lifecycleResumed) return
        stopPlayback()
        answer = null
        panelSources = emptyList()
        showSources = false
        canRetry = false
        val path = File(context.cacheDir, "assistant-${UUID.randomUUID()}.wav")
        var createdRecorder: AssistantWavRecorder? = null
        try {
            gameMic()?.suspendForAssistant()
            val audioRecorder = AssistantWavRecorder(path).also { createdRecorder = it }
            recorder = audioRecorder
            activeFile = path
            captureStartedAt = SystemClock.elapsedRealtime()
            voiceDetected = false
            lastVoiceAt = 0L
            recording = true
            status = "Escuchando…"
            voiceMonitorJob?.cancel()
            voiceMonitorJob = scope.launch {
                var loudSamples = 0
                while (recording && lifecycleResumed) {
                    delay(100)
                    val amplitude = runCatching { recorder?.maxAmplitude() ?: 0 }.getOrDefault(0)
                    val now = SystemClock.elapsedRealtime()
                    if (amplitude >= 1_200) {
                        loudSamples++
                        if (voiceDetected || loudSamples >= 2) {
                            voiceDetected = true
                            lastVoiceAt = now
                        }
                    } else if (voiceDetected && now - lastVoiceAt >= 1_300L) {
                        voiceMonitorJob = null
                        finishCaptureAction?.invoke()
                        break
                    } else {
                        loudSamples = 0
                    }
                }
            }
        } catch (error: Exception) {
            val failedRecorder = createdRecorder
            if (failedRecorder != null) {
                failedRecorder.requestStop()
                Thread {
                    failedRecorder.stopAndWait()
                    path.delete()
                    handler.post {
                        if (recorder === failedRecorder) recorder = null
                        gameMic()?.resumeAfterAssistant()
                    }
                }.start()
            } else {
                path.delete()
                gameMic()?.resumeAfterAssistant()
            }
            activeFile = null
            recording = false
            status = error.message ?: "No se pudo iniciar la grabación."
        }
    }

    fun processRequest(
        requestId: String,
        responseMode: AssistantResponseMode,
        file: File?,
        text: String?,
        duration: Double,
    ) {
        if (processing || deliveryPending) return
        if (!settings.enabled || !lifecycleResumed || session == null) return
        if (file == null) {
            retryAudio?.delete()
            retryAudio = null
            retryText = text
        } else {
            retryAudio = file
            retryText = null
        }
        retryRequestId = requestId
        retryDuration = duration
        val trace = AssistantTrace(context.applicationContext, requestId)
        AssistantLogCollector.observeAttempt(requestId)
        trace.event("attempt", "started", JSONObject().put("attemptId", trace.attemptId).apply {
            if (file != null) put("durationSeconds", duration)
        })
        canRetry = false
        processing = true
        hideVoiceResultPanel = false
        status = "Procesando…"
        actionMemory.beginTurn()
        val callGeneration = generation.get()
        val isCurrentGame = {
            callGeneration == generation.get() &&
                lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                settings.enabled && client.savedSession() != null &&
                xServer != null && winHandler != null &&
                WinHandler.getActiveInstance() === winHandler &&
                PluviaApp.xServerView?.getxServer() === xServer && xServer.winHandler === winHandler
        }
        requestJob = scope.launch {
            var waitingForDelivery = false
            var awaitingBackendResponse = false
            try {
                if (!isCurrentGame()) {
                    trace.event("attempt", "ignored_stale_session")
                    return@launch
                }
                if (settings.isHandled(requestId)) {
                    trace.event("attempt", "ignored_already_handled")
                    status = "Esta solicitud ya se había gestionado."
                    return@launch
                }
                val visualContext = AssistantVisualContext.read()
                if (!isCurrentGame()) return@launch
                val characterContext = visualContext.snapshot?.put("source", "visual")
                trace.event("character_context", if (characterContext == null) "absent" else "obtained",
                    JSONObject().put("source", "visual").put("readMs", visualContext.elapsedMs))
                var streamBalance: Long? = null
                val streamAudioFailed = AtomicBoolean(false)
                val requestAudioSink = if (responseMode == AssistantResponseMode.VOICE) {
                    lateinit var created: AssistantStreamingAudio
                    created = AssistantStreamingAudio(
                        onStarted = { handler.post {
                            trace.event("audio_playback", "started")
                            if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) speaking = true
                        } },
                        onCompleted = { handler.post {
                            trace.event("audio_playback", "completed")
                            if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) {
                                speaking = false
                                status = "Respuesta reproducida${streamBalance?.let { ". Saldo: $it" }.orEmpty()}"
                                streamingAudio = null
                            }
                        } },
                        onError = {
                            trace.event("audio_playback", "error")
                            streamAudioFailed.set(true)
                            handler.post {
                                if (streamingAudio === created && callGeneration == generation.get() && lifecycleResumed) {
                                    speaking = false
                                    status = "No se pudo reproducir la respuesta."
                                }
                            }
                        },
                    )
                    streamingAudio = created
                    created
                } else null
                trace.event("backend_request", "started", JSONObject().put("responseMode", responseMode.value))
                awaitingBackendResponse = true
                val reply = if (text != null) {
                    client.requestText(text, requestId, followUpContext, characterContext)
                } else {
                    client.request(
                        file!!, "audio/wav", duration, requestId, responseMode, followUpContext,
                        characterContext = characterContext,
                    ) { pcm ->
                        if (callGeneration == generation.get()) requestAudioSink?.offer(pcm)
                    }
                }
                awaitingBackendResponse = false
                trace.event("backend_request", "succeeded")
                if (!reply.audioStreamed) {
                    requestAudioSink?.close()
                    if (streamingAudio === requestAudioSink) streamingAudio = null
                }
                if (!isCurrentGame()) {
                    stopPlayback()
                    return@launch
                }
                if (reply.requestId != requestId) error("Respuesta del asistente no coincide con la solicitud.")
                if (settings.isHandled(reply.requestId)) {
                    trace.event("response", "ignored_already_handled")
                    stopPlayback()
                    status = "Esta solicitud ya se había gestionado."
                    retryAudio?.takeIf { it != file }?.delete()
                    file?.delete()
                    retryAudio = null
                    retryText = null
                    retryRequestId = null
                    return@launch
                }
                balance = reply.balance
                streamBalance = reply.balance
                val result = reply.result
                trace.event("response", "generated", JSONObject().put("type", when (result) {
                    is AssistantAction.SendChat -> "send_chat"
                    is AssistantAction.GameCommand -> "game_command"
                    is AssistantAction.AddWaypoint -> "add_waypoint"
                    is AssistantAction.Answer -> "answer"
                }))
                val localGuidance = when {
                    result is AssistantAction.SendChat && result.channel.equals("whisper", ignoreCase = true) ->
                        "Solo puedo responder a susurros, no iniciar nuevos."
                    result is AssistantAction.SendChat && result.channel.equals("reply", ignoreCase = true) &&
                        !result.recipient.isNullOrBlank() ->
                        "Solo puedo responder al último susurro recibido, no iniciar nuevos."
                    result is AssistantAction.GameCommand && result.command in setOf("duel", "invite") && result.argument != null ->
                        if (result.command == "duel") "Marca primero al jugador al que quieres retar."
                        else "Marca primero al jugador al que quieres invitar."
                    else -> null
                }
                if (localGuidance != null) {
                    status = if (settings.markHandled(reply.requestId)) localGuidance
                    else "Esta solicitud ya se había gestionado."
                    retryAudio?.takeIf { it != file }?.delete()
                    file?.delete()
                    retryAudio = null
                    retryText = null
                    retryRequestId = null
                    return@launch
                }
                if (result is AssistantAction.SendChat && AssistantGameInput.chatCommand(result) == null) {
                    error("No se pudo preparar el mensaje para el chat.")
                }
                if (result is AssistantAction.GameCommand && AssistantGameInput.gameCommand(result) == null) {
                    error("No se pudo preparar el comando del juego.")
                }
                if ((result is AssistantAction.SendChat || result is AssistantAction.AddWaypoint || result is AssistantAction.GameCommand) &&
                    xServer == null) error("La partida ya no está disponible.")
                if (result is AssistantAction.AddWaypoint &&
                    (result.mapId <= 0 || !result.x.isFinite() || result.x !in 0.0..100.0 ||
                        !result.y.isFinite() || result.y !in 0.0..100.0 || result.name.isBlank() ||
                        result.name.contains('\n') || result.name.contains('\r'))) {
                    error("Coordenadas de TomTom no válidas.")
                }
                when (result) {
                    is AssistantAction.SendChat, is AssistantAction.AddWaypoint, is AssistantAction.GameCommand -> {
                        val server = xServer!!
                        val memoryTurn = actionMemory.beginAction()
                        val actionUserId = client.savedSession()?.user?.id ?: error("Sesión no disponible.")
                        settings.saveActionContinuation(actionUserId, reply.requestId, reply.continuation)
                        val savedReceipt = settings.actionReceipt(actionUserId, reply.requestId)
                        if (savedReceipt?.dispatched == true) {
                            val savedOutcome = savedReceipt.outcome ?: AssistantActionOutcome.UNCONFIRMED
                            val savedStatus = savedReceipt.bridgeStatus ?: "unconfirmed"
                            val continuation = savedReceipt.continuation ?: reply.continuation
                            if (continuation != null) {
                                followUpContext = actionMemory.completeAction(memoryTurn, result, savedOutcome, savedStatus) ?: followUpContext
                                retryContinuation = AssistantContinuationRetry(reply.requestId, continuation, responseMode, savedOutcome, savedStatus)
                                continueToolTurn(reply.requestId, continuation, responseMode, savedOutcome, savedStatus, callGeneration, trace)
                                waitingForDelivery = true
                                return@launch
                            }
                            status = "Esta acción ya se había despachado y no puede repetirse."
                            canRetry = false
                            return@launch
                        }
                        if (!settings.claimActionDispatch(actionUserId, reply.requestId)) {
                            status = "Esta acción ya se había despachado y no puede repetirse."
                            canRetry = false
                            return@launch
                        }
                        val successStatus = when (result) {
                            is AssistantAction.SendChat -> "Mensaje enviado. Saldo: ${reply.balance}"
                            is AssistantAction.AddWaypoint -> {
                                panelSources = result.sources
                                "TomTom confirmó el punto. Saldo: ${reply.balance}"
                            }
                            is AssistantAction.GameCommand -> "Comando enviado al juego. Saldo: ${reply.balance}"
                            is AssistantAction.Answer -> error("Acción inesperada.")
                        }
                        var deliveryFailureStatus = "no_ack"
                        val callbackConsumed = AtomicBoolean(false)
                        val onDelivered: (Boolean, String) -> Unit = { delivered, bridgeStatus ->
                            if (callbackConsumed.compareAndSet(false, true)) {
                            val deliveryStatus = if (!delivered) "not_confirmed" else when (result) {
                                is AssistantAction.SendChat, is AssistantAction.AddWaypoint -> "confirmed"
                                is AssistantAction.GameCommand -> "dispatched"
                                is AssistantAction.Answer -> "not_applicable"
                            }
                            trace.event("delivery_callback", deliveryStatus, JSONObject().put("status", bridgeStatus))
                            if (!delivered) deliveryFailureStatus = bridgeStatus
                            val outcome = assistantDeliveryOutcome(delivered, bridgeStatus)
                            val saved = settings.completeActionDispatch(actionUserId, reply.requestId, outcome, bridgeStatus)
                            if (callGeneration == generation.get() && deliveryPending) {
                                deliveryTimeoutJob?.cancel()
                                deliveryTimeoutJob = null
                                if (!isCurrentGame()) {
                                    followUpContext = actionMemory.completeAction(
                                        memoryTurn, result, AssistantActionOutcome.FAILED, "game_unavailable",
                                    ) ?: followUpContext
                                    deliveryPending = false
                                    processing = false
                                    canRetry = false
                                    status = "La partida ya no está disponible."
                                } else if (delivered) {
                                    followUpContext = actionMemory.completeAction(
                                        memoryTurn, result, AssistantActionOutcome.CONFIRMED, bridgeStatus,
                                    ) ?: followUpContext
                                    deliveryPending = false
                                    processing = false
                                    canRetry = false
                                    status = if (reply.continuation != null) successStatus else if (settings.markHandled(reply.requestId)) successStatus
                                    else "Esta solicitud ya se había gestionado."
                                    if (saved && reply.continuation != null) {
                                        retryContinuation = AssistantContinuationRetry(reply.requestId, reply.continuation, responseMode, outcome, bridgeStatus)
                                        continueToolTurn(reply.requestId, reply.continuation, responseMode, outcome, bridgeStatus, callGeneration, trace)
                                        waitingForDelivery = true
                                    }
                                    if (reply.continuation == null) {
                                        retryAudio?.takeIf { it != file }?.delete()
                                        file?.delete()
                                        retryAudio = null
                                        retryText = null
                                        retryRequestId = null
                                    }
                                } else {
                                    followUpContext = actionMemory.completeAction(
                                        memoryTurn, result, outcome, deliveryFailureStatus,
                                    ) ?: followUpContext
                                    deliveryPending = false
                                    processing = false
                                    canRetry = true
                                    status = if (result is AssistantAction.AddWaypoint) when (deliveryFailureStatus) {
                                        "tomtom_missing" -> "TomTom no está instalado o activo. Instálalo desde Addons y reintenta."
                                        "invalid_waypoint" -> "TomTom no pudo validar el punto. Puedes reintentar."
                                        "api_error" -> "La API de TomTom devolvió un error. Puedes reintentar."
                                        else -> "No se recibió confirmación del puente TomTom. Puedes reintentar."
                                    } else when (deliveryFailureStatus) {
                                        "invalid_chat" -> "El mensaje supera el límite de envío del chat o contiene saltos de línea; no se envió."
                                        "chat_timeout", "chat_uncertain" -> "No se confirmó el envío. Reintentar no volverá a enviar el mensaje."
                                        "chat_error" -> "El juego no pudo enviar el mensaje. Puedes reintentar."
                                        "command_error" -> "El juego no pudo despachar el comando. Puedes reintentar."
                                        "command_uncertain" -> "No se confirmó el comando. Reintentar no volverá a ejecutarlo."
                                        "dispatch_error" -> "El puente no pudo despachar la acción. Puedes reintentar."
                                        "duplicate_mismatch" -> "La solicitud ya existe con otro contenido."
                                        else -> "No se recibió confirmación del puente del juego. Comprueba que el addon esté activo y reintenta."
                                    }
                                    canRetry = reply.continuation != null
                                    if (saved && reply.continuation != null) {
                                        retryContinuation = AssistantContinuationRetry(reply.requestId, reply.continuation, responseMode, outcome, bridgeStatus)
                                        continueToolTurn(reply.requestId, reply.continuation, responseMode, outcome, bridgeStatus, callGeneration, trace)
                                        waitingForDelivery = true
                                    }
                                }
                            }
                            }
                        }
                        deliveryPending = true
                        waitingForDelivery = true
                        when (result) {
                            is AssistantAction.SendChat -> AssistantGameInput.send(
                                server, result, reply.requestId, trace, isCurrentGame, onDelivered,
                            )
                            is AssistantAction.AddWaypoint -> AssistantGameInput.addWaypoint(
                                server, result, reply.requestId, trace, isCurrentGame, onDelivered,
                                onStatus = { deliveryFailureStatus = it },
                            )
                            is AssistantAction.GameCommand -> AssistantGameInput.executeCommand(
                                server, result, reply.requestId, trace, isCurrentGame, onDelivered,
                            )
                            else -> Unit
                        }
                        deliveryTimeoutJob?.cancel()
                        deliveryTimeoutJob = scope.launch {
                            delay(10_000)
                            if (callGeneration == generation.get() && deliveryPending) {
                                trace.event("ui_delivery_timeout", "timeout", JSONObject().put("timeoutMs", 10000))
                                deliveryPending = false
                                processing = false
                                canRetry = reply.continuation != null
                                followUpContext = actionMemory.completeAction(
                                    memoryTurn, result, AssistantActionOutcome.UNCONFIRMED, "timeout",
                                ) ?: followUpContext
                                val saved = settings.completeActionDispatch(actionUserId, reply.requestId, AssistantActionOutcome.UNCONFIRMED, "timeout")
                                status = if (reply.continuation != null) {
                                    "La acción agotó el tiempo de espera sin confirmación. Puedes reintentar la respuesta sin volver a ejecutar la acción."
                                } else {
                                    "La acción agotó el tiempo de espera sin confirmación y no se volverá a ejecutar."
                                }
                                if (saved && reply.continuation != null) {
                                    callbackConsumed.set(true)
                                    retryContinuation = AssistantContinuationRetry(reply.requestId, reply.continuation, responseMode, AssistantActionOutcome.UNCONFIRMED, "timeout")
                                    continueToolTurn(reply.requestId, reply.continuation, responseMode, AssistantActionOutcome.UNCONFIRMED, "timeout", callGeneration, trace)
                                }
                            }
                        }
                    }
                    is AssistantAction.Answer -> {
                        if (!isCurrentGame()) return@launch
                        actionMemory.rememberOrdinary(result)
                        followUpContext = actionMemory.context
                        val audioUnavailable = responseMode == AssistantResponseMode.VOICE && !reply.audioStreamed && result.audio == null
                        answer = result.takeIf { responseMode == AssistantResponseMode.TEXT || audioUnavailable }
                        panelSources = result.sources
                        showSources = false
                        if (audioUnavailable) {
                            trace.event("response", "ready_text_audio_expired")
                            hideVoiceResultPanel = false
                            panelOpen = true
                            status = "Respuesta lista; el audio ya no está disponible. Saldo: ${reply.balance}"
                        } else if (responseMode == AssistantResponseMode.VOICE) {
                            if (reply.audioStreamed) {
                                if (streamAudioFailed.get()) error("No se pudo reproducir la respuesta.")
                                val audioSink = streamingAudio ?: error("No se pudo preparar la reproducción.")
                                audioSink.finish()
                                trace.event("audio_playback", "stream_queued")
                                if (!isCurrentGame()) {
                                    stopPlayback()
                                    return@launch
                                }
                                hideVoiceResultPanel = false
                                panelOpen = false
                                status = "Reproduciendo respuesta…"
                            } else {
                                val audio = result.audio ?: error("La respuesta no incluye audio.")
                                val audioFile = File(context.cacheDir, "assistant-response-$requestId")
                                audioFile.writeBytes(android.util.Base64.decode(audio.base64, android.util.Base64.DEFAULT))
                                stopPlayback()
                                val audioPlayer = MediaPlayer()
                                player = audioPlayer
                                playbackFile = audioFile
                                audioPlayer.setDataSource(audioFile.absolutePath)
                                audioPlayer.setOnCompletionListener {
                                    if (player === audioPlayer) {
                                        trace.event("audio_playback", "completed")
                                        player = null
                                        speaking = false
                                        playbackFile = null
                                        runCatching { audioPlayer.release() }
                                        audioFile.delete()
                                        if (callGeneration == generation.get() && lifecycleResumed) {
                                            status = "Respuesta reproducida. Saldo: ${reply.balance}"
                                        }
                                    }
                                }
                                audioPlayer.setOnErrorListener { _, _, _ ->
                                    if (player === audioPlayer) {
                                        trace.event("audio_playback", "error")
                                        player = null
                                        speaking = false
                                        playbackFile = null
                                        runCatching { audioPlayer.release() }
                                        audioFile.delete()
                                        if (callGeneration == generation.get() && lifecycleResumed) status = "No se pudo reproducir la respuesta."
                                    }
                                    true
                                }
                                audioPlayer.prepare()
                                if (!isCurrentGame()) {
                                    stopPlayback()
                                    return@launch
                                }
                                audioPlayer.start()
                                trace.event("audio_playback", "started")
                                speaking = true
                                hideVoiceResultPanel = false
                                panelOpen = false
                                status = "Reproduciendo respuesta…"
                            }
                        } else {
                            trace.event("response", "ready_text")
                            panelOpen = true
                            status = "Respuesta lista. Saldo: ${reply.balance}"
                        }
                        if (settings.markHandled(reply.requestId)) {
                            retryAudio?.takeIf { it != file }?.delete()
                            file?.delete()
                            retryAudio = null
                            retryText = null
                            retryRequestId = null
                        } else {
                            status = "Esta solicitud ya se había gestionado."
                        }
                    }
                }
            } catch (error: CancellationException) {
                trace.event(if (awaitingBackendResponse) "backend_request" else "attempt", "cancelled")
                if (callGeneration == generation.get()) stopPlayback()
                throw error
            } catch (error: Exception) {
                trace.event(if (awaitingBackendResponse) "backend_request" else "attempt", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                if (callGeneration == generation.get() && lifecycleResumed) {
                    stopPlayback()
                    deliveryPending = false
                    waitingForDelivery = false
                    status = assistantRequestErrorMessage(error)
                    canRetry = true
                }
            } finally {
                if (callGeneration == generation.get() && !waitingForDelivery) processing = false
            }
        }
    }

    fun processAudio(file: File, requestId: String, duration: Double) {
        processRequest(requestId, settings.responseMode, file, null, duration)
    }

    fun submitText() {
        if (processing || deliveryPending || recording) return
        if (textInput.isBlank()) {
            status = "Escribe un mensaje para el asistente."
            return
        }
        if (!settings.enabled) {
            status = "Asistente desactivado. Ve a Launcher > Asistente IA."
            return
        }
        if (session == null) {
            status = "Inicia sesión en Launcher > Asistente IA."
            return
        }
        if (balance == 0L) {
            status = "Sin saldo. Ve a Launcher > Asistente IA para recargar."
            return
        }
        if (!lifecycleResumed) return
        val submittedText = textInput
        textInput = ""
        stopPlayback()
        processRequest(UUID.randomUUID().toString(), AssistantResponseMode.TEXT, null, submittedText, 0.0)
    }

    fun finishCapture() {
        if (!recording) return
        voiceMonitorJob?.cancel()
        voiceMonitorJob = null
        val detectedSpeech = voiceDetected
        voiceDetected = false
        val elapsed = (SystemClock.elapsedRealtime() - captureStartedAt) / 1000.0
        val file = activeFile
        val started = recorder
        recording = false
        scope.launch {
            val stopFailure = try {
                withContext(NonCancellable + Dispatchers.IO) { started?.stopAndWait() }
            } catch (error: Exception) {
                error
            }
            if (recorder === started) recorder = null
            gameMic()?.resumeAfterAssistant()
            if (stopFailure != null) {
                file?.delete()
                activeFile = null
                status = "No se pudo finalizar la grabación."
                return@launch
            }
            if (!lifecycleResumed) {
                file?.delete()
                activeFile = null
                return@launch
            }
            if (!detectedSpeech) {
                file?.delete()
                activeFile = null
                status = "No se detectó voz. Toca el asistente para intentarlo de nuevo."
                return@launch
            }
            if (file == null || !file.exists() || file.length() <= 44L) {
                activeFile = null
                status = "No se capturó audio."
                return@launch
            }
            processAudio(file, UUID.randomUUID().toString(), elapsed.coerceAtLeast(1.0))
        }
    }
    finishCaptureAction = { finishCapture() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) permissionGrantedPending = true
        else status = "Permite el micrófono para usar el asistente."
    }
    LaunchedEffect(lifecycleResumed, permissionGrantedPending) {
        if (lifecycleResumed && permissionGrantedPending) {
            permissionGrantedPending = false
            startCapture()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                lifecycleResumed = false
                generation.incrementAndGet()
                requestJob?.cancel()
                requestJob = null
                deliveryTimeoutJob?.cancel()
                deliveryTimeoutJob = null
                processing = false
                deliveryPending = false
                stopCapture(keepFile = false)
                stopPlayback()
                status = ""
            } else if (event == Lifecycle.Event.ON_RESUME) {
                lifecycleResumed = true
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            lifecycleResumed = false
            generation.incrementAndGet()
            permissionGrantedPending = false
            requestJob?.cancel()
            requestJob = null
            deliveryTimeoutJob?.cancel()
            deliveryTimeoutJob = null
            stopCapture(keepFile = false)
            stopPlayback()
            retryAudio?.delete()
        }
    }

    val retryRequest: () -> Unit = {
        val file = retryAudio
        val id = retryRequestId
        val text = retryText
        val continuation = retryContinuation
        if (continuation != null && id == continuation.parentRequestId) {
            canRetry = false
            continueToolTurn(
                continuation.parentRequestId,
                continuation.continuation,
                continuation.responseMode,
                continuation.outcome,
                continuation.bridgeStatus,
                generation.get(),
                AssistantTrace(context.applicationContext, continuation.parentRequestId),
            )
        } else if (id != null && text != null) {
            processRequest(id, AssistantResponseMode.TEXT, null, text, 0.0)
        } else if (file != null && id != null) {
            processAudio(file, id, retryDuration)
        }
    }
    val closePanel: () -> Unit = {
        generation.incrementAndGet()
        requestJob?.cancel()
        requestJob = null
        deliveryTimeoutJob?.cancel()
        deliveryTimeoutJob = null
        processing = false
        deliveryPending = false
        if (recording) {
            stopCapture(keepFile = false)
            status = ""
        }
        stopPlayback()
        panelOpen = false
        textEntryOpen = false
        answer = null
        showSources = false
        canRetry = false
        status = ""
        panelSources = emptyList()
    }

    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val robotSize = 40.dp
        val initialPosition = with(density) {
            Offset((maxWidth - robotSize - 12.dp).toPx(), (maxHeight - robotSize - 12.dp).toPx())
        }
        val maxRobotX = with(density) { (maxWidth - robotSize - 8.dp).toPx().coerceAtLeast(0f) }
        val maxRobotY = with(density) { (maxHeight - robotSize - 8.dp).toPx().coerceAtLeast(0f) }
        val storedPosition = robotPosition ?: initialPosition
        val position = Offset(storedPosition.x.coerceIn(0f, maxRobotX), storedPosition.y.coerceIn(0f, maxRobotY))
        val panelVisible = textEntryOpen || panelOpen || recording || processing || speaking || canRetry || (status.isNotEmpty() && !hideVoiceResultPanel)
        val panelWidth = minOf(
            if (textEntryOpen) 360.dp else if (settings.responseMode == AssistantResponseMode.VOICE) 250.dp else 360.dp,
            maxWidth - 16.dp,
        )
        val panelX = if (textEntryOpen) 8.dp else with(density) {
            (position.x.toDp() - panelWidth / 2 + robotSize / 2).coerceIn(8.dp, maxWidth - panelWidth - 8.dp)
        }
        val robotTop = with(density) { position.y.toDp() }
        val aboveSpace = (robotTop - 16.dp).coerceAtLeast(0.dp)
        val belowSpace = (maxHeight - robotTop - robotSize - 16.dp).coerceAtLeast(0.dp)
        val panelAboveRobot = aboveSpace >= belowSpace
        val availablePanelSpace = if (panelAboveRobot) aboveSpace else belowSpace
        val panelHeightLimit = if (textEntryOpen) 360.dp else if (settings.responseMode == AssistantResponseMode.VOICE) 210.dp else 300.dp
        val panelMaxHeight = if (textEntryOpen) {
            minOf((maxHeight - 16.dp).coerceAtLeast(0.dp), panelHeightLimit)
        } else minOf(availablePanelSpace, panelHeightLimit)
        val panelY = if (textEntryOpen) 8.dp else if (panelAboveRobot) {
            (robotTop - 8.dp - panelHeight.coerceAtMost(panelMaxHeight)).coerceAtLeast(8.dp)
        } else {
            robotTop + robotSize + 8.dp
        }
        val listeningPulse by rememberInfiniteTransition(label = "assistant-listening")
            .animateFloat(0.88f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "listening-pulse")
        AssistantRobotIcon(
            description = if (recording) "Asistente IA, escuchando" else "Asistente IA",
            modifier = Modifier
                .offset { IntOffset(position.x.toInt(), position.y.toInt()) }
                .size(robotSize)
                .graphicsLayer {
                    if (recording) {
                        scaleX = listeningPulse
                        scaleY = listeningPulse
                    }
                }
                .pointerInteropFilter { event ->
                    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            dragged = false
                            downX = event.rawX
                            downY = event.rawY
                            lastX = downX
                            lastY = downY
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = event.rawX - downX
                            val dy = event.rawY - downY
                            if (!dragged && (dx * dx + dy * dy > touchSlop * touchSlop)) {
                                dragged = true
                            }
                            if (dragged) {
                                val deltaX = event.rawX - lastX
                                val deltaY = event.rawY - lastY
                                val storedPosition = robotPosition ?: initialPosition
                                val currentPosition = Offset(
                                    storedPosition.x.coerceIn(0f, maxRobotX),
                                    storedPosition.y.coerceIn(0f, maxRobotY),
                                )
                                robotPosition = Offset(
                                    (currentPosition.x + deltaX).coerceIn(0f, maxRobotX),
                                    (currentPosition.y + deltaY).coerceIn(0f, maxRobotY),
                                )
                            }
                            lastX = event.rawX
                            lastY = event.rawY
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!dragged) {
                                if (recording) {
                                    finishCapture()
                                } else if (settings.responseMode == AssistantResponseMode.TEXT) {
                                    textEntryOpen = true
                                    panelOpen = true
                                    hideVoiceResultPanel = false
                                } else {
                                    stopPlayback()
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                        startCapture()
                                    } else {
                                        permission.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            }
                            true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            if (recording) {
                                stopCapture(keepFile = false)
                                status = ""
                            }
                            true
                        }
                        else -> true
                    }
                },
        )
        if (panelVisible && !textEntryOpen) {
            AssistantPanel(
                status = status,
                balance = balance,
                processing = processing,
                deliveryPending = deliveryPending,
                recording = recording,
                speaking = speaking,
                answer = answer,
                panelSources = panelSources,
                showSources = showSources,
                textEntryOpen = textEntryOpen,
                textInput = textInput,
                panelWidth = panelWidth,
                panelMaxHeight = panelMaxHeight,
                onSizeChanged = { panelHeight = with(density) { it.height.toDp() } },
                modifier = Modifier.offset { IntOffset(with(density) { panelX.roundToPx() }, with(density) { panelY.roundToPx() }) },
                onSources = { showSources = !showSources },
                onTextInputChange = { textInput = it },
                onSubmitText = { submitText() },
                onRetry = retryRequest,
                canRetry = canRetry,
                onClose = closePanel,
            )
        }
        if (textEntryOpen) {
            Dialog(
                onDismissRequest = closePanel,
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
                SideEffect {
                    dialogWindow?.setDimAmount(0f)
                    dialogWindow?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val textPanelWidth = minOf(360.dp, maxWidth - 16.dp)
                    val textPanelMaxHeight = minOf((maxHeight - 16.dp).coerceAtLeast(0.dp), 360.dp)
                    AssistantPanel(
                        status = status,
                        balance = balance,
                        processing = processing,
                        deliveryPending = deliveryPending,
                        recording = recording,
                        speaking = speaking,
                        answer = answer,
                        panelSources = panelSources,
                        showSources = showSources,
                        textEntryOpen = true,
                        textInput = textInput,
                        panelWidth = textPanelWidth,
                        panelMaxHeight = textPanelMaxHeight,
                        onSizeChanged = { panelHeight = with(density) { it.height.toDp() } },
                        modifier = Modifier.offset { IntOffset(8.dp.roundToPx(), 8.dp.roundToPx()) },
                        onSources = { showSources = !showSources },
                        onTextInputChange = { textInput = it },
                        onSubmitText = { submitText() },
                        onRetry = retryRequest,
                        canRetry = canRetry,
                        onClose = closePanel,
                    )
                }
            }
        }
    }
}

internal fun assistantRequestErrorMessage(error: Exception): String = when ((error as? AssistantClient.ApiException)?.code) {
    "service-unavailable", "assistant-unavailable" -> "El servicio del asistente no está disponible ahora. No llegó una respuesta completa; puedes reintentar esta misma consulta."
    "invalid-response" -> "La respuesta del asistente llegó incompleta o no se pudo leer. Puedes reintentar esta misma consulta."
    "unauthenticated" -> "La sesión ha caducado. Inicia sesión de nuevo."
    "insufficient-credits" -> "No hay créditos suficientes para completar la consulta."
    "request-in-progress" -> "La consulta sigue en curso."
    "service-not-configured" -> "El servicio del asistente todavía no está configurado."
    "session-invalidated" -> "La sesión cambió durante la consulta. Inténtalo de nuevo."
    else -> "No se pudo completar la consulta del asistente. Puedes reintentar esta misma consulta."
}

@Composable
private fun AssistantPanel(
    status: String,
    balance: Long?,
    processing: Boolean,
    deliveryPending: Boolean,
    recording: Boolean,
    speaking: Boolean,
    answer: AssistantAction.Answer?,
    panelSources: List<AssistantSource>,
    showSources: Boolean,
    textEntryOpen: Boolean,
    textInput: String,
    panelWidth: androidx.compose.ui.unit.Dp,
    panelMaxHeight: androidx.compose.ui.unit.Dp,
    onSizeChanged: (androidx.compose.ui.unit.IntSize) -> Unit,
    modifier: Modifier,
    onSources: () -> Unit,
    onTextInputChange: (String) -> Unit,
    onSubmitText: () -> Unit,
    onRetry: () -> Unit,
    canRetry: Boolean,
    onClose: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val focusManager = LocalFocusManager.current
    val textFocusRequester = remember { FocusRequester() }
    LaunchedEffect(textEntryOpen) {
        if (textEntryOpen) textFocusRequester.requestFocus()
    }
    Surface(
        modifier = modifier.width(panelWidth).heightIn(max = panelMaxHeight).frameBorder().onSizeChanged(onSizeChanged),
        color = WowForeverDialogStyle.background.copy(alpha = 0.82f),
        shape = WowForeverDialogStyle.shape,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistantRobotIcon(Modifier.size(28.dp), animated = false)
                Text("Asistente IA", Modifier.weight(1f), color = WowForeverDialogStyle.gold)
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, "Cerrar", tint = WowForeverDialogStyle.gold, modifier = Modifier.size(18.dp))
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (textEntryOpen) {
                    NoExtractOutlinedTextField(
                        value = textInput,
                        onValueChange = onTextInputChange,
                        modifier = Modifier.fillMaxWidth().focusRequester(textFocusRequester),
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = WowForeverDialogStyle.gold),
                        label = { Text("Mensaje para el asistente") },
                        minLines = 2,
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WowForeverDialogStyle.gold,
                            unfocusedBorderColor = WowForeverDialogStyle.border,
                            focusedLabelColor = WowForeverDialogStyle.gold,
                            cursorColor = WowForeverDialogStyle.gold,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                        ),
                    )
                    Button(
                        onClick = {
                            onSubmitText()
                            focusManager.clearFocus()
                        },
                        enabled = textInput.isNotBlank() && !processing && !deliveryPending && !recording,
                        modifier = Modifier.align(Alignment.End),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WowForeverDialogStyle.gold,
                            contentColor = WowForeverDialogStyle.ink,
                        ),
                    ) { Text("Enviar") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        recording -> Icon(Icons.Default.Mic, contentDescription = "Escuchando", tint = Color(0xFFFF5A52), modifier = Modifier.size(18.dp).padding(end = 4.dp))
                        processing || deliveryPending -> CircularProgressIndicator(modifier = Modifier.size(18.dp), color = WowForeverDialogStyle.gold, strokeWidth = 2.dp)
                        speaking -> Icon(Icons.Default.VolumeUp, contentDescription = "Reproduciendo respuesta", tint = WowForeverDialogStyle.gold, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        when { recording -> "Escuchando…"; processing -> "Procesando…"; else -> status },
                        color = if (recording) Color(0xFFFF5A52) else WowForeverDialogStyle.muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                balance?.let { Text("Saldo: $it", color = WowForeverDialogStyle.muted) }
                answer?.let { Text(it.text, color = WowForeverDialogStyle.muted) }
                if (panelSources.isNotEmpty()) TextButton(onClick = onSources, colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold)) { Text("Fuentes") }
                if (showSources) panelSources.forEach { source ->
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(source.url) } },
                        colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold),
                    ) { Text(source.title.ifBlank { source.url }) }
                }
                if (canRetry && !processing && !recording) {
                    TextButton(onClick = onRetry, colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold)) { Text("Reintentar") }
                }
            }
        }
    }
}
