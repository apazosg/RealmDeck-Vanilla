package app.gamenative.ui.screen.wow.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import com.winlator.xenvironment.components.MicrophoneComponent
import com.winlator.xserver.XServer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun AssistantChatOverlay(xServer: XServer?) {
    val context = LocalContext.current
    if (!BuildConfig.ASSISTANT_ENABLED) return
    val inWorld = rememberAssistantWorldState(xServer)
    if (!inWorld) return

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val client = remember(context) { AssistantClient(context) }
    var panelOpen by remember { mutableStateOf(false) }
    var channel by remember { mutableStateOf<AssistantChatChannel?>(null) }
    var whisperName by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sendJob by remember { mutableStateOf<Job?>(null) }
    var lifecycleResumed by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var microphoneSuspended by remember { mutableStateOf(false) }
    var permissionRequestPending by remember { mutableStateOf(false) }
    var pendingChatTarget by remember { mutableStateOf<Pair<AssistantChatChannel?, String>?>(null) }
    var recorder by remember { mutableStateOf<AssistantWavRecorder?>(null) }
    var activeFile by remember { mutableStateOf<File?>(null) }

    fun gameMicrophone() = PluviaApp.xEnvironment?.getComponent(MicrophoneComponent::class.java)

    fun sendMessage(targetChannel: AssistantChatChannel?, recipient: String, audio: File, durationSeconds: Double) {
        val server = xServer ?: run { audio.delete(); return }
        sending = true
        status = "Enviando audio al asistente…"
        sendJob = scope.launch {
            try {
                val session = client.savedSession()
                if (session == null) {
                    status = "Inicia sesión desde el launcher para usar el agente de chat."
                    return@launch
                }
                val generalChannelId = assistantGeneralChannel(server)?.takeIf { it > 0 }
                val contacts = assistantChatContacts(server)
                val proposal = client.requestChatProposal(audio, durationSeconds, targetChannel?.name, recipient, contacts, generalChannelId = generalChannelId)
                if (proposal is AssistantChatProposal.Answer) {
                    status = proposal.text
                    return@launch
                }
                if (proposal is AssistantChatProposal.Find) {
                    val query = proposal.recipient.trim()
                    if (!isAssistantCharacterName(query)) {
                        status = "Di el nombre exacto del jugador que quieres buscar."
                        return@launch
                    }
                    status = "Buscando a $query…"
                    val whoContacts = assistantFindChatContacts(server) {
                        when (requestAssistantWho(server, query)) {
                            AssistantChatSendResult.SENT -> true
                            AssistantChatSendResult.TOO_LONG -> throw AssistantChatSendException(true)
                            AssistantChatSendResult.FAILED -> throw AssistantChatSendException(false)
                        }
                    }
                    val answer = client.requestChatProposal(
                        audio,
                        durationSeconds,
                        targetChannel?.name,
                        recipient,
                        contacts + whoContacts,
                        whoQuery = query,
                        generalChannelId = generalChannelId,
                    )
                    status = (answer as? AssistantChatProposal.Answer)?.text
                        ?: "No se pudo obtener la respuesta de la búsqueda."
                    return@launch
                }
                val sendProposal = proposal as? AssistantChatProposal.Send
                if (sendProposal == null) {
                    status = "No se pudo consultar al agente de chat."
                    return@launch
                }
                val selectedChannel = if (sendProposal.channel.equals("default", ignoreCase = true)) {
                    targetChannel ?: AssistantChatChannel.SAY
                } else {
                    AssistantChatChannel.entries.firstOrNull { it.name.equals(sendProposal.channel, ignoreCase = true) }
                }
                if (selectedChannel == null) {
                    status = "No reconocí el canal."
                    return@launch
                }
                status = "Enviando…"
                status = when (sendAssistantChat(server, selectedChannel, sendProposal.text, sendProposal.recipient)) {
                    AssistantChatSendResult.SENT -> {
                        panelOpen = false
                        ""
                    }
                    AssistantChatSendResult.TOO_LONG -> "La línea de chat supera el límite de 255 bytes UTF-8."
                    AssistantChatSendResult.FAILED -> "No se pudo enviar el mensaje."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: AssistantChatSendException) {
                status = if (error.tooLong) "La línea de chat supera el límite de 255 bytes UTF-8."
                else "No se pudo enviar la búsqueda al juego."
            } catch (_: AssistantChatReadException) {
                status = "Falló la lectura del chat del juego."
            } catch (error: AssistantClient.ApiException) {
                status = "No se pudo consultar al agente de chat (${error.code})."
            } catch (_: Exception) {
                status = "No se pudo enviar el mensaje."
            } finally {
                audio.delete()
                sending = false
            }
        }
    }

    fun stopCapture(keepAudio: Boolean, manual: Boolean = false) {
        val current = recorder
        val file = activeFile
        recorder = null
        activeFile = null
        listening = false
        if (current == null) {
            if (!keepAudio) file?.delete()
            if (microphoneSuspended) {
                microphoneSuspended = false
                gameMicrophone()?.resumeAfterAssistant()
            }
            return
        }
        current.requestStop()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val failure = withContext(NonCancellable + Dispatchers.IO) { current.stopAndWait() }
            if (microphoneSuspended) {
                microphoneSuspended = false
                gameMicrophone()?.resumeAfterAssistant()
            }
            if (failure != null || !keepAudio || file == null || (!manual && !current.detectedSpeech()) || file.length() <= 44L) {
                file?.delete()
                if (keepAudio && failure != null) status = "No se pudo finalizar la grabación."
                else if (keepAudio && file != null && !current.detectedSpeech()) status = "No se detectó voz."
                return@launch
            }
            val duration = ((file.length() - 44L).coerceAtLeast(0L) / 32_000.0).coerceAtLeast(1.0)
            val target = pendingChatTarget ?: (channel to if (channel == AssistantChatChannel.WHISPER) whisperName else "")
            pendingChatTarget = null
            sendMessage(target.first, target.second, file, duration)
        }
    }

    fun beginCapture(targetChannel: AssistantChatChannel?, recipient: String) {
        if (!panelOpen || !lifecycleResumed || recorder != null || sending) return
        val path = File(context.cacheDir, "assistant-chat-${UUID.randomUUID()}.wav")
        try {
            gameMicrophone()?.let {
                it.suspendForAssistant()
                microphoneSuspended = true
            }
            val created = AssistantWavRecorder(path) { source ->
                scope.launch {
                    if (recorder === source && listening && lifecycleResumed) {
                        if (source.reachedSizeLimit) status = "Límite de tamaño alcanzado; enviando audio…"
                        stopCapture(keepAudio = true)
                    }
                }
            }
            recorder = created
            activeFile = path
            pendingChatTarget = targetChannel to recipient
            listening = true
            status = "Grabando… pulsa «Parar y enviar» o haz una pausa."
        } catch (error: Exception) {
            path.delete()
            if (microphoneSuspended) {
                microphoneSuspended = false
                gameMicrophone()?.resumeAfterAssistant()
            }
            status = error.message ?: "No se pudo iniciar la grabación."
        }
    }

    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionRequestPending = false
        val target = pendingChatTarget
        pendingChatTarget = null
        if (granted && target != null) beginCapture(target.first, target.second)
        else if (!granted) status = "Permite el micrófono para dictar mensajes."
    }

    fun dictateAndSend() {
        val target = channel to if (channel == AssistantChatChannel.WHISPER) whisperName else ""
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginCapture(target.first, target.second)
        } else {
            pendingChatTarget = target
            permissionRequestPending = true
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> lifecycleResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    lifecycleResumed = false
                    sendJob?.cancel()
                    if (!permissionRequestPending) {
                        panelOpen = false
                        pendingChatTarget = null
                        stopCapture(keepAudio = false)
                    }
                }

                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stopCapture(keepAudio = false)
        }
    }

    fun closePanel() {
        sendJob?.cancel()
        pendingChatTarget = null
        permissionRequestPending = false
        stopCapture(keepAudio = false)
        status = ""
        panelOpen = false
    }

    Box(Modifier.fillMaxSize()) {
        IconButton(
            onClick = { panelOpen = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(56.dp),
        ) {
            AssistantRobotIcon(Modifier.size(40.dp), description = "Chat de voz", animated = false)
        }
    }

    if (panelOpen) {
        Dialog(
            onDismissRequest = { closePanel() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                dialogWindow?.setDimAmount(0f)
                dialogWindow?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            BoxWithConstraintsForChat(
                channel = channel,
                onChannelChange = { channel = if (channel == it) null else it; status = "" },
                whisperName = whisperName,
                onWhisperNameChange = { whisperName = it; status = "" },
                listening = listening,
                sending = sending,
                status = status,
                onDictateAndSend = { dictateAndSend() },
                onStopAndSend = { stopCapture(keepAudio = true, manual = true) },
                onCancelDictation = {
                    pendingChatTarget = null
                    stopCapture(keepAudio = false)
                    status = "Dictado cancelado."
                },
                onClose = { closePanel() },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun BoxWithConstraintsForChat(
    channel: AssistantChatChannel?,
    onChannelChange: (AssistantChatChannel) -> Unit,
    whisperName: String,
    onWhisperNameChange: (String) -> Unit,
    listening: Boolean,
    sending: Boolean,
    status: String,
    onDictateAndSend: () -> Unit,
    onStopAndSend: () -> Unit,
    onCancelDictation: () -> Unit,
    onClose: () -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val compact = listening || sending
        val panelWidth = minOf(if (compact) 280.dp else 380.dp, maxWidth - 20.dp)
        Surface(
            modifier = Modifier.width(panelWidth).heightIn(max = maxHeight - 24.dp).frameBorder(),
            color = WowForeverDialogStyle.background.copy(alpha = 0.94f),
            shape = WowForeverDialogStyle.shape,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(if (compact) 8.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AssistantRobotIcon(Modifier.size(28.dp), animated = false)
                    Text(
                        text = "Chat de voz",
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                        color = WowForeverDialogStyle.gold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = WowForeverDialogStyle.gold)
                    }
                }

                if (!compact) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AssistantChatChannel.entries.forEach { option ->
                        FilterChip(
                            selected = channel == option,
                            onClick = { onChannelChange(option) },
                            enabled = !listening && !sending,
                            label = { Text(option.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = WowForeverDialogStyle.background,
                                labelColor = WowForeverDialogStyle.muted,
                                selectedContainerColor = WowForeverDialogStyle.gold,
                                selectedLabelColor = WowForeverDialogStyle.ink,
                            ),
                        )
                    }
                }

                if (!compact && channel == AssistantChatChannel.WHISPER) {
                    OutlinedTextField(
                        value = whisperName,
                        onValueChange = onWhisperNameChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Nombre exacto del destinatario") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    )
                }

                Button(
                    onClick = if (listening) onStopAndSend else onDictateAndSend,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !sending,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WowForeverDialogStyle.gold,
                        contentColor = WowForeverDialogStyle.ink,
                    ),
                ) {
                    if (sending) {
                        Text("Enviando…")
                    } else if (listening) {
                        Text("Parar y enviar")
                    } else {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Dictar y enviar", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (listening) {
                TextButton(onClick = onCancelDictation, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Cancelar grabación", color = WowForeverDialogStyle.gold)
                    }
                }

                if (status.isNotBlank()) ChatStatus(status, error = status.startsWith("No se pudo") || status.startsWith("No hay"))
            }
        }
    }
}

@Composable
private fun ChatStatus(message: String, error: Boolean = false) {
    Text(
        text = message,
        color = if (error) MaterialTheme.colorScheme.error else WowForeverDialogStyle.muted,
        style = MaterialTheme.typography.bodySmall,
    )
}
