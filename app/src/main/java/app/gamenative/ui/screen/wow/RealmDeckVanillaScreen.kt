package app.gamenative.ui.screen.wow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.gamenative.BuildConfig
import app.gamenative.utils.AppUpdater
import app.gamenative.ui.screen.wow.addons.VanillaAddonsScreen
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import java.io.File
import app.gamenative.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val scope = rememberCoroutineScope()
    var gamePath by remember {
        mutableStateOf(
            context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
                .getString("game_path", File(context.getExternalFilesDir(null), "OctoWoW").absolutePath)
                ?: File(context.getExternalFilesDir(null), "OctoWoW").absolutePath,
        )
    }
    var status by remember { mutableStateOf("") }
    var launching by remember { mutableStateOf(false) }
    var showAutoLogin by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAddons by remember { mutableStateOf(false) }
    val settings = remember { context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE) }
    var background by remember { mutableStateOf(LauncherBackground.fromPreference(settings.getString("launcher_background", null))) }
    var quality by remember { mutableStateOf(settings.getString("graphics_quality", "client")) }
    var camera by remember { mutableStateOf(settings.getFloat("camera_zoom", 15f)) }
    var customCamera by remember { mutableStateOf(settings.contains("camera_zoom")) }
    var chat by remember { mutableStateOf(settings.getBoolean("chat_enabled", true)) }
    var overlay by remember { mutableStateOf(settings.getString("overlay_access", "gesture")) }
    var maliDriver by remember {
        mutableStateOf(WowGraphicsProfile.savedMaliDriver(context, "vanilla", WowGraphicsProfile.PANVK_DRIVER))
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
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = StorageUtils.getPathFromTreeUri(context, uri) ?: return@rememberLauncherForActivityResult
        gamePath = File(path).absolutePath
        context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
            .edit().putString("game_path", gamePath).apply()
        status = ""
    }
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
                TextButton(onClick = { showAddons = true }) { Text("ADDONS", color = gold) }
                Spacer(Modifier.width(12.dp))
                Text("OCTOWOW", color = Color(0xFFE9DCC6), fontFamily = FontFamily.Serif, letterSpacing = 1.5.sp, fontSize = 11.sp)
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
                        Text(if (launching) status.ifEmpty { "Preparing OctoWoW…" } else "OctoWoW · Vanilla", Modifier.weight(1f), color = Color(0xFFE4D5B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                            !File(gamePath, "WoW.exe").isFile -> "DOWNLOAD"
                            else -> stringResource(R.string.vanilla_play)
                        },
                        primaryEnabled = !launching,
                        onPrimary = {
                            if (!StorageUtils.hasStoragePermission(context, gamePath)) {
                                status = "Grant storage access and try again."
                                StorageUtils.requestManageExternalStoragePermission(context)
                            } else {
                                val selectedPath = gamePath
                                status = ""
                                launching = true
                                scope.launch {
                                    try {
                                        val screenSize = if (resolution.fitWindow) fitScreenSizeToWindow(context, resolution.size) else resolution.size
                                        val launchRenderScalePercent = renderScalePercent
                                        val id = withContext(Dispatchers.IO) { prepareVanillaLaunch(context, selectedPath, maliDriver.driver, screenSize, launchRenderScalePercent) { status = it } }
                                        onLaunch(id)
                                    } catch (error: Exception) {
                                        status = error.message ?: context.getString(R.string.vanilla_launch_failed)
                                        launching = false
                                    }
                                }
                            }
                        },
                        filesLabel = "FILES", onFiles = { folderPicker.launch(null) }, primaryIcon = Icons.Default.PlayArrow,
                    )
                    if (status.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(status, color = if (launching) gold else Color(0xFFF1E7D5), fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    if (launching) LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
                }
                Column(Modifier.width(quickWidth)) { WowLauncherSettingsButton { showSettings = true } }
            }
        },
        footer = {
                Text("RealmDeck Vanilla  |  OctoWoW", color = Color(0xFFE9DCC6), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
    )
    if (showAddons) VanillaAddonsScreen(gamePath) { showAddons = false }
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
                val baseSize = if (resolution.fitWindow) fitScreenSizeToWindow(context, resolution.size) else resolution.size
                Text("Effective: ${scaledRenderResolution(baseSize, renderScalePercent)} · also scales the UI", color = Color.White, fontSize = 11.sp)
                Text("Mali / ${maliDriver.label}", color = gold)
                WowMaliDriverControl(maliDriver, !launching) {
                    maliDriver = it
                    context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
                        .edit().putString("panvk_driver", it.driver).apply()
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
                Text("Changes apply when the game starts.", fontSize = 11.sp)
            },
            appSettings = {
                Text("Vanilla Client", color = gold, fontWeight = FontWeight.Bold)
                Text("Folder: $gamePath", color = Color.White, fontSize = 12.sp)
                OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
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
                VanillaUpdates()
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
private fun VanillaUpdates() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<AppUpdater.Release?>(null) }
    Text("RealmDeck Vanilla · ${BuildConfig.VERSION_NAME}", fontSize = 12.sp)
    OutlinedButton(enabled = !busy, onClick = {
        val target = release
        busy = true
        scope.launch {
            try {
                if (target == null) {
                    message = "Checking for updates…"
                    val result = AppUpdater.checkResult(vanilla = true)
                    release = result.release
                    message = when {
                        result.failed -> "Couldn't check for the latest version."
                        release == null -> "No Vanilla update is available in the latest release."
                        else -> "Version ${release?.version} available."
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
    }) { Text(if (release == null) "Check for updates" else "Update Vanilla") }
    if (message.isNotEmpty()) Text(message, fontSize = 12.sp)
}
