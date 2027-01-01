package app.gamenative.ui.screen.wow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import app.gamenative.ui.screen.wow.addons.VanillaAddonsScreen
import app.gamenative.BuildConfig
import app.gamenative.ui.component.focusHighlight
import app.gamenative.utils.AppUpdater
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.utils.StorageUtils
import app.gamenative.utils.renderReleaseNotes
import java.io.File
import app.gamenative.R
import app.gamenative.VanillaLaunchDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Composable
fun RealmDeckVanillaScreen(onLaunch: (String) -> Unit) {
    val style = WowForeverDialogStyle
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = style.gold, onPrimary = style.ink,
            secondary = style.gold, secondaryContainer = style.gold, onSecondaryContainer = style.ink,
            surface = style.background, surfaceContainer = style.background, surfaceContainerHigh = style.background,
            surfaceTint = style.gold, onSurface = style.muted, onSurfaceVariant = style.muted,
            outline = style.border, outlineVariant = style.border.copy(alpha = 0.5f),
        ),
    ) { VanillaLauncher(onLaunch) }
}

@Composable
private fun VanillaLauncher(onLaunch: (String) -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val settings = remember { context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE) }
    val download by VanillaDownloadService.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var gamePath by remember {
        val legacy = File(context.getExternalFilesDir(null), "OctoWoW")
        val saved = settings.getString("game_path", null)
        mutableStateOf(saved?.takeUnless { it == legacy.absolutePath && !File(legacy, "WoW.exe").isFile }
            ?: legacy.absolutePath.takeIf { File(legacy, "WoW.exe").isFile }.orEmpty())
    }
    var status by remember { mutableStateOf("") }
    var launching by remember { mutableStateOf(false) }
    var showAutoLogin by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAddons by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var checkingUpdate by remember { mutableStateOf(true) }
    var showUpdate by remember { mutableStateOf(false) }
    var onlinePlayers by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            onlinePlayers = OctoWowStatus.fetchPlayers()
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) {
        availableUpdate = AppUpdater.checkResult(vanilla = true).release
        checkingUpdate = false
        showUpdate = availableUpdate != null && !showSettings && !launching
    }
    var background by remember { mutableStateOf(LauncherBackground.fromPreference(settings.getString("launcher_background", null))) }
    var quality by remember { mutableStateOf(settings.getString("graphics_quality", "client")) }
    var camera by remember { mutableStateOf(settings.getFloat("camera_zoom", 15f)) }
    var customCamera by remember { mutableStateOf(settings.contains("camera_zoom")) }
    var cameraSensitivity by remember {
        mutableIntStateOf(settings.getInt(CAMERA_SENSITIVITY_PERCENT, DEFAULT_CAMERA_SENSITIVITY_PERCENT).coerceIn(25, 200))
    }
    var chat by remember { mutableStateOf(settings.getBoolean("chat_enabled", true)) }
    var fpsLimitEnabled by remember { mutableStateOf(settings.getBoolean(VANILLA_FPS_LIMIT_ENABLED, true)) }
    var overlay by remember { mutableStateOf(settings.getString("overlay_access", "gesture")) }
    val adrenoDevice = remember { WowGraphicsProfile.isAdrenoDevice(context) }
    val recommendedDriver = remember { WowGraphicsProfile.recommendedDriver(context) }
    val gpuDriverOptions = remember(adrenoDevice) { WowGraphicsProfile.gpuDriverOptions(adrenoDevice) }
    var gpuDriver by remember {
        val saved = WowGraphicsProfile.normalizedGpuDriverSelection(
            settings.getString(WowGraphicsProfile.GPU_DRIVER_PREFERENCE, null),
            if (adrenoDevice) null else settings.getString("panvk_driver", null),
            adrenoDevice,
        )
        mutableStateOf(gpuDriverOptions.firstOrNull { it.driver == saved } ?: gpuDriverOptions.first())
    }
    var resolution by remember {
        val saved = context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE).getString("resolution", null)
        mutableStateOf(VanillaRenderResolution.entries.firstOrNull { it.name == saved } ?: VanillaRenderResolution.HD)
    }
    var renderScalePercent by remember {
        mutableIntStateOf(context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE).getInt(RENDER_SCALE_PERCENT, DEFAULT_RENDER_SCALE_PERCENT).coerceIn(33, 200))
    }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var hasAutoLogin by remember { mutableStateOf(BattleNetSignIn.loadVanilla(context) != null) }
    var launchAfterDownload by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { launchAfterDownload = false }
    var downloadAfterPick by rememberSaveable { mutableStateOf(false) }
    fun fittedSize() = if (resolution.fitWindow) {
        fitScreenSizeToWindow(context, resolution.size, minAspect = if (BuildConfig.VANILLA_CLIENT) 4f / 3f else 0f)
    } else {
        resolution.size
    }
    fun play() {
        if (VanillaDownloadService.state.value.running) return
        val selectedPath = gamePath
        status = ""
        launching = true
        if (BuildConfig.VANILLA_CLIENT) {
            VanillaLaunchDiagnostics.begin(
                mapOf(
                    "screen_size" to resolution.size,
                    "render_scale_percent" to renderScalePercent,
                    "model" to android.os.Build.MODEL,
                ),
            )
        }
        scope.launch {
            try {
                val screenSize = fittedSize()
                if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.breadcrumb("display_configuration_ready")
                val id = withContext(Dispatchers.IO) {
                    prepareVanillaLaunch(context, selectedPath, if (gpuDriver.automatic) WowGraphicsProfile.savedGpuDriver(context) else gpuDriver.driver, screenSize, renderScalePercent) {
                        status = it
                        if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.breadcrumb("component_preparation", "in_progress")
                    }
                }
                if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.breadcrumb("launch_ready")
                if (lifecycle.currentState == Lifecycle.State.RESUMED) {
                    onLaunch(id)
                } else {
                    if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.dismiss()
                    launching = false
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) {
                    if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.dismiss()
                    launching = false
                    throw error
                }
                if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.preparationFailed(error)
                status = error.message ?: context.getString(R.string.vanilla_launch_failed)
                launching = false
            }
        }
    }
    LaunchedEffect(download.running) {
        if (!download.running && launchAfterDownload) {
            launchAfterDownload = false
            if (download.completed && download.path == gamePath && lifecycle.currentState == Lifecycle.State.RESUMED && !showSettings && !showAddons && !showAutoLogin) play()
        }
    }
    LaunchedEffect(gamePath) {
        if (gamePath.isBlank() || !File(gamePath, "WoW.exe").isFile || VanillaDownloadService.state.value.running || launching) return@LaunchedEffect
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        val selectedPath = gamePath
        val pending = runCatching { withContext(Dispatchers.IO) { vanillaUpdatePending(context, File(selectedPath)) } }.getOrNull()
        if (pending == true && gamePath == selectedPath && !launching && lifecycle.currentState == Lifecycle.State.RESUMED && !VanillaDownloadService.state.value.running) {
            VanillaDownloadService.start(context, selectedPath)
        }
    }
    fun startDownload() {
        if (gamePath.isBlank() || download.running) return
        status = ""
        launchAfterDownload = true
        VanillaDownloadService.start(context, gamePath)
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { startDownload() }
    fun useFolder() {
        val folder = File(gamePath)
        when {
            !StorageUtils.hasStoragePermission(context, gamePath) -> status = "Grant storage access and try again."
            !folder.isDirectory || !folder.canWrite() -> status = "Choose a writable folder using FILES."
            File(folder, "WoW.exe").isFile -> play()
            android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else -> startDownload()
        }
    }
    val storageAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { useFolder() }
    val legacyAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { useFolder() }
    fun continueWithFolder() {
        if (StorageUtils.hasStoragePermission(context, gamePath)) useFolder()
        else if (android.os.Build.VERSION.SDK_INT < 30) legacyAccess.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else {
            try {
                storageAccess.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${context.packageName}")))
            } catch (_: android.content.ActivityNotFoundException) {
                StorageUtils.requestManageExternalStoragePermission(context)
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = StorageUtils.getPathFromTreeUri(context, uri)
        if (uri.authority != "com.android.externalstorage.documents" || path == null || !File(path).isAbsolute) {
            status = "Choose a folder on this device or an SD card."
            return@rememberLauncherForActivityResult
        }
        gamePath = path
        settings.edit().putString("game_path", path).apply()
        status = ""
        if (downloadAfterPick) continueWithFolder()
    }
    fun chooseFolder(start: Boolean = false) {
        if (download.running || launching) return
        downloadAfterPick = start
        folderPicker.launch(null)
    }
    val busy = launching || download.running
    val progress = if (download.running) download.message else status.ifEmpty { download.message.takeIf { download.path == gamePath }.orEmpty() }
    val panel = Color(0xD9161A1D)
    val gold = Color(0xFFC69A48)
    val bronze = Color(0xFF8A5728)
    WowLauncherPresentation(
        backgroundRes = background.drawableRes,
        header = {
                Text("REALMDECK", color = Color(0xFFF3E6C8), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, fontSize = 14.sp)
                Spacer(Modifier.width(10.dp))
                Text("VANILLA", color = gold, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { if (gamePath.isBlank()) chooseFolder() else showAddons = true }) { Text("ADDONS", color = gold) }
                Spacer(Modifier.width(12.dp))
                TextButton(onClick = { uriHandler.openUri("https://octowow.st/") }) {
                    Text("OCTOWOW ↗", color = gold, fontFamily = FontFamily.Serif, letterSpacing = 1.5.sp, fontSize = 11.sp)
                }
        },
        content = { compact, contentWidth, quickWidth ->
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Bottom) {
                Column(Modifier.width(contentWidth).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    Text("WORLD OF WARCRAFT", color = gold, fontFamily = FontFamily.Serif, letterSpacing = 2.sp, fontSize = 12.sp)
                    Text(stringResource(R.string.vanilla_title), color = Color(0xFFFFF0D0), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = if (compact) 25.sp else 32.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("OctoWoW · Vanilla", color = Color(0xFFF1E7D5), fontFamily = FontFamily.Serif, fontSize = 15.sp)
                    Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                    Row(Modifier.fillMaxWidth().height(36.dp).border(1.dp, gold, RoundedCornerShape(4.dp)).background(panel).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("●", color = Color(0xFF85D54A), fontSize = 12.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (launching) status.ifEmpty { "Preparing OctoWoW…" } else "OctoWoW · Vanilla · ${onlinePlayers?.let { "$it online" } ?: "—"}", Modifier.weight(1f), color = Color(0xFFE4D5B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().height(36.dp).border(1.dp, gold, RoundedCornerShape(5.dp)).background(panel).clickable {
                        val saved = BattleNetSignIn.loadVanilla(context)
                        account = saved?.account.orEmpty()
                        password = saved?.password.orEmpty()
                        showAutoLogin = true
                    }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("AUTOLOGIN", color = gold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text(if (hasAutoLogin) "Configured" else "Configure", Modifier.weight(1f), color = Color(0xFFF1E7D5), fontSize = 10.sp)
                        Text("›", color = gold, fontSize = 18.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    WowLauncherActionRow(
                        primaryLabel = when {
                            launching -> status.ifEmpty { "Preparing…" }
                            download.running -> "DOWNLOADING"
                            gamePath.isBlank() || !File(gamePath, "WoW.exe").isFile -> "DOWNLOAD"
                            else -> stringResource(R.string.vanilla_play)
                        },
                        primaryEnabled = !busy,
                        onPrimary = {
                            if (gamePath.isBlank()) chooseFolder(start = true) else continueWithFolder()
                        },
                        filesLabel = "FILES", onFiles = { chooseFolder() }, primaryIcon = Icons.Default.PlayArrow,
                    )
                    if (progress.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(progress, color = if (busy) gold else Color(0xFFF1E7D5), fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
                }
                Column(Modifier.width(quickWidth)) { WowLauncherSettingsButton { showSettings = true } }
            }
        },
        footer = {
                Text("RealmDeck Vanilla  |  OctoWoW", Modifier.weight(1f), color = Color(0xFFE9DCC6), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(
                    onClick = { showFeedback = true },
                    modifier = Modifier.height(30.dp).focusHighlight(ButtonDefaults.textShape),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) { Text(stringResource(R.string.feedback_button), color = Color(0xFFF1E7D5), fontSize = 11.sp) }
        },
    )
    if (showAddons) VanillaAddonsScreen(gamePath) { showAddons = false }
    if (showFeedback) FeedbackIssueDialog(context = context, onDismiss = { showFeedback = false })
    if (showUpdate && !busy && !showAddons && !showAutoLogin && !showSettings) {
        AlertDialog(
            onDismissRequest = { showUpdate = false },
            title = { Text("RealmDeck Vanilla ${availableUpdate?.version} is available") },
            text = {
                Column {
                    availableUpdate?.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                        Text(
                            text = remember(notes) { renderReleaseNotes(notes) },
                            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    VanillaUpdates(availableUpdate, false) { availableUpdate = it }
                }
            },
            confirmButton = { TextButton(onClick = { showUpdate = false }) { Text("Later") } },
        )
    }
    if (showAutoLogin) {
        AlertDialog(
            onDismissRequest = { showAutoLogin = false },
            title = { Text("OctoWoW Auto Login") },
            text = {
                Column {
                    OutlinedTextField(account, { account = it }, label = { Text("Account") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = account.isNotBlank() && password.isNotEmpty(),
                    onClick = {
                        BattleNetSignIn.saveVanilla(context, BattleNetSignIn.VanillaLogin(account.trim(), password))
                        hasAutoLogin = true
                        showAutoLogin = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (hasAutoLogin) {
                        TextButton(onClick = {
                            BattleNetSignIn.forgetVanilla(context)
                            hasAutoLogin = false
                            account = ""
                            password = ""
                            showAutoLogin = false
                        }) { Text("Remove") }
                    }
                    TextButton(onClick = { showAutoLogin = false }) { Text("Cancel") }
                }
            },
        )
    }
    if (showSettings) Dialog(onDismissRequest = { showSettings = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WowLauncherSettingsContent(
            onDismiss = { showSettings = false },
            gameSettings = {
                Text("Graphics", color = gold, fontWeight = FontWeight.Bold)
                WowRenderScaleControl(renderScalePercent, !launching) { percent ->
                    renderScalePercent = percent
                    context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
                        .edit().putInt(RENDER_SCALE_PERCENT, percent).apply()
                }
                val baseSize = fittedSize()
                Text("Effective: ${scaledRenderResolution(baseSize, renderScalePercent)} · also scales the UI", color = Color.White, fontSize = 11.sp)
                val family = if (adrenoDevice) "Adreno" else "Mali"
                WowGpuDriverControl(family, gpuDriverOptions, gpuDriver, recommendedDriver, !launching) {
                    gpuDriver = it
                    WowGraphicsProfile.saveGpuDriver(context, it.driver.takeUnless { _ -> it.automatic })
                }
                WowResolutionControl(resolution, !launching) {
                    resolution = it
                    context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
                        .edit().putString("resolution", it.name).apply()
                }
                VanillaChoice("Graphics quality", quality, mapOf("client" to "Client", "low" to "Low", "medium" to "Medium", "high" to "High")) {
                    quality = it
                    settings.edit().putString("graphics_quality", it).apply()
                }
                Text("Camera distance: ${if (customCamera) camera.roundToInt().toString() else "Client default"}", color = gold)
                Slider(value = camera, valueRange = 1f..50f, onValueChange = {
                    camera = it.roundToInt().toFloat()
                    customCamera = true
                    settings.edit().putFloat("camera_zoom", camera).apply()
                })
                WowCameraSensitivityControl(cameraSensitivity, !launching) { percent ->
                    cameraSensitivity = percent
                    settings.edit().putInt(CAMERA_SENSITIVITY_PERCENT, percent).apply()
                }
                Text("Changes apply when the game starts.", fontSize = 11.sp)
            },
            appSettings = {
                Text("Vanilla Client", color = gold, fontWeight = FontWeight.Bold)
                Text("Folder: ${gamePath.ifBlank { "Not selected" }}", color = Color.White, fontSize = 12.sp)
                OutlinedButton(enabled = !busy, onClick = { chooseFolder() }) { Text("Choose folder") }
                OutlinedButton(onClick = {
                    val saved = BattleNetSignIn.loadVanilla(context)
                    account = saved?.account.orEmpty()
                    password = saved?.password.orEmpty()
                    showAutoLogin = true
                }) { Text(if (hasAutoLogin) "Configure auto login" else "Add auto login") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Chat", Modifier.weight(1f), color = gold)
                    Switch(checked = chat, onCheckedChange = {
                        chat = it
                        settings.edit().putBoolean("chat_enabled", it).apply()
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("60 FPS limit", color = gold)
                        Text("Disable to measure performance without the frame-rate cap.", color = Color.White, fontSize = 11.sp)
                    }
                    Switch(checked = fpsLimitEnabled, onCheckedChange = {
                        fpsLimitEnabled = it
                        settings.edit().putBoolean(VANILLA_FPS_LIMIT_ENABLED, it).apply()
                    })
                }
                VanillaChoice("Overlay access", overlay, mapOf("gesture" to "Gesture", "button" to "Button")) {
                    overlay = it
                    settings.edit().putString("overlay_access", it).apply()
                }
                VanillaChoice("Background", background.preferenceValue, LauncherBackground.entries.associate {
                    it.preferenceValue to when (it) {
                        LauncherBackground.ORIGINAL -> "Original"
                        LauncherBackground.ORGRIMMAR -> "Orgrimmar"
                        LauncherBackground.STORMWIND -> "Stormwind"
                        LauncherBackground.BOOTY_BAY -> "Booty Bay"
                    }
                }) {
                    background = LauncherBackground.fromPreference(it)
                    settings.edit().putString("launcher_background", it).apply()
                }
                VanillaUpdates(availableUpdate, checkingUpdate) { availableUpdate = it }
            },
        )
    }
}

@Composable
private fun VanillaChoice(label: String, current: String?, choices: Map<String, String>, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$label: ${choices[current]} ▾") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (key, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { select(key); expanded = false })
            }
        }
    }
}

@Composable
private fun VanillaUpdates(release: AppUpdater.Release?, checking: Boolean, onRelease: (AppUpdater.Release?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Text("RealmDeck Vanilla · ${BuildConfig.VERSION_NAME}", fontSize = 12.sp)
    OutlinedButton(enabled = !busy && !checking, onClick = {
        val target = release
        busy = true
        scope.launch {
            try {
                if (target == null) {
                    message = "Checking for updates…"
                    val result = AppUpdater.checkResult(vanilla = true)
                    onRelease(result.release)
                    message = when {
                        result.failed -> "Couldn't check for the latest version."
                        result.release == null -> "No Vanilla update is available in the latest release."
                        else -> "Version ${result.release.version} available."
                    }
                } else if (!AppUpdater.canInstall(context)) {
                    message = "Tap Update again after granting permission."
                    AppUpdater.openInstallPermissionSettings(context)
                } else {
                    val apk = AppUpdater.download(context, target) { message = "Downloading ${(it * 100).roundToInt()}%" }
                    val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
                    if (info?.packageName == context.packageName) {
                        message = ""
                        AppUpdater.install(context, apk)
                    } else message = "The downloaded APK is not RealmDeck Vanilla."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Couldn't complete the update."
            } finally { busy = false }
        }
    }) { Text(if (checking) "Checking for updates…" else if (release == null) "Check for updates" else "Update Vanilla") }
    if (message.isNotEmpty()) Text(message, fontSize = 12.sp)
}
