package app.gamenative.ui.screen.wow.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer as MlKitSpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.gamenative.R
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import com.winlator.xserver.XServer
import kotlin.math.roundToInt
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun AssistantChatOverlay(xServer: XServer?, vanilla: Boolean = false) {
    if (xServer == null) return
    val context = LocalContext.current
    val settings = remember(context) { AssistantSettings(context) }
    var chatEnabled by remember(settings) { mutableStateOf(settings.chatEnabled) }
    DisposableEffect(settings) {
        val unsubscribe = settings.observeChatEnabled { chatEnabled = it }
        onDispose { unsubscribe() }
    }
    if (!vanilla && (!chatEnabled || !rememberAssistantWorldMarker(xServer))) return

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var writing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var channelId by remember { mutableStateOf<Int?>(null) }
    var selectedChannel by remember { mutableStateOf(AssistantChatChannel.SAY) }
    var panelOpen by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var transcript by remember { mutableStateOf("") }
    var whisperRecipient by remember { mutableStateOf("") }
    var delivery by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var mlKitRecognizer by remember { mutableStateOf<MlKitSpeechRecognizer?>(null) }
    var recognitionJob by remember { mutableStateOf<Job?>(null) }
    var finalTranscript by remember { mutableStateOf("") }

    var processing by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf<SpeechRecognizer?>(null) }

    // Prepare the local service without opening the microphone.
    DisposableEffect(panelOpen, context) {
        if (!panelOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            prepared = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
        }
        onDispose {
            prepared?.destroy()
            prepared = null
        }
    }

    fun stopListening() {
        val current = recognizer
        recognizer = null
        val currentMlKit = mlKitRecognizer
        mlKitRecognizer = null
        recognitionJob?.cancel()
        recognitionJob = null
        if (currentMlKit != null) scope.launch {
            currentMlKit.stopRecognition()
            currentMlKit.close()
        }
        listening = false
        processing = false
        current?.cancel()
        current?.destroy()
    }

    fun handleRecognitionError(error: Int) {
        if (transcript.isNotBlank()) {
            stopListening()
            status = ""
            return
        }
        status = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Error de audio al dictar."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Descarga el idioma de dictado en los ajustes de voz de Android."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "El motor local no admite el idioma seleccionado."
            SpeechRecognizer.ERROR_CLIENT -> "No se pudo iniciar el reconocimiento de voz local."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permite el micrófono para dictar."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "El reconocimiento local no está disponible sin conexión."
            SpeechRecognizer.ERROR_NO_MATCH -> "No se reconoció ninguna frase."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "El reconocimiento de voz está ocupado."
            SpeechRecognizer.ERROR_SERVER -> "Falló el reconocimiento de voz local."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No se detectó voz."
            else -> "No se pudo completar el reconocimiento de voz local ($error)."
        }
        stopListening()
    }

    fun startPlatformRecognition() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            status = "El reconocimiento de voz local no está disponible en este dispositivo."
            listening = false
            return
        }
        try {
            val localRecognizer = prepared ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            prepared = null
            recognizer = localRecognizer
            listening = true
            status = "Preparando micrófono…"
            localRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { if (recognizer === localRecognizer && !processing) status = "Escuchando…" }
                override fun onBeginningOfSpeech() { if (recognizer === localRecognizer && !processing) status = "Te escucho…" }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (recognizer !== localRecognizer) return
                    processing = true
                    status = "Procesando dictado local…"
                }
                override fun onError(error: Int) { if (recognizer === localRecognizer) handleRecognitionError(error) }
                override fun onResults(results: Bundle?) {
                    if (recognizer !== localRecognizer) return
                    val recognizedText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.isNotBlank() }
                    stopListening()
                    if (!recognizedText.isNullOrBlank()) {
                        finalTranscript = appendTranscript(finalTranscript, recognizedText)
                        transcript = finalTranscript
                    }
                    if (transcript.isBlank()) {
                        status = "No se reconoció ninguna frase."
                        return
                    }
                    status = ""
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (recognizer !== localRecognizer) return
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.isNotBlank() }
                    if (!partial.isNullOrBlank()) transcript = appendTranscript(finalTranscript, partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            localRecognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, android.content.res.Resources.getSystem().configuration.locales[0].toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            })
        } catch (_: Exception) {
            status = "No se pudo iniciar el reconocimiento de voz local."
            stopListening()
        }
    }

    fun requestFinalResult() {
        if (processing) return
        processing = true
        status = "Procesando dictado local…"
        recognizer?.stopListening()
    }

    // Some local engines never signal the end of speech with game audio in the background.
    LaunchedEffect(recognizer, processing, if (processing) null else transcript) {
        val session = recognizer ?: return@LaunchedEffect
        val awaitingResult = processing
        delay(if (awaitingResult) 5000L else 12000L)
        if (recognizer !== session || processing != awaitingResult) return@LaunchedEffect
        if (!awaitingResult) {
            requestFinalResult()
        } else {
            stopListening()
            status = if (transcript.isBlank()) "El dictado local no respondió. Vuelve a grabar." else ""
        }
    }

    fun startListening() {
        if (listening || sending) return
        panelOpen = true
        transcript = ""
        finalTranscript = ""
        status = ""
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "Permite el micrófono para dictar."
            return
        }
        if (Build.VERSION.SDK_INT < 31) {
            startPlatformRecognition()
            return
        }
        listening = true
        status = "Preparando reconocimiento local…"
        recognitionJob = scope.launch {
            val locale = Locale.forLanguageTag(android.content.res.Resources.getSystem().configuration.locales[0].toLanguageTag())
            val client = runCatching {
                SpeechRecognition.getClient(speechRecognizerOptions {
                    this.locale = locale
                    preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
                })
            }.getOrNull()
            if (client == null) {
                startPlatformRecognition()
                return@launch
            }
            mlKitRecognizer = client
            try {
                var featureStatus = client.checkStatus()
                if (featureStatus == FeatureStatus.DOWNLOADABLE) {
                    status = "Preparando reconocimiento local…"
                    var downloaded = false
                    client.download().collect { downloadStatus ->
                        if (downloadStatus is DownloadStatus.DownloadCompleted) downloaded = true
                        if (downloadStatus is DownloadStatus.DownloadFailed) status = "No se pudo preparar el reconocimiento local."
                    }
                    featureStatus = if (downloaded) FeatureStatus.AVAILABLE else FeatureStatus.UNAVAILABLE
                }
                if (featureStatus != FeatureStatus.AVAILABLE) {
                    client.close()
                    mlKitRecognizer = null
                    startPlatformRecognition()
                    return@launch
                }
                status = "Te escucho…"
                val request = speechRecognizerRequest { audioSource = AudioSource.fromMic() }
                client.startRecognition(request).collect { response ->
                    when (response) {
                        is SpeechRecognizerResponse.PartialTextResponse -> {
                            if (response.text.isNotBlank()) transcript = appendTranscript(finalTranscript, response.text)
                        }
                        is SpeechRecognizerResponse.FinalTextResponse -> {
                            if (response.text.isNotBlank()) {
                                finalTranscript = appendTranscript(finalTranscript, response.text)
                                transcript = finalTranscript
                            }
                        }
                        is SpeechRecognizerResponse.ErrorResponse -> {
                            status = "Falló el reconocimiento de voz local."
                        }
                        is SpeechRecognizerResponse.CompletedResponse -> {
                            listening = false
                            status = ""
                        }
                        else -> Unit
                    }
                }
            } catch (_: Exception) {
                if (mlKitRecognizer === client) {
                    client.close()
                    mlKitRecognizer = null
                    if (transcript.isBlank()) startPlatformRecognition() else {
                        listening = false
                        status = ""
                    }
                }
            }
        }
    }

    fun publishTo(channel: AssistantChatChannel) {
        val message = if (writing) draft else transcript
        if (sending || message.isBlank()) return
        if (channel == AssistantChatChannel.WHISPER && !isAssistantCharacterName(whisperRecipient)) {
            status = context.getString(R.string.assistant_chat_invalid_recipient)
            return
        }
        if (!writing) stopListening()
        sending = true
        status = "Enviando al juego…"
        delivery = scope.launch {
            status = when (sendAssistantChat(xServer, channel, message, whisperRecipient, channelId, closeChatAfterSend = !vanilla)) {
                AssistantChatSendResult.SENT -> {
                    if (writing) draft = ""
                    panelOpen = false
                    ""
                }
                AssistantChatSendResult.TOO_LONG -> "El comando supera el límite de 255 bytes UTF-8."
                AssistantChatSendResult.FAILED -> "No se pudo enviar el mensaje al juego."
            }
            sending = false
        }
    }

    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else {
            panelOpen = true
            status = "Permite el micrófono para dictar."
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                delivery?.cancel()
                stopListening()
                sending = false
                panelOpen = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stopListening()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val buttonSize = 56.dp
        val density = LocalDensity.current
        val buttonPx = with(density) { buttonSize.roundToPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val limit = Offset(
            (constraints.maxWidth - buttonPx).coerceAtLeast(0).toFloat(),
            (constraints.maxHeight - buttonPx).coerceAtLeast(0).toFloat(),
        )
        val initialPosition = remember(settings, limit, marginPx) {
            settings.microphonePosition()?.let { (x, y) -> Offset(x * limit.x, y * limit.y) }
                ?: (limit - Offset(marginPx, marginPx))
        }
        var robotPosition by remember(initialPosition, limit) { mutableStateOf(initialPosition) }
        fun clamp(position: Offset) = Offset(
            position.x.coerceIn(0f, limit.x),
            position.y.coerceIn(0f, limit.y),
        )

        fun dictate() {
            channelId = null
            writing = false
            selectedChannel = AssistantChatChannel.SAY
            whisperRecipient = ""
            transcript = ""
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startListening()
            } else {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        val buttonModifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset {
                    val position = clamp(robotPosition)
                    IntOffset(position.x.roundToInt(), position.y.roundToInt())
                }
                .size(buttonSize)
                .background(chatRim, CircleShape)
                .padding(3.dp)
                .background(Brush.radialGradient(listOf(Color(0xFF493926), WowForeverDialogStyle.ink)), CircleShape)
                .border(1.dp, Color.Black, CircleShape)
                .pointerInput(limit, initialPosition) {
                    detectDragGestures(onDragEnd = {
                        if (limit.x > 0f && limit.y > 0f) {
                            settings.saveMicrophonePosition(robotPosition.x / limit.x, robotPosition.y / limit.y)
                        }
                    }) { change, amount ->
                        change.consume()
                        robotPosition = clamp(clamp(robotPosition) + amount)
                    }
                }
        if (vanilla) {
            fun write() {
                channelId = null
                writing = true
                selectedChannel = AssistantChatChannel.SAY
                whisperRecipient = ""
                status = ""
                panelOpen = true
            }
            Box(
                modifier = buttonModifier.combinedClickable(onClick = ::write, onLongClick = ::dictate, onLongClickLabel = "Dictar"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.ChatBubble, contentDescription = "Escribir en el chat", modifier = Modifier.size(28.dp), tint = Color(0xFFFFDEA1))
            }
        } else {
            IconButton(onClick = ::dictate, modifier = buttonModifier) {
                Icon(Icons.Default.Mic, contentDescription = "Dictado de voz local", modifier = Modifier.size(32.dp), tint = Color(0xFFFFDEA1))
            }
        }
    }

    if (panelOpen) {
        var directory by remember(xServer) { mutableStateOf<AssistantChatDirectory?>(null) }
        LaunchedEffect(xServer) {
            if (vanilla) {
                try {
                    directory = withTimeoutOrNull(5_000L) { assistantChatDirectory(xServer) }
                } catch (_: AssistantChatReadException) {
                    // Numeric destinations and manual whispers work without a snapshot.
                }
            }
        }
        val channels = directory?.channels.orEmpty()

        Dialog(
            onDismissRequest = {
                delivery?.cancel()
                sending = false
                stopListening()
                transcript = ""
                panelOpen = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                dialogWindow?.setDimAmount(0f)
                dialogWindow?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            Surface(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 600.dp).fillMaxWidth()
                    .background(chatRim, WowForeverDialogStyle.shape).padding(2.dp)
                    .background(Color.Black, WowForeverDialogStyle.shape).padding(2.dp).frameBorder(),
                color = WowForeverDialogStyle.background.copy(alpha = 0.94f),
                shape = WowForeverDialogStyle.shape,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (writing) "Chat" else stringResource(R.string.assistant_chat_voice_title), Modifier.weight(1f), maxLines = 1, color = Color(0xFFFFDEA1), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val keyboard = LocalSoftwareKeyboardController.current
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            ChatButton(secondary = true, enabled = !sending, onClick = { keyboard?.hide(); expanded = true }) {
                                val destination = channelId?.let { "/$it ${channels[it].orEmpty()}" }
                                    ?: stringResource(channelLabelResource(selectedChannel))
                                Text(destination, Modifier.widthIn(max = 132.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Default.ArrowDropDown, stringResource(R.string.assistant_chat_choose_channel))
                            }
                            DropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                containerColor = WowForeverDialogStyle.background,
                                shape = WowForeverDialogStyle.shape,
                            ) {
                                val destinations = AssistantChatChannel.entries.flatMap { channel ->
                                    if (vanilla && channel == AssistantChatChannel.GENERAL) {
                                        val ids = if (channels.isEmpty()) 1..10 else channels.keys.sorted()
                                        ids.map { channel to it }
                                    } else listOf(channel to null)
                                }
                                destinations.forEach { (channel, id) ->
                                    val emblem = when (channel) {
                                        AssistantChatChannel.SAY -> Icons.Default.ChatBubble
                                        AssistantChatChannel.YELL -> Icons.Default.Campaign
                                        AssistantChatChannel.WHISPER -> Icons.Default.Mail
                                        AssistantChatChannel.GENERAL -> Icons.Default.Public
                                        AssistantChatChannel.PARTY -> Icons.Default.Group
                                        AssistantChatChannel.GUILD -> Icons.Default.Shield
                                        AssistantChatChannel.RAID -> Icons.Default.Flag
                                    }
                                    val color = if (channel == selectedChannel && id == channelId) WowForeverDialogStyle.gold else WowForeverDialogStyle.muted
                                    DropdownMenuItem(
                                        text = {
                                            val label = if (id == null) stringResource(channelLabelResource(channel))
                                                else "/$id ${channels[id].orEmpty()}"
                                            Text(label, color = color)
                                        },
                                        leadingIcon = { Icon(emblem, null, tint = color) },
                                        onClick = {
                                            channelId = id
                                            selectedChannel = channel
                                            expanded = false
                                            if (status == context.getString(R.string.assistant_chat_invalid_recipient)) status = ""
                                        },
                                    )
                                }
                            }
                        }
                        ChatButton(
                            onClick = { publishTo(selectedChannel) },
                            enabled = !sending && (if (writing) draft else transcript).isNotBlank() &&
                                (selectedChannel != AssistantChatChannel.WHISPER || whisperRecipient.isNotBlank()),
                        ) { Text(stringResource(R.string.assistant_chat_send)) }
                        IconButton(onClick = {
                            delivery?.cancel()
                            sending = false
                            stopListening()
                            transcript = ""
                            panelOpen = false
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = WowForeverDialogStyle.gold)
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val focus = remember { FocusRequester() }
                        if (selectedChannel == AssistantChatChannel.WHISPER) {
                            val keyboard = LocalSoftwareKeyboardController.current
                            val contacts = remember(directory, whisperRecipient) {
                                directory?.contacts.orEmpty().filter {
                                    it.name.contains(whisperRecipient, ignoreCase = true) && it.online != false
                                }
                            }
                            OutlinedTextField(
                                value = whisperRecipient,
                                onValueChange = {
                                    whisperRecipient = it
                                    if (status == context.getString(R.string.assistant_chat_invalid_recipient)) status = ""
                                },
                                readOnly = sending,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.assistant_chat_whisper_recipient)) },
                                singleLine = true,
                                shape = WowForeverDialogStyle.shape,
                                colors = chatFieldColors(),
                            )
                            if (contacts.isNotEmpty() && !sending) {
                                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(contacts, key = { it.name }) { contact ->
                                        ChatButton(secondary = contact.name != whisperRecipient, onClick = {
                                            whisperRecipient = contact.name
                                            if (writing) {
                                                focus.requestFocus()
                                                keyboard?.show()
                                            } else keyboard?.hide()
                                            if (status == context.getString(R.string.assistant_chat_invalid_recipient)) status = ""
                                        }) {
                                            Column {
                                                Text(contact.name)
                                                val source = when (contact.source.substringBefore(',')) {
                                                    "recent" -> R.string.assistant_chat_recent
                                                    "target" -> R.string.assistant_chat_target
                                                    "friend" -> R.string.assistant_chat_friend
                                                    else -> R.string.assistant_chat_nearby
                                                }
                                                Text(stringResource(source), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (writing) {
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            OutlinedTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                readOnly = sending,
                                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                                maxLines = 3,
                                shape = WowForeverDialogStyle.shape,
                                colors = chatFieldColors(),
                            )
                        }
                        if (status.isNotBlank()) Text(status, color = if (status.startsWith("No se") || status.startsWith("El reconocimiento") || status.startsWith("Permite") || status.startsWith("Error") || status.startsWith("Falló")) MaterialTheme.colorScheme.error else WowForeverDialogStyle.muted)
                        if (!writing && transcript.isNotBlank()) {
                            Text(stringResource(R.string.assistant_chat_transcript, transcript), color = WowForeverDialogStyle.muted)
                        }
                        if (!writing && !listening && !sending && status.isNotBlank()) {
                            ChatButton(onClick = { startListening() }) {
                                Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(stringResource(R.string.assistant_chat_record), modifier = Modifier.padding(start = 6.dp))
                            }
                        }

                    }
                }
            }
        }
    }
}

@Composable
private fun chatFieldColors() = OutlinedTextFieldDefaults.colors(
        focusedTextColor = WowForeverDialogStyle.muted,
        unfocusedTextColor = WowForeverDialogStyle.muted,
        focusedBorderColor = WowForeverDialogStyle.gold,
        unfocusedBorderColor = WowForeverDialogStyle.muted,
        focusedLabelColor = WowForeverDialogStyle.gold,
        unfocusedLabelColor = WowForeverDialogStyle.muted,
        cursorColor = WowForeverDialogStyle.gold,
    )

private fun channelLabelResource(channel: AssistantChatChannel): Int = when (channel) {
    AssistantChatChannel.SAY -> R.string.assistant_chat_channel_say
    AssistantChatChannel.YELL -> R.string.assistant_chat_channel_yell
    AssistantChatChannel.WHISPER -> R.string.assistant_chat_channel_whisper
    AssistantChatChannel.GENERAL -> R.string.assistant_chat_channel_general
    AssistantChatChannel.PARTY -> R.string.assistant_chat_channel_party
    AssistantChatChannel.GUILD -> R.string.assistant_chat_channel_guild
    AssistantChatChannel.RAID -> R.string.assistant_chat_channel_raid
}

private fun appendTranscript(current: String, addition: String): String {
    val left = current.trim()
    val right = addition.trim()
    return listOf(left, right).filter(String::isNotEmpty).joinToString(" ")
}

private val chatRim = Brush.verticalGradient(
    listOf(Color(0xFFFFE2A6), WowForeverDialogStyle.border, Color(0xFF795026), WowForeverDialogStyle.gold),
)
private val chatSteel = Brush.verticalGradient(listOf(Color(0xFF394047), WowForeverDialogStyle.ink))
private val chatBrass = Brush.verticalGradient(listOf(Color(0xFFFFD993), WowForeverDialogStyle.gold))

@Composable
private fun ChatButton(
    onClick: () -> Unit,
    secondary: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 44.dp).background(if (secondary) chatSteel else chatBrass, WowForeverDialogStyle.shape),
        shape = WowForeverDialogStyle.shape,
        border = BorderStroke(1.dp, chatRim),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = if (secondary) WowForeverDialogStyle.muted else WowForeverDialogStyle.ink,
        ),
        content = content,
    )
}
