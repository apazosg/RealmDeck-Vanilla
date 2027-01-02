package app.gamenative.ui.screen.wow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val modes = mapOf("OFF" to "Off", "STANDARD" to "Standard ~10 GB", "ULTRA" to "Ultra HD ~11.6 GB")

@Composable
internal fun VanillaHdSettings(gamePath: String, enabled: Boolean) {
    val context = LocalContext.current
    val data = remember(gamePath, enabled) { File(gamePath, "Data").takeIf { gamePath.isNotBlank() && it.isDirectory } }
    val manager = remember(data) { data?.let { HdManager(it) } }
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var active by remember(manager) { mutableStateOf(manager?.active() ?: HdMode.OFF) }
    var mode by remember(manager) { mutableStateOf(active) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf("") }
    var percent by remember { mutableStateOf<Int?>(null) }
    val status = when (active) {
        HdMode.OFF -> "Off"
        HdMode.STANDARD -> "Standard applied"
        HdMode.ULTRA -> "Ultra HD applied"
    }
    val title = "HD graphics (OctoWoW)"
    WowLauncherButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), enabled = enabled) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 12.sp)
            Text("Optional · ~10 GB · $status", fontSize = 12.sp)
        }
    }
    if (!open) return
    WowChoiceDialog(title, onDismiss = { if (job == null) open = false }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (manager == null || data == null) {
                Text("Select or download the WoW client first.")
                return@Column
            }
            fun runAction(label: String, action: suspend (() -> Unit) -> String) {
                if (job != null) return
                message = label
                job = scope.launch {
                    try {
                        message = withContext(Dispatchers.IO) { action { ensureActive() } }
                    } catch (_: CancellationException) {
                        message = "Cancelled"
                    } catch (error: Exception) {
                        message = error.message ?: "HD operation failed"
                    } finally {
                        percent = null
                        active = manager.active()
                        data.parentFile?.let { updateHdTelemetry(context, it) }
                        job = null
                    }
                }
            }
            if (job == null) {
                WowChoice("Mode", mode.name, modes) {
                    mode = HdMode.valueOf(it)
                    message = ""
                    if (mode == HdMode.OFF) runAction("Disabling…") { manager.apply(mode); "Disabled" }
                }
            } else Text(modes.getValue(mode.name))
            val downloaded = percent ?: manager.percent(mode)
            val target = if (mode == HdMode.OFF) "Standard " else ""
            Text("$status · $target$downloaded% downloaded · " + "%.2f GB free".format(data.usableSpace / 1e9))
            Text("Changes take effect on next launch. Check verifies the selected set in Data.")
            if (message.isNotEmpty()) Text(message)
            if (job != null) {
                WowLauncherButton(onClick = { job?.cancel() }) { Text("Cancel") }
            } else {
                val selected = mode != HdMode.OFF
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WowLauncherButton(onClick = {
                        runAction("Downloading and verifying…") { tick ->
                            manager.download(mode) { tick(); percent = it }
                            "Download verified"
                        }
                    }, enabled = selected, modifier = Modifier.weight(1f)) { Text("Download") }
                    WowLauncherButton(onClick = {
                        runAction("Verifying before apply…") { tick ->
                            manager.apply(mode, tick) { message = it }
                            "Applied"
                        }
                    }, enabled = selected, modifier = Modifier.weight(1f)) { Text("Apply") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WowLauncherButton(onClick = {
                        runAction("Removing…") { manager.remove(); "Removed" }
                    }, modifier = Modifier.weight(1f)) { Text("Remove") }
                    WowLauncherButton(onClick = {
                        runAction("Checking…") { tick -> manager.checkSet(mode, tick) }
                    }, enabled = selected, modifier = Modifier.weight(1f)) { Text("Check") }
                }
            }
        }
    }
}
