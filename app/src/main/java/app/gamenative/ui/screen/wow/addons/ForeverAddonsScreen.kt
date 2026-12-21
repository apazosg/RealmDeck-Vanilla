package app.gamenative.ui.screen.wow.addons

import app.gamenative.R
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import app.gamenative.ui.component.ControllerModalInput
import app.gamenative.ui.component.ControllerNavigationLegend
import app.gamenative.ui.component.ControllerNavigation
import app.gamenative.ui.component.controllerTextInput
import app.gamenative.ui.component.NoExtractOutlinedTextField as OutlinedTextField
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import app.gamenative.ui.component.focusHighlight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val AddonsGold = WowForeverDialogStyle.gold
private val AddonsInk = WowForeverDialogStyle.ink
private val AddonsCard = WowForeverDialogStyle.panel
private val AddonsMuted = WowForeverDialogStyle.muted

@Composable
internal fun ForeverAddonsScreen(gamePath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val service = remember(context, gamePath) { ForeverAddonsService(context, gamePath) }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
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
    var updateResult by remember { mutableStateOf<ForeverAddonsService.UpdateResult?>(null) }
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
            busy = true; operationError = null; updateResult = null; progress = ""
            try { action(); inventory = service.inventory(); inventoryError = null }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Throwable) {
                operationError = service.message(failure)
                runCatching { inventory = service.inventory(); inventoryError = null }
                    .onFailure { inventoryError = service.message(it) }
            } finally { progress = ""; busy = false }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) operate {
            service.installLocal(uri) { progress = it }
            tab = 0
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
    fun submitSearch() {
        keyboardController?.hide()
        focusManager.clearFocus()
        searchAt(0)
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
        ControllerModalInput(onDismiss)
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).frameBorder(),
            shape = WowForeverDialogStyle.shape, color = WowForeverDialogStyle.background,
            contentColor = Color(0xFFF1E8D2), tonalElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 38.dp)) {
                    Text(stringResource(R.string.addons_title), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, color = AddonsGold, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { importPicker.launch(arrayOf("*/*")) }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 40.dp).focusHighlight(ButtonDefaults.textShape),
                        colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                        Text(stringResource(R.string.addons_import))
                    }
                    if (!ControllerNavigation.isController) {
                        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 40.dp).focusHighlight(ButtonDefaults.textShape),
                            colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                            Text(stringResource(R.string.addons_close))
                        }
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = WowForeverDialogStyle.border)
                Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.addons_installed, R.string.addons_search).forEachIndexed { index, label ->
                        Button(onClick = { tab = index }, modifier = Modifier.weight(1f).height(36.dp).focusHighlight(RoundedCornerShape(5.dp)),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(5.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (tab == index) AddonsGold else AddonsCard,
                                contentColor = if (tab == index) AddonsInk else AddonsMuted,
                            )) { Text(stringResource(label), style = MaterialTheme.typography.labelLarge) }
                    }
                }
                if (tab == 0) {
                    Button(
                        enabled = !busy,
                        onClick = { operate { updateResult = service.updateAll { progress = it } } },
                        modifier = Modifier.heightIn(min = 40.dp).focusHighlight(ButtonDefaults.shape),
                        colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk),
                    ) { Text(stringResource(R.string.addons_update_all)) }
                } else {
                    Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(R.string.addons_curseforge, R.string.addons_wowup).forEachIndexed { index, label ->
                            val selected = hubSelected == (index == 1)
                            Button(onClick = {
                                hubSelected = index == 1; page = null; hubResults = null; searchError = null
                            }, enabled = !busy, modifier = Modifier.height(42.dp).focusHighlight(RoundedCornerShape(5.dp)),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                 shape = RoundedCornerShape(5.dp), colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) Color(0xFF554522) else AddonsCard,
                                    contentColor = if (selected) AddonsGold else AddonsMuted,
                                    disabledContainerColor = AddonsCard, disabledContentColor = AddonsMuted,
                                )) { Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        }
                        OutlinedTextField(value = query, onValueChange = { query = it.take(100) },
                             readOnly = ControllerNavigation.isController,
                            placeholder = { Text(stringResource(R.string.addons_query), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                             singleLine = true, enabled = !busy, modifier = Modifier.weight(1f).height(54.dp)
                                 .controllerTextInput(query, { query = it.take(100) }, onDone = { submitSearch() }),
                             keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search,
                                 showKeyboardOnFocus = !ControllerNavigation.isController),
                            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AddonsGold, unfocusedBorderColor = Color(0xFF625A49),
                                focusedLabelColor = AddonsGold, cursorColor = AddonsGold,
                                focusedTextColor = Color(0xFFF1E8D2), unfocusedTextColor = Color(0xFFF1E8D2),
                                focusedPlaceholderColor = AddonsMuted, unfocusedPlaceholderColor = AddonsMuted,
                                disabledTextColor = AddonsMuted,
                            ))
                        Button(enabled = !busy && query.isNotBlank(), onClick = { submitSearch() },
                            modifier = Modifier.height(42.dp).focusHighlight(RoundedCornerShape(9.dp)), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                            shape = RoundedCornerShape(9.dp), colors = ButtonDefaults.buttonColors(
                                containerColor = AddonsGold, contentColor = AddonsInk,
                                disabledContainerColor = Color(0xFF514A3B), disabledContentColor = AddonsMuted,
                            )) { Text(stringResource(R.string.addons_search_button), style = MaterialTheme.typography.labelLarge) }
                    }
                }
                if (busy) Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        .background(AddonsCard, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(color = AddonsGold, trackColor = AddonsCard, modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                    Text(progress.ifBlank { stringResource(R.string.addons_working) }, style = MaterialTheme.typography.bodySmall,
                        color = AddonsGold)
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    operationError?.let { Notice(it, true) }
                    if (tab == 0) {
                        inventoryError?.let { Notice(it, true) }
                        updateResult?.let { result ->
                            if (result.updated > 0) {
                                Notice(pluralStringResource(R.plurals.addons_updated_count, result.updated, result.updated))
                            } else if (result.failures.isEmpty()) {
                                Notice(stringResource(R.string.addons_up_to_date))
                            }
                            result.failures.forEach { failure ->
                                Notice("${failure.addon.title}: ${failure.reason}", error = true)
                            }
                        }
                        inventory?.let { local ->
                            Text(stringResource(R.string.addons_destination, local.destination), color = AddonsMuted,
                                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (local.addons.isEmpty()) Notice(stringResource(R.string.addons_empty_installed))
                            local.addons.forEach { addon ->
                                AddonRow(addon, !busy,
                                    onToggle = { value -> operate { service.setEnabled(addon, value) } },
                                    onUninstall = { operate { service.uninstall(addon) } })
                            }
                        }
                        TextButton(enabled = !busy, onClick = { refresh() }, modifier = Modifier.heightIn(min = 38.dp).focusHighlight(ButtonDefaults.textShape),
                            colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                            Text(stringResource(R.string.addons_refresh))
                        }
                    } else {
                        searchError?.let { Notice(it, true) }
                        page?.let { results ->
                            if (results.projects.isEmpty()) Notice(stringResource(R.string.addons_no_results))
                            results.projects.forEach { project ->
                                ProjectRow(project, !busy,
                                    installed = inventory?.addons?.any { it.source == "curseforge" && it.projectId == project.id } == true,
                                    onInstall = { operate { service.install(project) { progress = it } } },
                                    onLink = { runCatching { uriHandler.openUri(project.websiteUrl) } })
                            }
                            results.nextIndex?.let { next ->
                                TextButton(enabled = !busy, onClick = { searchAt(next) },
                                    modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                                    colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                                    Text(stringResource(R.string.addons_next_page))
                                }
                            }
                        }
                        hubResults?.let { results ->
                            if (results.isEmpty()) Notice(stringResource(R.string.addons_no_results))
                            results.forEach { project ->
                                HubProjectRow(project, !busy,
                                    installed = inventory?.addons?.any { it.source == "wowup" && it.projectId == project.id } == true,
                                    onInstall = { operate { service.installHub(project) { progress = it } } },
                                    onLink = { runCatching { uriHandler.openUri(project.repository) } })
                            }
                        }
                    }
                }
                ControllerNavigationLegend()
            }
        }
    }
}

@Composable
private fun AddonRow(addon: ForeverAddons.Addon, enabled: Boolean, onToggle: (Boolean) -> Unit, onUninstall: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(AddonsCard, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        val bundledTitle = when (addon.id) {
            "folder:ForeverGo" -> "Realmdeck Go"
            "folder:ForeverGo_Touch" -> "Realmdeck Go Touch"
            "folder:ForeverGo_Controller" -> "Realmdeck Go Controller"
            else -> null
        }
        val version = addon.version ?: stringResource(R.string.addons_unknown_version)
        Text(bundledTitle ?: addon.title, color = AddonsGold, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (bundledTitle != null) version else "$version · ${addon.folders.joinToString()}",
            style = MaterialTheme.typography.bodySmall, color = AddonsMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (addon.manageable) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
            Text(stringResource(if (addon.enabled) R.string.addons_enabled else R.string.addons_disabled),
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(checked = addon.enabled, onCheckedChange = onToggle, enabled = enabled,
                modifier = Modifier.focusHighlight(RoundedCornerShape(50)),
                colors = SwitchDefaults.colors(checkedThumbColor = AddonsInk, checkedTrackColor = AddonsGold,
                    uncheckedThumbColor = AddonsMuted, uncheckedTrackColor = Color(0xFF49453D),
                    uncheckedBorderColor = Color(0xFF77705F), disabledCheckedTrackColor = Color(0xFF75633A)))
            TextButton(enabled = enabled, onClick = onUninstall, modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                Text(stringResource(R.string.addons_uninstall))
            }
        } else Text(stringResource(R.string.addons_manual_folder), color = AddonsGold, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProjectRow(project: ForeverAddonsApi.Project, enabled: Boolean, installed: Boolean, onInstall: () -> Unit, onLink: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(AddonsCard, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(project.name, color = AddonsGold, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        if (project.authors.isNotEmpty()) Text(stringResource(R.string.addons_authors, project.authors.joinToString()),
            style = MaterialTheme.typography.labelSmall, color = AddonsMuted)
        if (project.summary.isNotBlank()) Text(project.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2,
            overflow = TextOverflow.Ellipsis, color = Color(0xFFE8DFC9))
        ProjectStats(project.downloadCount, project.updatedAt, project.rating)
        if (!project.canAutoInstall && !installed) Text(stringResource(R.string.addons_manual_download_help),
            style = MaterialTheme.typography.bodySmall, color = AddonsMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = project.websiteUrl.isNotBlank(), onClick = onLink,
                modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                Text(stringResource(R.string.addons_project_page), style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.weight(1f))
            if (project.canAutoInstall || installed) {
                Button(enabled = enabled && !installed, onClick = onInstall, modifier = Modifier.heightIn(min = 36.dp).focusHighlight(ButtonDefaults.shape),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk,
                        disabledContainerColor = Color(0xFF514A3B), disabledContentColor = AddonsMuted)) {
                    Text(stringResource(if (installed) R.string.addons_already_installed else R.string.addons_install))
                }
            } else {
                TextButton(enabled = project.websiteUrl.isNotBlank(), onClick = onLink,
                    modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                    colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                    Text(stringResource(R.string.addons_download_curseforge), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun HubProjectRow(project: ForeverWowUpApi.Project, enabled: Boolean, installed: Boolean, onInstall: () -> Unit, onLink: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(AddonsCard, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(project.name, color = AddonsGold, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.addons_author, project.author), style = MaterialTheme.typography.labelSmall, color = AddonsMuted)
        ProjectStats(project.downloadCount, project.updatedAt, project.rating)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onLink, modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = AddonsGold)) {
                Text(stringResource(R.string.addons_project_page), style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.weight(1f))
            Button(enabled = enabled && !installed, onClick = onInstall, modifier = Modifier.heightIn(min = 36.dp).focusHighlight(ButtonDefaults.shape),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AddonsGold, contentColor = AddonsInk,
                    disabledContainerColor = Color(0xFF514A3B), disabledContentColor = AddonsMuted)) {
                Text(stringResource(if (installed) R.string.addons_already_installed else R.string.addons_install))
            }
        }
    }
}

@Composable
private fun ProjectStats(downloads: Long?, updatedAt: String?, rating: Double?) {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val values = buildList {
        downloads?.let { add(stringResource(R.string.addons_downloads, NumberFormat.getIntegerInstance(locale).format(it))) }
        updatedAt?.let { formatAddonDate(it, locale)?.let { formatted -> add(stringResource(R.string.addons_updated, formatted)) } }
        rating?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            add(stringResource(R.string.addons_rating, NumberFormat.getNumberInstance(locale).format(it)))
        }
    }
    if (values.isNotEmpty()) Text(values.joinToString("   ·   "), style = MaterialTheme.typography.labelSmall, color = AddonsGold,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private fun formatAddonDate(value: String, locale: java.util.Locale): String? = runCatching {
    val date = runCatching { Instant.parse(value).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
        .recoverCatching { OffsetDateTime.parse(value).toLocalDate() }
        .recoverCatching { LocalDate.parse(value) }.getOrThrow()
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)
}.getOrNull()

@Composable
private fun Notice(text: String, error: Boolean = false) {
    Text(text, color = if (error) MaterialTheme.colorScheme.error else Color(0xFFE8DFC9), style = MaterialTheme.typography.bodyMedium)
}
