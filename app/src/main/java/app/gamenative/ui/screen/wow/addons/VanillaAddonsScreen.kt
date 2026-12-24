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
import androidx.compose.foundation.text.BasicTextField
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
import app.gamenative.ui.screen.wow.installBundledQuestie
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile

private data class VanillaAddonCatalogEntry(
    val name: String, val description: String, val git: String, val branch: String,
    val projectUrl: String, val stars: Int?, val lastUpdated: String?, val toc: JSONObject?,
)

private data class VanillaInstalledSource(val commit: String, val folders: List<String>)

private val VanillaGold = WowForeverDialogStyle.gold
private val VanillaInk = WowForeverDialogStyle.ink
private val VanillaCard = WowForeverDialogStyle.panel
private val VanillaMuted = WowForeverDialogStyle.muted

private fun fetchVanillaCatalog(): List<VanillaAddonCatalogEntry> {
    val connection = URL("https://octowow.st/api/addons.json").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/json")
        if (connection.responseCode != 200) throw IOException("OctoWoW catalog unavailable (${connection.responseCode}).")
        val text = connection.inputStream.bufferedReader().use { it.readText() }
        val array = org.json.JSONArray(text)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val git = item.getString("git")
            val uri = Uri.parse(git)
            if (uri.scheme != "https" || uri.host !in setOf("github.com", "git.octowow.st")) {
                throw IOException("Unsupported OctoWoW Git host.")
            }
            VanillaAddonCatalogEntry(
                item.getString("name"), item.optString("description"), git,
                item.getString("branch"), git.removeSuffix(".git"),
                if (item.has("stars") && !item.isNull("stars")) item.optInt("stars") else null,
                item.optString("lastUpdated").takeIf(String::isNotBlank), item.optJSONObject("toc"),
            )
        }
    } finally { connection.disconnect() }
}

/** Git smart-HTTP advertisement provides the exact branch commit for both listed hosts. */
private fun vanillaGitCommit(entry: VanillaAddonCatalogEntry): String {
    val git = entry.git.removeSuffix(".git") + ".git"
    val connection = URL("$git/info/refs?service=git-upload-pack").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Git-Protocol", "version=1")
        val bytes = connection.inputStream.use { it.readBytes() }
        val body = String(bytes, Charsets.ISO_8859_1)
        val ref = "refs/heads/${entry.branch}"
        val packets = buildList {
            var offset = 0
            while (offset + 4 <= body.length) {
                val length = body.substring(offset, offset + 4).toIntOrNull(16) ?: break
                if (length == 0) { offset += 4; continue }
                if (length < 4 || offset + length > body.length) break
                add(body.substring(offset + 4, offset + length))
                offset += length
            }
        }
        val match = packets.asSequence().mapNotNull { packet ->
            Regex("^([a-f0-9]{40,64}) $ref(?:\\u0000|\\n)").find(packet)
        }.firstOrNull()
            ?: throw IOException("Git branch ${entry.branch} is unavailable for ${entry.name}.")
        return match.groupValues[1]
    } finally { connection.disconnect() }
}

private fun vanillaArchiveUrl(entry: VanillaAddonCatalogEntry): String {
    val uri = Uri.parse(entry.git.removeSuffix(".git"))
    val path = uri.path.orEmpty().trimEnd('/')
    return if (uri.host == "github.com") {
        "https://github.com$path/archive/refs/heads/${Uri.encode(entry.branch)}.zip"
    } else {
        "https://git.octowow.st$path/archive/${Uri.encode(entry.branch)}.zip"
    }
}

@Composable
internal fun VanillaAddonsScreen(gamePath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val root = remember(gamePath) {
        val files = context.filesDir.toPath()
        val game = File(gamePath).toPath().toAbsolutePath().normalize()
        if (game.startsWith(files)) files.toRealPath().resolve(files.relativize(game)).toFile() else game.toFile()
    }
    var addons by remember { mutableStateOf<List<ForeverAddons.Addon>>(emptyList()) }
    var catalog by remember { mutableStateOf<List<VanillaAddonCatalogEntry>>(emptyList()) }
    var sources by remember { mutableStateOf<Map<String, VanillaInstalledSource>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var sortByStars by remember { mutableStateOf(true) }

    fun loadSources(): Map<String, VanillaInstalledSource> {
        val json = context.getSharedPreferences("vanilla_addon_sources", 0).getString("projects", "{}").orEmpty()
        val obj = JSONObject(json)
        return obj.keys().asSequence().associateWith { key ->
            val value = obj.getJSONObject(key)
            VanillaInstalledSource(value.getString("commit"), (0 until value.getJSONArray("folders").length())
                .map { value.getJSONArray("folders").getString(it) })
        }
    }

    fun saveSource(entry: VanillaAddonCatalogEntry, commit: String, folders: List<String>) {
        val key = entry.git
        val obj = JSONObject(context.getSharedPreferences("vanilla_addon_sources", 0).getString("projects", "{}").orEmpty())
        obj.put(key, JSONObject().put("commit", commit).put("folders", org.json.JSONArray(folders)))
        context.getSharedPreferences("vanilla_addon_sources", 0).edit().putString("projects", obj.toString()).apply()
    }

    fun refresh() {
        scope.launch {
            busy = true
            error = null
            try {
                addons = withContext(Dispatchers.IO) {
                    installBundledQuestie(context, root)
                    ForeverAddons.Store(root).list()
                }.filterNot { it.folders.any { folder -> folder.equals("RealmDeckVanilla", ignoreCase = true) } }
                sources = loadSources()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: "Couldn't load addons."
                busy = false
                return@launch
            } finally { busy = false }
            try {
                catalog = withContext(Dispatchers.IO) { fetchVanillaCatalog() }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: "Couldn't load addon catalog."
            }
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
                error = failure.message ?: "Couldn't complete the operation."
            } finally { busy = false }
        }
    }

    fun installUri(uri: Uri) = operation {
        val temp = withContext(Dispatchers.IO) { File.createTempFile("vanilla-addon-", ".zip", context.cacheDir) }
        try {
            withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(temp).use(input::copyTo) }
                    ?: throw IOException("Couldn't open the ZIP.")
                rejectInternalAddon(temp)
                ForeverAddons.Store(root).installLocal(temp)
            }
            message = "ZIP installed."
        } finally { withContext(Dispatchers.IO) { temp.delete() } }
    }

    suspend fun installCatalogWork(entry: VanillaAddonCatalogEntry, update: Boolean = false) {
        val existing = sources[entry.git]?.let { source -> addons.firstOrNull { addon -> source.folders.any(addon.folders::contains) } }
        val (commit, temp) = withContext(Dispatchers.IO) {
            val latest = vanillaGitCommit(entry)
            val archive = File.createTempFile("vanilla-addon-", ".zip", context.cacheDir)
            try {
                val connection = URL(vanillaArchiveUrl(entry)).openConnection().apply {
                    connectTimeout = 15_000; readTimeout = 60_000
                }
                connection.getInputStream().use { input -> FileOutputStream(archive).use { output -> input.copyTo(output) } }
                rejectInternalAddon(archive)
                latest to archive
            } catch (failure: Exception) { archive.delete(); throw failure }
        }
        try {
            val backup = if (update && existing != null) withContext(Dispatchers.IO) {
                backupVanillaAddon(root, existing, context.cacheDir)
            } else null
            try {
                if (update && existing != null) withContext(Dispatchers.IO) { ForeverAddons.Store(root).uninstall(existing.id) }
                val priorFolders = existing?.folders.orEmpty()
                val before = addons.map { it.id }.toSet()
                try {
                    withContext(Dispatchers.IO) { ForeverAddons.Store(root).installCatalog(temp, entry.name) }
                } catch (failure: Exception) {
                    if (backup != null && existing != null) {
                        try {
                            withContext(Dispatchers.IO) {
                                ForeverAddons.Store(root).installLocal(backup)
                                if (!existing.enabled) {
                                    ForeverAddons.Store(root).list().firstOrNull { it.folders == existing.folders }
                                        ?.let { ForeverAddons.Store(root).setEnabled(it.id, false) }
                                }
                            }
                        } catch (restoreFailure: Exception) { failure.addSuppressed(restoreFailure) }
                    }
                    throw failure
                }
                val installed = withContext(Dispatchers.IO) { ForeverAddons.Store(root).list() }
                    .firstOrNull { (it.id !in before || it.folders.any(priorFolders::contains)) &&
                        it.folders.none { folder -> folder.equals("RealmDeckVanilla", true) } }
                if (installed == null) throw IOException("Installed addon folder could not be identified.")
                saveSource(entry, commit, installed.folders)
                sources = loadSources()
                message = "${entry.name} ${if (update) "updated" else "installed"}."
            } finally { withContext(Dispatchers.IO) { backup?.delete() } }
        } finally { withContext(Dispatchers.IO) { temp.delete() } }
    }

    fun installCatalog(entry: VanillaAddonCatalogEntry, update: Boolean = false) = operation {
        installCatalogWork(entry, update)
    }

    fun uninstall(addon: ForeverAddons.Addon) = operation {
        withContext(Dispatchers.IO) { ForeverAddons.Store(root).uninstall(addon.id) }
        val prefs = context.getSharedPreferences("vanilla_addon_sources", 0)
        val obj = JSONObject(prefs.getString("projects", "{}").orEmpty())
        val remove = obj.keys().asSequence().filter { key ->
            val folders = obj.getJSONObject(key).getJSONArray("folders")
            (0 until folders.length()).any { addon.folders.contains(folders.getString(it)) }
        }.toList()
        remove.forEach(obj::remove)
        prefs.edit().putString("projects", obj.toString()).apply()
        sources = loadSources()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::installUri) }
    LaunchedEffect(root) { refresh() }
    BackHandler { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false,
    )) {
        ControllerModalInput(onDismiss)
        Surface(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).frameBorder(), shape = WowForeverDialogStyle.shape,
            color = WowForeverDialogStyle.background, contentColor = Color(0xFFF1E8D2), tonalElevation = 8.dp) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                    Text("Vanilla 1.12 Addons", Modifier.weight(1f), color = VanillaGold,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !busy, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Import ZIP") }
                    if (!ControllerNavigation.isController) TextButton(onClick = onDismiss,
                        modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Close") }
                }
                androidx.compose.material3.HorizontalDivider(color = WowForeverDialogStyle.border)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Installed · ${File(root, "Interface/AddOns").absolutePath}", color = VanillaMuted,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    message?.let { Text(it, color = VanillaGold, style = MaterialTheme.typography.bodySmall) }
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = VanillaGold, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp)); Text("Processing addon…", color = VanillaGold)
                    }
                    addons.forEach { addon ->
                        Column(Modifier.fillMaxWidth().background(VanillaCard, RoundedCornerShape(10.dp)).padding(12.dp)) {
                            Text(addon.title, color = VanillaGold, fontWeight = FontWeight.SemiBold)
                            Text("${addon.version ?: "Unknown version"} · ${addon.folders.joinToString()}",
                                color = VanillaMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (addon.manageable && addon.folders.none { it.equals("RealmDeckVanilla", true) }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (addon.enabled) "Enabled" else "Disabled", Modifier.weight(1f), color = VanillaMuted,
                                        style = MaterialTheme.typography.bodySmall)
                                    Switch(addon.enabled, enabled = !busy, onCheckedChange = { enabled -> operation {
                                        withContext(Dispatchers.IO) { ForeverAddons.Store(root).setEnabled(addon.id, enabled) }
                                    } }, colors = SwitchDefaults.colors(checkedThumbColor = VanillaInk, checkedTrackColor = VanillaGold))
                                    TextButton(enabled = !busy, onClick = { uninstall(addon) }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                                        colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Remove") }
                                }
                            } else Text("Manually managed folder", color = VanillaMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("OctoWoW catalog · ${catalog.size} addons", color = VanillaGold,
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(query, { query = it }, Modifier.weight(1f).background(VanillaCard, RoundedCornerShape(8.dp)).padding(10.dp),
                            singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                            decorationBox = { inner -> if (query.isEmpty()) Text("Search addons", color = VanillaMuted); inner() })
                        TextButton(onClick = { sortByStars = !sortByStars }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                            colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text(if (sortByStars) "Sort: stars" else "Sort: updated") }
                        TextButton(enabled = !busy, onClick = ::refresh, modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                            colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Refresh") }
                    }
                    val filtered = catalog.filter { it.name.contains(query, true) || it.description.contains(query, true) }
                        .sortedWith(if (sortByStars) compareByDescending<VanillaAddonCatalogEntry> { it.stars ?: -1 }.thenBy { it.name.lowercase() }
                            else compareByDescending<VanillaAddonCatalogEntry> { it.lastUpdated.orEmpty() }.thenBy { it.name.lowercase() })
                    filtered.forEach { entry ->
                        val installedSource = sources[entry.git]
                        val installed = installedSource != null && addons.any { addon -> installedSource.folders.any(addon.folders::contains) }
                        val currentCommit = installedSource?.commit
                        val changed = installed && currentCommit != null && entry in catalog && rememberCommit(entry, currentCommit)
                        Column(Modifier.fillMaxWidth().background(VanillaCard, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(entry.name, color = VanillaGold, fontWeight = FontWeight.SemiBold)
                            Text(entry.description.ifBlank { entry.toc?.optString("Notes").orEmpty() }.ifBlank { "Vanilla addon repository" },
                                color = Color(0xFFE8DFC9), style = MaterialTheme.typography.bodySmall)
                            Text("${entry.stars?.let { "$it stars · " }.orEmpty()}Updated ${entry.lastUpdated ?: "unknown"} · ${entry.branch}",
                                color = VanillaMuted, style = MaterialTheme.typography.labelSmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { runCatching { uriHandler.openUri(entry.projectUrl) } },
                                    modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = VanillaGold)) { Text("Project") }
                                Spacer(Modifier.weight(1f))
                                Button(enabled = !busy && (!installed || changed), onClick = { installCatalog(entry, installed) }, modifier = Modifier.focusHighlight(ButtonDefaults.shape),
                                    colors = ButtonDefaults.buttonColors(containerColor = VanillaGold, contentColor = VanillaInk)) {
                                    Text(if (installed) if (changed) "Update" else "Installed" else "Install")
                                }
                            }
                        }
                    }
                    val updateEntries = catalog.filter { entry ->
                        val source = sources[entry.git]
                        val installed = source != null && addons.any { addon -> source.folders.any(addon.folders::contains) }
                        installed
                    }.filter { entry ->
                        val stored = sources[entry.git]?.commit
                        stored != null && rememberCommit(entry, stored)
                    }
                    if (updateEntries.isNotEmpty()) Button(enabled = !busy, onClick = {
                        operation { updateEntries.forEach { entry -> installCatalogWork(entry, true) } }
                    }, modifier = Modifier.focusHighlight(ButtonDefaults.shape),
                        colors = ButtonDefaults.buttonColors(containerColor = VanillaGold, contentColor = VanillaInk)) { Text("Update all (${updateEntries.size})") }
                    if (catalog.isEmpty() && !busy) Text("No catalog loaded.", color = VanillaMuted)
                }
                ControllerNavigationLegend()
            }
        }
    }
}

@Composable
private fun rememberCommit(entry: VanillaAddonCatalogEntry, commit: String): Boolean {
    var changed by remember(entry.git, entry.branch, commit) { mutableStateOf(false) }
    LaunchedEffect(entry.git, entry.branch, commit) {
        changed = withContext(Dispatchers.IO) { runCatching { vanillaGitCommit(entry) != commit }.getOrDefault(false) }
    }
    return changed
}

private fun rejectInternalAddon(zip: File) {
    ZipFile(zip).use { archive ->
        if (archive.entries().asSequence().any { it.name.substringBefore('/').equals("RealmDeckVanilla", ignoreCase = true) }) {
            throw IOException("RealmDeckVanilla is an internal addon and cannot be replaced.")
        }
    }
}

private fun backupVanillaAddon(root: File, addon: ForeverAddons.Addon, cacheDir: File): File {
    val backup = File.createTempFile("vanilla-addon-backup-", ".zip", cacheDir)
    try {
        ZipOutputStream(backup.outputStream().buffered()).use { zip ->
            val base = File(root, if (addon.enabled) "Interface/AddOns" else "Interface/.forever-addons/disabled")
            addon.folders.forEach { folder ->
                val source = File(base, folder).toPath()
                Files.walk(source).use { paths ->
                    paths.filter { Files.isRegularFile(it) }.forEach { path ->
                        val name = source.relativize(path).toString().replace(File.separatorChar, '/')
                        zip.putNextEntry(java.util.zip.ZipEntry("$folder/$name"))
                        Files.newInputStream(path).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        }
        return backup
    } catch (failure: Exception) {
        backup.delete()
        throw failure
    }
}
