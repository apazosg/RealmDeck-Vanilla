package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.winlator.xserver.XServer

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

    app.gamenative.ui.screen.wow.assistant.AssistantChatOverlay(xServer, vanilla = true)
}
