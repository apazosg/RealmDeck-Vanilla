package app.gamenative.ui.screen.wow.addons

import app.gamenative.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val AddonsGold = Color(0xFFD6B45A)
private val AddonsInk = Color(0xFF191713)

@Composable
internal fun ForeverAddonsScreen(gamePath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val service = remember(context, gamePath) { ForeverAddonsService(context, gamePath) }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var tab by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var inventory by remember { mutableStateOf<ForeverAddonsService.Inventory?>(null) }
    var inventoryError by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var submittedQuery by remember { mutableStateOf("") }
    var page by remember { mutableStateOf<ForeverAddonsApi.Search?>(null) }
    var hubResults by remember { mutableStateOf<List<ForeverWowUpApi.Project>?>(null) }
    var hubSelected by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var operationError by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf("") }

    fun refresh() {
        scope.launch {
            busy = true; inventoryError = null
            try { inventory = service.inventory() }
            catch (failure: Throwable) { inventoryError = service.message(failure) }
            finally { busy = false }
        }
    }
    fun operate(action: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; operationError = null; progress = ""
            try { action(); inventory = service.inventory(); inventoryError = null }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Throwable) {
                operationError = service.message(failure)
                runCatching { inventory = service.inventory(); inventoryError = null }
                    .onFailure { inventoryError = service.message(it) }
            } finally { busy = false }
        }
    }
    fun searchAt(index: Int) {
        val text = if (index == 0) query.trim() else submittedQuery
        if (text.isEmpty()) { searchError = context.getString(R.string.addons_search_empty); return }
        if (index == 0) submittedQuery = text
        scope.launch {
            busy = true; searchError = null; operationError = null
            try {
                if (hubSelected) hubResults = service.searchHub(text)
                else page = service.search(text, index)
            } catch (failure: CancellationException) { throw failure }
            catch (failure: Throwable) { searchError = service.message(failure) }
            finally { busy = false }
        }
    }

    LaunchedEffect(service) {
        busy = true
        try { inventory = service.inventory() }
        catch (failure: Throwable) { inventoryError = service.message(failure) }
        finally { busy = false }
    }
    BackHandler { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false,
    )) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f),
            shape = RoundedCornerShape(18.dp), color = Color(0xFF211F1A),
            contentColor = Color(0xFFF1E8D2), tonalElevation = 8.dp,
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.addons_title), style = MaterialTheme.typography.headlineSmall,
                            color = AddonsGold, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.addons_subtitle), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.addons_close))
                    }
                }
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = AddonsGold) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.addons_installed)) })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.addons_search)) })
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    operationError?.let { Notice(it, true) }
                    if (tab == 0) {
                        inventoryError?.let { Notice(it, true) }
                        inventory?.let { local ->
                            Text(stringResource(R.string.addons_destination, local.destination), color = AddonsGold,
                                style = MaterialTheme.typography.bodySmall)
                            if (local.addons.isEmpty()) Notice(stringResource(R.string.addons_empty_installed))
                            local.addons.forEach { addon ->
                                AddonRow(addon, !busy,
                                    onToggle = { value -> operate { service.setEnabled(addon, value) } },
                                    onUninstall = { operate { service.uninstall(addon) } })
                            }
                        }
                        TextButton(enabled = !busy, onClick = { refresh() }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.addons_refresh))
                        }
                    } else {
                        Text(stringResource(R.string.addons_source), color = AddonsGold)
                        Row {
                            TextButton(enabled = !busy, onClick = {
                                hubSelected = false; page = null; hubResults = null; searchError = null
                            }) { Text(if (!hubSelected) "✓ ${stringResource(R.string.addons_curseforge)}" else stringResource(R.string.addons_curseforge)) }
                            TextButton(enabled = !busy, onClick = {
                                hubSelected = true; page = null; hubResults = null; searchError = null
                            }) { Text(if (hubSelected) "✓ ${stringResource(R.string.addons_wowup)}" else stringResource(R.string.addons_wowup)) }
                        }
                        OutlinedTextField(value = query, onValueChange = { query = it.take(100) },
                            label = { Text(stringResource(R.string.addons_query)) }, singleLine = true, enabled = !busy,
                            modifier = Modifier.fillMaxWidth())
                        Button(enabled = !busy && query.isNotBlank(), onClick = { searchAt(0) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk)) {
                            Text(stringResource(R.string.addons_search_button))
                        }
                        searchError?.let { Notice(it, true) }
                        page?.let { results ->
                            if (results.projects.isEmpty()) Notice(stringResource(R.string.addons_no_results))
                            results.projects.forEach { project ->
                                ProjectRow(project, !busy,
                                    onInstall = { operate { service.install(project) { progress = it } } },
                                    onLink = { runCatching { uriHandler.openUri(project.websiteUrl) } })
                            }
                            results.nextIndex?.let { next ->
                                TextButton(enabled = !busy, onClick = { searchAt(next) }) { Text(stringResource(R.string.addons_next_page)) }
                            }
                        }
                        hubResults?.let { results ->
                            if (results.isEmpty()) Notice(stringResource(R.string.addons_no_results))
                            results.forEach { project ->
                                HubProjectRow(project, !busy,
                                    onInstall = { operate { service.installHub(project) { progress = it } } },
                                    onLink = { runCatching { uriHandler.openUri(project.repository) } })
                            }
                        }
                    }
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    CircularProgressIndicator(color = AddonsGold, modifier = Modifier.height(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(progress.ifBlank { stringResource(R.string.addons_working) }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun AddonRow(addon: ForeverAddons.Addon, enabled: Boolean, onToggle: (Boolean) -> Unit, onUninstall: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF2B2923), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(addon.title, color = AddonsGold, fontWeight = FontWeight.SemiBold)
        Text("${addon.version ?: stringResource(R.string.addons_unknown_version)} · ${addon.folders.joinToString()}",
            style = MaterialTheme.typography.bodySmall)
        if (addon.manageable) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (addon.enabled) R.string.addons_enabled else R.string.addons_disabled), modifier = Modifier.weight(1f))
            Switch(checked = addon.enabled, onCheckedChange = onToggle, enabled = enabled)
            TextButton(enabled = enabled, onClick = onUninstall) { Text(stringResource(R.string.addons_uninstall)) }
        } else Text(stringResource(R.string.addons_manual_folder), color = AddonsGold, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProjectRow(project: ForeverAddonsApi.Project, enabled: Boolean, onInstall: () -> Unit, onLink: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF2B2923), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(project.name, color = AddonsGold, fontWeight = FontWeight.SemiBold)
        if (project.authors.isNotEmpty()) Text(stringResource(R.string.addons_authors, project.authors.joinToString()))
        if (project.summary.isNotBlank()) Text(project.summary, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = enabled && project.websiteUrl.isNotBlank(), onClick = onLink) { Text(stringResource(R.string.addons_project_page)) }
            Spacer(Modifier.weight(1f))
            Button(enabled = enabled, onClick = onInstall, colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk)) {
                Text(stringResource(R.string.addons_install))
            }
        }
    }
}

@Composable
private fun HubProjectRow(project: ForeverWowUpApi.Project, enabled: Boolean, onInstall: () -> Unit, onLink: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF2B2923), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(project.name, color = AddonsGold, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.addons_author, project.author))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = enabled, onClick = onLink) { Text(stringResource(R.string.addons_project_page)) }
            Spacer(Modifier.weight(1f))
            Button(enabled = enabled, onClick = onInstall, colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk)) {
                Text(stringResource(R.string.addons_install))
            }
        }
    }
}

@Composable
private fun Notice(text: String, error: Boolean = false) {
    Text(text, color = if (error) MaterialTheme.colorScheme.error else Color(0xFFE8DFC9), style = MaterialTheme.typography.bodyMedium)
}
