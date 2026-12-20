package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.gamenative.ui.screen.wow.assistant.AssistantChatChannel
import app.gamenative.ui.screen.wow.assistant.AssistantChatSendResult
import app.gamenative.ui.screen.wow.assistant.sendAssistantChat
import com.winlator.xserver.XServer
import kotlinx.coroutines.launch

@Composable
internal fun VanillaChat(xServer: XServer?) {
    if (xServer == null) return
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("vanilla", Context.MODE_PRIVATE) }
    var enabled by remember(preferences) { mutableStateOf(preferences.getBoolean("chat_enabled", true)) }
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "chat_enabled") enabled = preferences.getBoolean("chat_enabled", true)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    if (!enabled) return

    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    app.gamenative.ui.screen.wow.assistant.AssistantChatOverlay(xServer, vanilla = true, onWrite = { open = true })
    if (open) {
        AlertDialog(
            onDismissRequest = { if (!sending) open = false },
            title = { Text("Chat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val focus = remember { FocusRequester() }
                    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        label = { Text("Mensaje") },
                        singleLine = false,
                    )
                    Text("Canal: Say", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(
                    enabled = text.isNotBlank() && !sending,
                    onClick = {
                        sending = true
                        scope.launch {
                            val result = sendAssistantChat(xServer, AssistantChatChannel.SAY, text)
                            sending = false
                            if (result == AssistantChatSendResult.SENT) {
                                text = ""
                                open = false
                            }
                        }
                    },
                ) { Text("Enviar") }
            },
            dismissButton = {
                Row(Modifier.padding(end = 8.dp)) {
                    Button(onClick = { if (!sending) open = false }) { Text("Cerrar") }
                }
            },
        )
    }
}
