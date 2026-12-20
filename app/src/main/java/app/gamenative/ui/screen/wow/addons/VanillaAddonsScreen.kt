package app.gamenative.ui.screen.wow.addons

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ui.component.ControllerModalInput
import app.gamenative.ui.component.ControllerNavigation
import app.gamenative.ui.component.ControllerNavigationLegend
import app.gamenative.ui.component.focusHighlight
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.util.zip.ZipFile

private data class VanillaAddonCatalogEntry(
    val name: String,
    val description: String,
    val zipUrl: String,
    val projectUrl: String,
)

private val vanillaAddonCatalog = listOf(
    VanillaAddonCatalogEntry(
        "pfUI", "Interfaz completa para Vanilla 1.12.1.",
        "https://github.com/shagu/pfUI/archive/master.zip", "https://github.com/shagu/pfUI",
    ),
    VanillaAddonCatalogEntry(
        "pfQuest", "Buscador de misiones y base de datos para Vanilla.",
        "https://github.com/shagu/pfQuest/archive/master.zip", "https://github.com/shagu/pfQuest",
    ),
)

private val VanillaGold = WowForeverDialogStyle.gold
private val VanillaInk = WowForeverDialogStyle.ink
private val VanillaCard = WowForeverDialogStyle.panel
private val VanillaMuted = WowForeverDialogStyle.muted

@Composable
internal fun VanillaAddonsScreen(gamePath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val root = remember(gamePath) {
        // Android can alias /data/user/0 to /data/data inside the app's mount namespace.
        // Resolve only the app-owned prefix; the store still checks every game path component.
        val files = context.filesDir.toPath()
        val game = File(gamePath).toPath().toAbsolutePath().normalize()
        if (game.startsWith(files)) files.toRealPath().resolve(files.relativize(game)).toFile() else game.toFile()
    }
    var addons by remember { mutableStateOf<List<ForeverAddons.Addon>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            busy = true
            error = null
            try {
                addons = withContext(Dispatchers.IO) { ForeverAddons.Store(root).list() }
                    .filterNot { it.folders.any { folder -> folder.equals("RealmDeckVanilla", ignoreCase = true) } }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: "No se pudo leer la carpeta de addons."
            } finally { busy = false }
        }
    }

    fun operation(action: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            error = null
            message = null
            try {
                action()
                addons = withContext(Dispatchers.IO) { ForeverAddons.Store(root).list() }
                    .filterNot { it.folders.any { folder -> folder.equals("RealmDeckVanilla", ignoreCase = true) } }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: "No se pudo completar la operación."
            } finally { busy = false }
        }
    }

    fun installUri(uri: Uri) = operation {
        val temp = withContext(Dispatchers.IO) { File.createTempFile("vanilla-addon-", ".zip", context.cacheDir) }
        try {
            withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                } ?: throw IOException("No se pudo abrir el ZIP.")
                rejectInternalAddon(temp)
                ForeverAddons.Store(root).installLocal(temp)
            }
        } finally { withContext(Dispatchers.IO) { temp.delete() } }
    }

    fun installCatalog(entry: VanillaAddonCatalogEntry) = operation {
        val temp = withContext(Dispatchers.IO) { File.createTempFile("vanilla-addon-", ".zip", context.cacheDir) }
        try {
            withContext(Dispatchers.IO) {
                val connection = URL(entry.zipUrl).openConnection().apply { connectTimeout = 15_000; readTimeout = 60_000 }
                connection.getInputStream().use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
                rejectInternalAddon(temp)
                ForeverAddons.Store(root).installCatalog(temp, entry.name)
            }
            message = "${entry.name} instalado."
        } finally { withContext(Dispatchers.IO) { temp.delete() } }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::installUri) }
    LaunchedEffect(root) { refresh() }
    BackHandler { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false,
    )) {
        ControllerModalInput(onDismiss)
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).frameBorder(),
            shape = WowForeverDialogStyle.shape, color = WowForeverDialogStyle.background,
            contentColor = Color(0xFFF1E8D2), tonalElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                    Text("Addons Vanilla 1.12", modifier = Modifier.weight(1f), color = VanillaGold,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !busy, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Importar ZIP") }
                    if (!ControllerNavigation.isController) TextButton(onClick = onDismiss,
                        modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Cerrar") }
                }
                androidx.compose.material3.HorizontalDivider(color = WowForeverDialogStyle.border)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Instalados · ${File(root, "Interface/AddOns").absolutePath}", color = VanillaMuted,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    message?.let { Text(it, color = VanillaGold, style = MaterialTheme.typography.bodySmall) }
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = VanillaGold, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp)); Text("Procesando addon…", color = VanillaGold)
                    }
                    if (addons.isEmpty() && !busy && error == null) Text("No hay addons instalados.", color = VanillaMuted)
                    addons.forEach { addon ->
                        Column(Modifier.fillMaxWidth().background(VanillaCard, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp)) {
                            Text(addon.title, color = VanillaGold, fontWeight = FontWeight.SemiBold)
                            Text("${addon.version ?: "Versión desconocida"} · ${addon.folders.joinToString()}",
                                color = VanillaMuted, style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (addon.manageable && addon.folders.none { it.equals("RealmDeckVanilla", true) }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (addon.enabled) "Activado" else "Desactivado", modifier = Modifier.weight(1f),
                                        color = VanillaMuted, style = MaterialTheme.typography.bodySmall)
                                    Switch(checked = addon.enabled, enabled = !busy,
                                        onCheckedChange = { enabled -> operation {
                                            withContext(Dispatchers.IO) { ForeverAddons.Store(root).setEnabled(addon.id, enabled) }
                                        } }, colors = SwitchDefaults.colors(checkedThumbColor = VanillaInk,
                                            checkedTrackColor = VanillaGold))
                                    TextButton(enabled = !busy, onClick = { operation {
                                        withContext(Dispatchers.IO) { ForeverAddons.Store(root).uninstall(addon.id) }
                                    } }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Quitar") }
                                }
                            } else Text("Carpeta gestionada manualmente", color = VanillaMuted,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Catálogo compatible", color = VanillaGold, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold)
                    vanillaAddonCatalog.forEach { entry ->
                        Column(Modifier.fillMaxWidth().background(VanillaCard, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(entry.name, color = VanillaGold, fontWeight = FontWeight.SemiBold)
                            Text(entry.description, color = Color(0xFFE8DFC9), style = MaterialTheme.typography.bodySmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { runCatching { uriHandler.openUri(entry.projectUrl) } },
                                    modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                                    colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Proyecto") }
                                Spacer(Modifier.weight(1f))
                                Button(enabled = !busy, onClick = { installCatalog(entry) },
                                    modifier = Modifier.focusHighlight(ButtonDefaults.shape),
                                    colors = ButtonDefaults.buttonColors(containerColor = VanillaGold, contentColor = VanillaInk)) {
                                    Text("Instalar ZIP")
                                }
                            }
                        }
                    }
                    TextButton(enabled = !busy, onClick = ::refresh,
                        modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Actualizar lista") }
                }
                ControllerNavigationLegend()
            }
        }
    }
}

private fun rejectInternalAddon(zip: File) {
    ZipFile(zip).use { archive ->
        val includesInternalAddon = archive.entries().asSequence().any { entry ->
            entry.name.substringBefore('/').equals("RealmDeckVanilla", ignoreCase = true)
        }
        if (includesInternalAddon) throw IOException("RealmDeckVanilla es un addon interno y no se puede sustituir.")
    }
}
