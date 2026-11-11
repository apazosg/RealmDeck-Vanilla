package app.gamenative.ui.screen.wow

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.gamenative.BuildConfig
import app.gamenative.R
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.screen.wow.WowClientDownloader.BUILD_INFO
import app.gamenative.ui.screen.wow.WowClientDownloader.EXE_NAME
import app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_PRODUCT
import app.gamenative.ui.screen.wow.WowClientDownloader.TARGET_PRODUCT
import app.gamenative.ui.screen.wow.addons.ForeverAddonsScreen
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import app.gamenative.ui.theme.WowBackgroundGradient
import app.gamenative.ui.theme.WowBronze
import app.gamenative.ui.theme.WowError
import app.gamenative.ui.theme.WowGold
import app.gamenative.ui.theme.WowMuted
import app.gamenative.ui.theme.WowSubtle
import app.gamenative.utils.AppUpdater
import app.gamenative.utils.StorageUtils
import app.gamenative.utils.renderReleaseNotes
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.FileUtils
import com.winlator.core.GPUInformation
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.ImageFsInstaller
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File

object WoWLauncherState {
    var shouldAutoLaunch = true
}

private const val CONTAINER_ID = "wow_forever"
private const val READY_STATUS = "Ready to launch"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WoWForeverScreen(
    onLaunch: (appId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detectedGpu = remember { detectWowGpu(context) }
    var panvkVersion by remember {
        mutableStateOf(WowGraphicsProfile.panvkVersion(
            context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
                .getString("panvk_driver", WowGraphicsProfile.PANVK_DRIVER) ?: WowGraphicsProfile.PANVK_DRIVER
        ))
    }
    val gpu = remember(detectedGpu, panvkVersion) {
        if (detectedGpu.mali) detectedGpu.copy(driver = panvkVersion.driver) else detectedGpu
    }

    var gamePath by remember { mutableStateOf(GamePath.load(context)) }
    var files by remember { mutableStateOf(GamePath.Status()) }
    var gameFilesSize by remember { mutableStateOf<Long?>(null) }
    var gameFilesSizeRevision by remember { mutableIntStateOf(0) }
    var isLaunching by remember { mutableStateOf(false) }
    var launchJob by remember { mutableStateOf<Job?>(null) }
    var classicForever by remember { mutableStateOf(context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).getBoolean("classic_forever", false)) }
    val serverMode = if (classicForever) BattleNetSignIn.ServerMode.CLASSIC_FOREVER else BattleNetSignIn.ServerMode.OFFICIAL
    var hasSavedLogin by remember(classicForever) { mutableStateOf(BattleNetSignIn.load(context, serverMode) != null) }
    var region by remember(gamePath, files) { mutableStateOf(GameRegion.current(context, gamePath)) }
    var resolution by remember { mutableStateOf(RenderResolution.current(context, gpu.screenSize)) }
    var cameraZoom by remember { mutableFloatStateOf(prefs(context).getFloat("camera_zoom", 2.6f)) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(READY_STATUS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var versionStatus by remember { mutableStateOf<WowClientDownloader.VersionCheckResult?>(null) }
    var isCheckingVersion by remember { mutableStateOf(false) }
    val classicStatusStore = remember(context) { ClassicForeverStatusStore(context) }
    var classicStatus by remember { mutableStateOf<ClassicForeverStatusSnapshot?>(null) }
    var statusClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var classicLocalBuild by remember { mutableStateOf<String?>(null) }
    var classicBuildRevision by remember { mutableIntStateOf(0) }
    var isRefreshingClassicStatus by remember { mutableStateOf(false) }
    var classicStatusJob by remember { mutableStateOf<Job?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf("") }
    var appUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var isCheckingAppUpdate by remember { mutableStateOf(false) }
    var appUpdateCheckFailed by remember { mutableStateOf(false) }
    var isDownloadingAppUpdate by remember { mutableStateOf(false) }
    var appUpdateProgress by remember { mutableFloatStateOf(0f) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    var showAppUpdatePermissionDialog by remember { mutableStateOf(false) }
    var pendingInstallPermission by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var showUpgradeDialog by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAddons by remember { mutableStateOf(false) }

    suspend fun fetchAppUpdate(): AppUpdater.Release? {
        isCheckingAppUpdate = true
        try {
            val result = AppUpdater.checkResult()
            val release = result.release
            appUpdate = release
            appUpdateCheckFailed = result.failed
            return release
        } finally {
            isCheckingAppUpdate = false
        }
    }

    fun checkAppUpdate() {
        if (isCheckingAppUpdate) return
        scope.launch { fetchAppUpdate() }
    }

    fun installOrRequestPermission(apk: File) {
        if (AppUpdater.canInstall(context)) {
            AppUpdater.install(context, apk)
        } else {
            pendingInstallPermission = true
            showAppUpdatePermissionDialog = true
        }
    }

    fun performAppUpdate() {
        val target = appUpdate ?: return
        if (isDownloadingAppUpdate) return
        downloadedApk?.takeIf { it.exists() && it.length() == target.sizeBytes }?.let { apk ->
            installOrRequestPermission(apk)
            return
        }
        isDownloadingAppUpdate = true
        appUpdateProgress = 0f
        errorMessage = null
        scope.launch {
            try {
                val apk = AppUpdater.download(context, target) { progress ->
                    appUpdateProgress = progress
                }
                downloadedApk = apk
                isDownloadingAppUpdate = false
                installOrRequestPermission(apk)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Timber.e(e, "Error downloading app update")
                errorMessage = context.getString(R.string.cf_launcher_app_download_failed, e.message ?: "")
                app.gamenative.Diagnostics.report(context, "update", "app_download_failed", e.message ?: "App update download failed")
                isDownloadingAppUpdate = false
            }
        }
    }

    suspend fun fetchVersionStatus() {
        isCheckingVersion = true
        versionStatus = withContext(Dispatchers.IO) { WowClientDownloader.checkVersion(File(gamePath)) }
        isCheckingVersion = false
    }

    fun checkVersionStatus() {
        if (!File(gamePath, BUILD_INFO).exists()) return
        scope.launch { fetchVersionStatus() }
    }

    fun refreshClassicStatus() {
        if (!classicForever) return
        classicBuildRevision++
        if (classicStatusJob?.isActive == true) return
        val requestedPath = gamePath
        isRefreshingClassicStatus = true
        classicStatusJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { classicStatusStore.refresh() }
                if (classicForever && gamePath == requestedPath) {
                    classicStatus = result
                }
            } finally {
                if (classicStatusJob === coroutineContext[Job]) isRefreshingClassicStatus = false
            }
        }
    }

    LaunchedEffect(classicForever, gamePath, classicBuildRevision) {
        // Installation changes must refresh the local version even during a network request.
        classicLocalBuild = null
        if (classicForever) {
            classicLocalBuild = withContext(Dispatchers.IO) {
                WowClientDownloader.readClassicForeverBuild(File(gamePath, BUILD_INFO))
            }
        }
    }

    LaunchedEffect(showDiagnostics, gamePath, gameFilesSizeRevision, files.hasStorageAccess) {
        gameFilesSize = null
        if (showDiagnostics && files.hasStorageAccess) {
            val requestedPath = gamePath
            val size = withContext(Dispatchers.IO) {
                runCatching { File(requestedPath).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrNull()
            }
            if (gamePath == requestedPath && files.hasStorageAccess) gameFilesSize = size
        }
    }

    LaunchedEffect(classicForever, gamePath) {
        if (!classicForever) {
            classicStatus = null
            isRefreshingClassicStatus = false
        } else {
            isRefreshingClassicStatus = false
            classicStatus = withContext(Dispatchers.IO) { classicStatusStore.cached() }
            if (classicStatus?.isCurrent() != true) refreshClassicStatus()
        }
    }

    LaunchedEffect(classicStatus) {
        statusClock = System.currentTimeMillis()
        while (classicStatus?.isCurrent(statusClock) == true) {
            val expiry = classicStatus?.currentUntil() ?: break
            delay((expiry - statusClock + 1).coerceAtLeast(1))
            statusClock = System.currentTimeMillis()
        }
    }

    DisposableEffect(classicForever, gamePath) {
        onDispose { classicStatusJob?.cancel() }
    }

    fun checkFiles(): Boolean {
        files = GamePath.status(context, gamePath)
        if (files.isWrongGame) {
            errorMessage = context.getString(R.string.cf_launcher_wrong_game, files.products.joinToString(), TARGET_PRODUCT)
        }
        return files.isReady
    }

    fun denyStorageAccess() {
        files = files.copy(hasStorageAccess = false)
        showStoragePermissionDialog = true
    }

    fun resetLaunch() {
        launchJob?.cancel()
        launchJob = null
        isLaunching = false
        statusText = READY_STATUS
    }

    fun launchGame() {
        if (isLaunching || files.isWrongGame) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isLaunching = true
        app.gamenative.Diagnostics.beginGameSession(
            context, File(gamePath), region.name, if (classicForever) "private" else "official",
            GPUInformation.getRenderer(context), gpu.driver,
        )
        ForeverPatchWorker.stop()
        BattleNetSignIn.removeLoginFile(File(gamePath))
        errorMessage = null
        statusText = context.getString(R.string.cf_launcher_preparing)

        launchJob = scope.launch {
            try {
                val screenSize = fitScreenSizeToWindow(context, resolution.size)
                val containerId = withContext(Dispatchers.IO) {
                    prepareLaunch(context, File(gamePath), gpu, screenSize, classicForever) { msg ->
                        scope.launch(Dispatchers.Main) { statusText = msg }
                    }
                }
                // Start patching before the client can submit its saved login automatically.
                if (classicForever) ForeverPatchWorker.start(context, File(gamePath))
                statusText = context.getString(R.string.cf_launcher_booting)
                onLaunch(containerId)
            } catch (e: CancellationException) {
                BattleNetSignIn.removeLoginFile(File(gamePath))
                ForeverPatchWorker.stop()
                throw e
            } catch (_: StorageAccessDeniedException) {
                BattleNetSignIn.removeLoginFile(File(gamePath))
                isLaunching = false
                statusText = READY_STATUS
                denyStorageAccess()
            } catch (e: Exception) {
                BattleNetSignIn.removeLoginFile(File(gamePath))
                ForeverPatchWorker.stop()
                Timber.e(e, "Error launching WoW Forever")
                errorMessage = e.message ?: context.getString(R.string.cf_launcher_launch_failed)
                app.gamenative.Diagnostics.report(context, "launch", "launch_failed", e.message ?: "WoW launch failed")
                statusText = context.getString(R.string.cf_launcher_launch_failed)
                isLaunching = false
            }
        }
    }

    LifecycleResumeEffect(gamePath, classicForever) {
        // Storage access may have just been granted, which can reveal an install that was invisible before.
        if (!isUpdating && !isLaunching) gamePath = GamePath.load(context)
        checkFiles()
        gameFilesSizeRevision++
        isLaunching = false
        statusText = READY_STATUS
        BattleNetSignIn.removeLoginFile(File(gamePath))
        if (classicForever) {
            classicBuildRevision++
            if (classicStatus?.isCurrent() != true) refreshClassicStatus()
        }
        if (versionStatus == null && !WoWLauncherState.shouldAutoLaunch) {
            checkVersionStatus()
        }
        if (appUpdate == null && !WoWLauncherState.shouldAutoLaunch) {
            checkAppUpdate()
        }
        if (pendingInstallPermission && AppUpdater.canInstall(context)) {
            pendingInstallPermission = false
            downloadedApk?.takeIf { it.exists() }?.let { AppUpdater.install(context, it) }
        }
        onPauseOrDispose {
            launchJob?.cancel()
            launchJob = null
        }
    }

    DisposableEffect(Unit) {
        val reset: (Any) -> Unit = {
            resetLaunch()
            BattleNetSignIn.removeLoginFile(File(gamePath))
            app.gamenative.Diagnostics.endGameSession()
        }
        PluviaApp.events.on<AndroidEvent.ForceCloseApp, Unit>(reset)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        onDispose {
            PluviaApp.events.off<AndroidEvent.ForceCloseApp, Unit>(reset)
            PluviaApp.events.off<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = StorageUtils.getPathFromTreeUri(context, uri) ?: return@rememberLauncherForActivityResult
        val root = GamePath.findGameRoot(File(path)) ?: GamePath.installDirFor(File(path)).also { it.mkdirs() }
        errorMessage = null
        gamePath = root.absolutePath
        GamePath.save(context, gamePath)
        versionStatus = null
        val ok = checkFiles()
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
        } else if (ok) {
            checkVersionStatus()
        }
    }

    val canPlay = !isLaunching && !isUpdating && !files.needsInstall && !files.isWrongGame

    val view = LocalView.current
    DisposableEffect(isUpdating) {
        view.keepScreenOn = isUpdating
        onDispose { view.keepScreenOn = false }
    }

    fun downloadGameFiles(source: String, failure: String, work: (File, (String) -> Unit) -> Unit, onSuccess: () -> Unit) {
        if (isUpdating || isLaunching) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isUpdating = true
        app.gamenative.Diagnostics.setGameContext(
            context, File(gamePath), region.name, if (classicForever) "private" else "official",
            GPUInformation.getRenderer(context), gpu.driver,
        )
        updateStatusText = context.getString(R.string.cf_launcher_connecting)
        errorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work(File(gamePath)) { msg -> scope.launch(Dispatchers.Main) { updateStatusText = msg } }
                }
                isUpdating = false
                gameFilesSizeRevision++
                onSuccess()
            } catch (e: Exception) {
                Timber.e(e, failure)
                if (e.isPermissionDenied()) denyStorageAccess()
                errorMessage = "$failure: ${e.message}"
                app.gamenative.Diagnostics.report(context, source, "game_operation_failed", errorMessage ?: failure)
                isUpdating = false
            }
        }
    }

    fun performInstall() {
        showUpgradeDialog = false
        downloadGameFiles("install", context.getString(R.string.cf_launcher_install_failed), WowClientDownloader::install) {
            versionStatus = null
            if (checkFiles()) {
                checkVersionStatus()
                if (classicForever) refreshClassicStatus()
                if (hasSavedLogin) launchGame()
            }
        }
    }

    fun performUpdate() {
        val target = versionStatus ?: return
        downloadGameFiles("update", context.getString(R.string.cf_launcher_update_failed), { root, onStatus -> WowClientDownloader.updateGame(root, target, onStatus) }) {
            checkFiles()
            versionStatus = target.copy(isOutdated = false, localVersion = target.remoteVersion)
            if (classicForever) refreshClassicStatus()
            launchGame()
        }
    }

    LaunchedEffect(gamePath) {
        val ready = checkFiles()
        // Every setup path reads or writes shared storage, so ask up front rather than after the user picks one.
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
        }
        Timber.i("WoWForeverScreen LaunchedEffect: gamePath=$gamePath, ready=$ready, hasSavedLogin=$hasSavedLogin, shouldAutoLaunch=${WoWLauncherState.shouldAutoLaunch}")
        when {
            !ready || !hasSavedLogin -> {
                WoWLauncherState.shouldAutoLaunch = false
                PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                if (files.isLegacyBeta) showUpgradeDialog = true
                if (ready) {
                    checkVersionStatus()
                }
            }
            !WoWLauncherState.shouldAutoLaunch -> {
                checkVersionStatus()
            }
            else -> {
                if (!classicForever) fetchVersionStatus() else checkVersionStatus()
                Timber.i("WoWForeverScreen LaunchedEffect: isOutdated=${versionStatus?.isOutdated}")
                WoWLauncherState.shouldAutoLaunch = false
                if (!classicForever && versionStatus?.isOutdated == true) {
                    PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                } else {
                    launchGame()
                }
            }
        }
    }

    LaunchedEffect(Unit) { checkAppUpdate() }

    val panel = Color(0xD9161A1D)
    val goldLine = Color(0xFFC69A48)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0C1115))) {
        Box(Modifier.fillMaxSize().padding(top = 40.dp, bottom = 32.dp)) {
            Image(painterResource(R.drawable.classic_forever_background), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xD9000000), Color.Transparent, Color(0x99000000)))))
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(40.dp).background(Color(0xE8101215)), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).padding(start = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = WowGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("CLASSIC FOREVER", color = WowGold, fontSize = 16.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { showAddons = true }, modifier = Modifier.height(36.dp)) { Text("ADDONS", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.gg/mjVnZdKYX"))) }, modifier = Modifier.height(36.dp)) { Text("DISCORD", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
                TextButton(onClick = { showSettings = true }, modifier = Modifier.height(36.dp).padding(end = 14.dp)) { Text("⚙ ${stringResource(R.string.cf_launcher_settings).uppercase()}", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)) {
                val compact = maxHeight < 560.dp || maxWidth < 760.dp
                val mainPanelWidth = (maxWidth * if (compact) 0.52f else 0.58f).coerceAtMost(if (compact) 390.dp else 480.dp)
                val quickPanelWidth = (maxWidth * 0.25f).coerceAtMost(if (compact) 190.dp else 210.dp)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Bottom) {
                    if (compact) {
                        Column(Modifier.width(mainPanelWidth), verticalArrangement = Arrangement.Center) {
                            Text(stringResource(R.string.cf_launcher_adventure), color = Color(0xFFFFF0D0), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 1)
                            Spacer(Modifier.height(5.dp))
                            Row(Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val fresh = classicForever && classicStatus?.isCurrent(statusClock) == true
                                val statusLabel = if (!classicForever) {
                                    if (files.isReady) context.getString(R.string.cf_launcher_ready) else context.getString(R.string.cf_launcher_attention)
                                } else {
                                    val feed = classicStatus?.takeIf { it.isCurrent(statusClock) }?.feed
                                    when {
                                        feed == null -> context.getString(R.string.cf_launcher_unconfirmed)
                                        feed.maintenance == true -> context.getString(R.string.cf_launcher_maintenance)
                                        feed.login == true && feed.world == true -> context.getString(R.string.cf_launcher_online)
                                        feed.login == false || feed.world == false -> context.getString(R.string.cf_launcher_offline)
                                        else -> context.getString(R.string.cf_launcher_unconfirmed)
                                    }
                                }
                                Row(Modifier.weight(1f).fillMaxHeight().border(1.dp, goldLine, RoundedCornerShape(4.dp)).background(panel).then(if (classicForever) Modifier.clickable { refreshClassicStatus() } else Modifier).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                         Text(statusLabel, color = if (fresh && classicStatus?.feed?.let { it.login == true && it.world == true } == true) Color(0xFF85D54A) else Color(0xFFE4D5B8), fontSize = 10.sp, maxLines = 1)
                                    }
                                    if (classicForever) Text(if (isRefreshingClassicStatus) "…" else "↻", color = WowGold, fontSize = 14.sp)
                                }
                                Row(Modifier.weight(1f).fillMaxHeight().border(1.dp, goldLine, RoundedCornerShape(4.dp)).background(panel).clickable { showLoginDialog = true }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Key, contentDescription = null, tint = WowGold, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(if (hasSavedLogin) R.string.cf_launcher_update_account else R.string.cf_launcher_setup_account), color = Color(0xFFF1E7D5), fontSize = 10.sp, maxLines = 2, lineHeight = 12.sp)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(onClick = { when { !files.hasStorageAccess -> StorageUtils.requestManageExternalStoragePermission(context); files.needsInstall -> performInstall(); versionStatus?.isOutdated == true -> performUpdate(); else -> launchGame() } }, enabled = !isLaunching && !isUpdating && (!files.hasStorageAccess || files.needsInstall || !files.isWrongGame), modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = WowBronze), shape = RoundedCornerShape(5.dp)) {
                                    Icon(if (files.needsInstall) Icons.Default.Download else Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(when { !files.hasStorageAccess -> R.string.cf_launcher_allow_files; files.needsInstall -> if (files.isLegacyBeta) R.string.cf_launcher_update_client else R.string.cf_launcher_install_game; versionStatus?.isOutdated == true -> R.string.cf_launcher_update_game; else -> R.string.cf_launcher_play }), fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.width(122.dp).fillMaxHeight(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(5.dp)) { Text(stringResource(R.string.cf_launcher_game_files), color = WowGold, fontSize = 10.sp, maxLines = 1) }
                            }
                            if (isUpdating || isLaunching || errorMessage != null) {
                                Column(Modifier.fillMaxWidth().heightIn(max = 84.dp).verticalScroll(rememberScrollState())) {
                                    when {
                                        errorMessage != null -> Text(errorMessage!!, color = WowError, fontSize = 11.sp)
                                        isUpdating -> Text(updateStatusText, color = WowGold, fontSize = 11.sp)
                                        else -> Text(statusText, color = WowGold, fontSize = 11.sp)
                                    }
                                }
                            }
                            if (versionStatus?.isOutdated == true && !files.needsInstall) {
                                TextButton(onClick = ::launchGame, enabled = canPlay, modifier = Modifier.fillMaxWidth().height(30.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text(stringResource(if (classicForever) R.string.cf_launcher_play_current else R.string.cf_launcher_launch_without_update), color = WowGold, fontSize = 10.sp)
                                }
                            }
                            appUpdate?.let { update ->
                                TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.cf_launcher_app_update_available, update.version) + " · " + stringResource(R.string.cf_launcher_app_update_whats_new), color = WowGold, fontSize = 10.sp)
                                }
                            }
                            if (classicForever && versionStatus?.isOutdated == true) {
                                ClassicForeverRemoteBuildNotice(versionStatus?.remoteVersion, classicStatus, statusClock)
                            }
                             Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                                 Text(stringResource(R.string.cf_launcher_server, serverMode.label), Modifier.weight(1f), color = Color(0xFFE9DCC6), fontSize = 10.sp, maxLines = 1)
                             }
                            if (isUpdating) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = WowGold)
                        }
                        Column(Modifier.width(quickPanelWidth).align(Alignment.Bottom)) {
                            QuickConfiguration(panel, goldLine, resolution, context, !isLaunching) { resolution = it }
                        }
                    } else {
                    Column(Modifier.width(mainPanelWidth).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                        Text(stringResource(R.string.cf_launcher_world_of_warcraft), color = WowGold, fontFamily = FontFamily.Serif, letterSpacing = 2.sp, fontSize = 12.sp)
                        Text(stringResource(R.string.cf_launcher_adventure), color = Color(0xFFFFF0D0), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 28.sp, maxLines = 1)
                        Text(stringResource(R.string.cf_launcher_return_azeroth), color = Color(0xFFF1E7D5), fontFamily = FontFamily.Serif, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(0.88f).height(36.dp).border(1.dp, goldLine, RoundedCornerShape(4.dp)).background(panel).then(if (classicForever) Modifier.clickable { refreshClassicStatus() } else Modifier).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            val feed = classicStatus?.takeIf { classicForever && it.isCurrent(statusClock) }?.feed
                            val status = if (!classicForever) {
                                if (files.isReady) context.getString(R.string.cf_launcher_ready) else context.getString(R.string.cf_launcher_attention)
                            } else when {
                                feed == null -> context.getString(R.string.cf_launcher_unconfirmed)
                                feed.maintenance == true -> context.getString(R.string.cf_launcher_maintenance)
                                feed.login == true && feed.world == true -> context.getString(R.string.cf_launcher_online)
                                feed.login == false || feed.world == false -> context.getString(R.string.cf_launcher_offline)
                                else -> context.getString(R.string.cf_launcher_unconfirmed)
                            }
                            Text("●  $status", Modifier.weight(1f), color = if (classicForever && feed?.let { it.login == true && it.world == true } == true) Color(0xFF85D54A) else Color(0xFFE4D5B8), fontSize = 11.sp, maxLines = 1)
                            if (classicForever) Text(stringResource(if (isRefreshingClassicStatus) R.string.cf_launcher_checking else R.string.cf_launcher_check_status), color = WowGold, fontSize = 10.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(0.82f).height(36.dp).border(1.dp, goldLine, RoundedCornerShape(5.dp)).background(panel).clickable { showLoginDialog = true }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Key, contentDescription = null, tint = WowGold, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("${stringResource(R.string.cf_launcher_account_server, serverMode.label)}\n${stringResource(if (hasSavedLogin) R.string.cf_launcher_update_access else R.string.cf_launcher_setup_access)}", Modifier.weight(1f), color = Color(0xFFF1E7D5), fontSize = 11.sp, lineHeight = 13.sp)
                            Text("›", color = WowGold, fontSize = 18.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { when { !files.hasStorageAccess -> StorageUtils.requestManageExternalStoragePermission(context); files.needsInstall -> performInstall(); versionStatus?.isOutdated == true -> performUpdate(); else -> launchGame() } }, enabled = !isLaunching && !isUpdating && (!files.hasStorageAccess || files.needsInstall || !files.isWrongGame), modifier = Modifier.weight(1f).height(40.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = WowBronze), shape = RoundedCornerShape(5.dp)) {
                                Icon(if (files.needsInstall) Icons.Default.Download else Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isLaunching) statusText else stringResource(when { isUpdating -> R.string.cf_launcher_updating; !files.hasStorageAccess -> R.string.cf_launcher_allow_files; files.needsInstall -> if (files.isLegacyBeta) R.string.cf_launcher_update_client else R.string.cf_launcher_install_game; versionStatus?.isOutdated == true -> R.string.cf_launcher_update_game; else -> R.string.cf_launcher_play }), fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 11.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                             OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.width(122.dp).height(40.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(5.dp)) { Text(stringResource(R.string.cf_launcher_game_files), color = WowGold, fontSize = 10.sp) }
                        }
                        if (versionStatus?.isOutdated == true && !files.needsInstall) {
                            TextButton(onClick = ::launchGame, enabled = canPlay, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                Text(stringResource(if (classicForever) R.string.cf_launcher_play_current else R.string.cf_launcher_launch_without_update), color = WowGold, fontSize = 10.sp)
                            }
                        }
                        if (classicForever && versionStatus?.isOutdated == true) {
                            ClassicForeverRemoteBuildNotice(versionStatus?.remoteVersion, classicStatus, statusClock)
                        }
                         Row(verticalAlignment = Alignment.CenterVertically) {
                             Text(stringResource(R.string.cf_launcher_selected, serverMode.label), color = Color(0xFFE9DCC6), fontSize = 10.sp)
                         }
                        if (isLaunching || isUpdating) LinearProgressIndicator(Modifier.fillMaxWidth(0.8f), color = WowGold)
                        if (isUpdating) Text(updateStatusText, color = WowGold, fontSize = 11.sp)
                        errorMessage?.let { Text(it, color = WowError, fontSize = 11.sp) }
                    }
                        Column(Modifier.width(quickPanelWidth)) {
                            QuickConfiguration(panel, goldLine, resolution, context, !isLaunching) { resolution = it }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(32.dp).background(Color(0xE8101215)).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(R.string.cf_launcher_app_version, BuildConfig.VERSION_NAME)}   |   ${if (gpu.mali) "Mali / PanVK" else "Adreno / Turnip"}", Modifier.weight(1f), color = Color(0xFFE9DCC6), fontSize = 10.sp)
                appUpdate?.let { TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text(stringResource(R.string.cf_launcher_app_update_whats_new), color = WowGold, fontSize = 10.sp) } }
                TextButton(onClick = { showDiagnostics = true }, modifier = Modifier.height(30.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("ⓘ  ${stringResource(R.string.cf_launcher_diagnostics)}", color = Color(0xFFF1E7D5), fontSize = 11.sp) }
            }
        }
    }

    if (showAddons) ForeverAddonsScreen(gamePath = gamePath, onDismiss = { showAddons = false })

    if (showSettings) Dialog(
        onDismissRequest = { showSettings = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val twoColumns = maxWidth >= 600.dp
            val gameSettings: @Composable ColumnScope.() -> Unit = {
                Text(stringResource(R.string.cf_launcher_server_title), color = WowGold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(classicForever, enabled = !isLaunching && !isUpdating, onClick = { classicForever = true; context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit().putBoolean("classic_forever", true).apply(); hasSavedLogin = BattleNetSignIn.load(context, BattleNetSignIn.ServerMode.CLASSIC_FOREVER) != null }, colors = RadioButtonDefaults.colors(selectedColor = WowGold, unselectedColor = WowMuted))
                    Text(stringResource(R.string.cf_launcher_classic_forever), color = Color.White)
                    RadioButton(!classicForever, enabled = !isLaunching && !isUpdating, onClick = { classicForever = false; context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit().putBoolean("classic_forever", false).apply(); hasSavedLogin = BattleNetSignIn.load(context, BattleNetSignIn.ServerMode.OFFICIAL) != null }, colors = RadioButtonDefaults.colors(selectedColor = WowGold, unselectedColor = WowMuted))
                    Text(stringResource(R.string.cf_launcher_official), color = Color.White)
                }
                OptionMenu(stringResource(R.string.cf_launcher_region, region.localizedLabel(context)), Icons.Default.Public, GameRegion.entries, region, { it.localizedLabel(context) }, !isLaunching) { GameRegion.save(context, it); region = it }
                Text(stringResource(R.string.cf_launcher_camera_distance), color = WowGold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.cf_launcher_camera_nearer), color = Color.White, fontSize = 12.sp)
                    Text(stringResource(R.string.cf_launcher_camera_farther), color = Color.White, fontSize = 12.sp)
                }
                Slider(value = cameraZoom, onValueChange = { cameraZoom = it; prefs(context).edit().putFloat("camera_zoom", it).apply() }, valueRange = 1f..2.6f, steps = 15, enabled = !isLaunching, colors = SliderDefaults.colors(thumbColor = WowGold, activeTrackColor = WowGold, inactiveTrackColor = WowBronze))
                Text(stringResource(R.string.cf_launcher_camera_distance_value, String.format(java.util.Locale.ROOT, "%.1f", cameraZoom)), color = Color.White, fontSize = 12.sp)
                if (gpu.mali) {
                    OptionMenu(stringResource(R.string.cf_launcher_panvk_version, panvkVersion.label), Icons.Default.Settings, WowGraphicsProfile.PANVK_VERSIONS.sortedByDescending { it.releaseDate }, panvkVersion, { context.getString(R.string.cf_launcher_panvk_details, it.label, it.releaseDate, it.mesaVersion) }, true) {
                        panvkVersion = it
                        context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit().putString("panvk_driver", it.driver).apply()
                    }
                    Text(stringResource(R.string.cf_launcher_panvk_order), color = WowMuted, fontSize = 10.sp)
                }
            }
            val appSettings: @Composable ColumnScope.() -> Unit = {
                Text(stringResource(R.string.cf_launcher_path, gamePath), color = Color.White, fontSize = 12.sp)
                Text(stringResource(R.string.cf_launcher_app_version, BuildConfig.VERSION_NAME), color = Color.White, fontSize = 12.sp)
                TextButton(onClick = ::checkAppUpdate, enabled = !isCheckingAppUpdate) { Text(stringResource(if (isCheckingAppUpdate) R.string.cf_launcher_app_checking else R.string.cf_launcher_app_check_updates), color = WowGold) }
                Text(stringResource(when { isCheckingAppUpdate -> R.string.cf_launcher_app_checking; appUpdateCheckFailed -> R.string.cf_launcher_app_check_error; appUpdate != null -> R.string.cf_launcher_app_update_found; else -> R.string.cf_launcher_app_up_to_date }), color = if (appUpdateCheckFailed) WowError else WowMuted, fontSize = 11.sp)
                appUpdate?.let { update -> TextButton(onClick = { showAppUpdateDialog = true }) { Text(stringResource(R.string.cf_launcher_app_update_whats_new) + " / " + stringResource(R.string.cf_launcher_update_app), color = WowGold) } }
                TextButton(onClick = { checkFiles(); checkVersionStatus(); checkAppUpdate(); if (classicForever) refreshClassicStatus() }) { Text(stringResource(R.string.cf_launcher_refresh_status), color = WowGold) }
                if (hasSavedLogin) TextButton(onClick = { BattleNetSignIn.forget(context, serverMode); BattleNetSignIn.removeLoginFile(File(gamePath)); hasSavedLogin = false }) { Text(stringResource(R.string.cf_launcher_forget_login), color = WowGold) }
            }
            Surface(
                modifier = Modifier.widthIn(max = 1100.dp).fillMaxWidth().heightIn(max = 650.dp).frameBorder(),
                shape = WowForeverDialogStyle.shape,
                color = WowForeverDialogStyle.background,
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cf_launcher_settings), Modifier.weight(1f), color = WowGold, style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { showSettings = false }, colors = ButtonDefaults.textButtonColors(contentColor = WowGold)) { Text(stringResource(R.string.cf_launcher_close)) }
                    }
                    HorizontalDivider(color = WowForeverDialogStyle.border)
                    Spacer(Modifier.height(8.dp))
                    if (twoColumns) {
                        Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(Modifier.weight(1f).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = gameSettings)
                            Column(Modifier.weight(1f).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = appSettings)
                        }
                    } else {
                        Column(Modifier.weight(1f, fill = false).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            gameSettings()
                            appSettings()
                        }
                    }
                }
            }
        }
    }

    if (showDiagnostics) AlertDialog(modifier = Modifier.frameBorder(), onDismissRequest = { showDiagnostics = false }, title = { Text(stringResource(R.string.cf_launcher_diagnostic_title), color = WowGold) }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            if (classicForever) ClassicForeverStatusPanel(classicStatus, classicLocalBuild, isRefreshingClassicStatus, ::refreshClassicStatus)
            CheckItem(if (files.exeExists) context.getString(R.string.cf_launcher_arm64_binary, EXE_NAME) else context.getString(R.string.cf_launcher_arm64_play), files.exeExists)
            CheckItem(stringResource(R.string.cf_launcher_game_assets), files.dataExists)
            CheckItem(stringResource(R.string.cf_launcher_install_info, BUILD_INFO), files.hasForever)
            CheckItem(stringResource(R.string.cf_launcher_storage_permission), files.hasStorageAccess)
            CheckItem(stringResource(R.string.cf_launcher_login, serverMode.label), hasSavedLogin)
             Text(stringResource(R.string.cf_launcher_build_gpu, gamePath, BuildConfig.VERSION_NAME, gpu.edition), color = Color.White, fontSize = 12.sp)
             gameFilesSize?.let { Text(stringResource(R.string.cf_launcher_space_used, Formatter.formatFileSize(context, it)), color = Color.White, fontSize = 12.sp) }
            versionStatus?.let { Text(stringResource(R.string.cf_launcher_client_versions, it.localVersion, it.remoteVersion, if (it.isOutdated) context.getString(R.string.cf_launcher_update_available_suffix) else ""), color = Color.White) }
            appUpdate?.let { Text(stringResource(R.string.cf_launcher_app_update_available, it.version), color = WowGold) }
            if (files.needsInstall && files.hasStorageAccess) InstallCard(files.isLegacyBeta, gamePath, GamePath.freeSpaceBytes(gamePath), !isUpdating && !isLaunching) { folderPicker.launch(null) }
            if (versionStatus?.isOutdated == true && !files.needsInstall) TextButton(onClick = ::performUpdate, enabled = canPlay) { Text(stringResource(R.string.cf_launcher_update_client), color = WowGold) }
            appUpdate?.let { TextButton(onClick = { showAppUpdateDialog = true }) { Text(stringResource(R.string.cf_launcher_update_app), color = WowGold) } }
            errorMessage?.let { Text(it, color = WowError) }
        }
    }, confirmButton = { TextButton(onClick = { showDiagnostics = false }, colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold)) { Text(stringResource(R.string.cf_launcher_close)) } }, containerColor = WowForeverDialogStyle.background, titleContentColor = WowForeverDialogStyle.gold, textContentColor = WowForeverDialogStyle.muted, shape = WowForeverDialogStyle.shape)

    if (showLoginDialog) {
        BattleNetCredentialDialog(
            serverMode = serverMode,
            onDismiss = { showLoginDialog = false },
            onConfirm = { login ->
                showLoginDialog = false
                BattleNetSignIn.save(context, login, serverMode)
                hasSavedLogin = true
            },
        )
    }

    if (showUpgradeDialog) {
        AlertDialog(
            modifier = Modifier.frameBorder(),
            onDismissRequest = { showUpgradeDialog = false },
            title = { Text(text = stringResource(R.string.cf_launcher_upgrade_title), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = stringResource(R.string.cf_launcher_upgrade_body, FLAVOR_DIR),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = ::performInstall,
                    colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                    shape = WowForeverDialogStyle.shape,
                ) {
                    Text(stringResource(R.string.cf_launcher_upgrade_now), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showUpgradeDialog = false
                        folderPicker.launch(null)
                    }) {
                        Text(stringResource(R.string.cf_launcher_choose_folder), color = WowForeverDialogStyle.gold)
                    }
                    TextButton(onClick = { showUpgradeDialog = false }) {
                        Text(stringResource(R.string.cf_launcher_later), color = WowForeverDialogStyle.gold)
                    }
                }
            },
            containerColor = WowForeverDialogStyle.background,
            titleContentColor = WowForeverDialogStyle.gold,
            textContentColor = WowForeverDialogStyle.muted,
            shape = WowForeverDialogStyle.shape,
        )
    }

    if (showStoragePermissionDialog) {
        AlertDialog(
            modifier = Modifier.frameBorder(),
            onDismissRequest = { showStoragePermissionDialog = false },
            title = { Text(text = stringResource(R.string.cf_launcher_storage_title), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = stringResource(R.string.cf_launcher_storage_body),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStoragePermissionDialog = false
                        StorageUtils.requestManageExternalStoragePermission(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                    shape = WowForeverDialogStyle.shape
                ) {
                    Text(stringResource(R.string.cf_launcher_open_settings), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStoragePermissionDialog = false }) {
                    Text(stringResource(R.string.cf_launcher_cancel), color = WowForeverDialogStyle.gold)
                }
            },
            containerColor = WowForeverDialogStyle.background,
            titleContentColor = WowForeverDialogStyle.gold,
            textContentColor = WowForeverDialogStyle.muted,
            shape = WowForeverDialogStyle.shape,
        )
    }

    if (showAppUpdateDialog) {
        appUpdate?.let { update ->
            AlertDialog(
                modifier = Modifier.frameBorder(),
                onDismissRequest = {
                    if (!isDownloadingAppUpdate) showAppUpdateDialog = false
                },
                title = {
                    Text(
                        text = stringResource(R.string.cf_launcher_app_update_title, update.version),
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = WowGold,
                    )
                },
                text = {
                    Column {
                        if (update.notes.isNotBlank()) {
                            Text(
                                text = renderReleaseNotes(update.notes),
                                fontSize = 12.sp,
                                color = Color(0xFFCBD5E1),
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState()),
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                        if (isDownloadingAppUpdate) {
                            Text(
                                text = stringResource(R.string.cf_launcher_downloading, (appUpdateProgress * 100).toInt()),
                                fontSize = 12.sp,
                                color = WowGold,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { appUpdateProgress },
                                modifier = Modifier.fillMaxWidth(),
                                color = WowGold,
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = ::performAppUpdate,
                        enabled = !isDownloadingAppUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                        shape = WowForeverDialogStyle.shape,
                    ) {
                        Text(
                            text = when {
                                isDownloadingAppUpdate -> context.getString(R.string.cf_launcher_downloading_caps)
                                downloadedApk?.exists() == true -> context.getString(R.string.cf_launcher_install_now)
                                else -> context.getString(R.string.cf_launcher_update_now)
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                dismissButton = {
                    if (!isDownloadingAppUpdate) {
                        TextButton(onClick = { showAppUpdateDialog = false }) {
                            Text(stringResource(R.string.cf_launcher_later), color = WowForeverDialogStyle.gold)
                        }
                    }
                },
                containerColor = WowForeverDialogStyle.background,
                titleContentColor = WowForeverDialogStyle.gold,
                textContentColor = WowForeverDialogStyle.muted,
                shape = WowForeverDialogStyle.shape,
            )
        }
    }

    if (showAppUpdatePermissionDialog) {
        AlertDialog(
            modifier = Modifier.frameBorder(),
            onDismissRequest = { showAppUpdatePermissionDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.cf_launcher_install_permission_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = WowGold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.cf_launcher_install_permission_body),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAppUpdatePermissionDialog = false
                        pendingInstallPermission = true
                        AppUpdater.openInstallPermissionSettings(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                    shape = WowForeverDialogStyle.shape,
                ) {
                    Text(stringResource(R.string.cf_launcher_open_settings), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAppUpdatePermissionDialog = false }) {
                    Text(stringResource(R.string.cf_launcher_cancel), color = WowForeverDialogStyle.gold)
                }
            },
            containerColor = WowForeverDialogStyle.background,
            titleContentColor = WowForeverDialogStyle.gold,
            textContentColor = WowForeverDialogStyle.muted,
            shape = WowForeverDialogStyle.shape,
        )
    }
}

private fun prefs(context: Context) = context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)

/**
 * The Battle.net region WoW logs into. Without the Battle.net app to pick one, WoW stops at a region picker before
 * login, so the launcher writes it to Config.wtf as the portal.
 */
enum class GameRegion(val label: String) {
    US("Americas"), EU("Europe"), KR("Korea"), TW("Taiwan");

    companion object {
        private const val KEY_REGION = "region"

        /** The region picked in the launcher, or null to keep the install's current portal. */
        fun saved(context: Context): GameRegion? = prefs(context).getString(KEY_REGION, null)?.let(::of)

        fun save(context: Context, region: GameRegion) {
            prefs(context).edit().putString(KEY_REGION, region.name).apply()
        }

        fun current(context: Context, gamePath: String): GameRegion = saved(context) ?: of(portalOf(File(gamePath))) ?: US

        private fun of(portal: String) = entries.firstOrNull { it.name.equals(portal, ignoreCase = true) }
    }
}

private fun GameRegion.localizedLabel(context: Context): String = context.getString(
    when (this) {
        GameRegion.US -> R.string.cf_launcher_americas
        GameRegion.EU -> R.string.cf_launcher_europe
        GameRegion.KR -> R.string.cf_launcher_korea
        GameRegion.TW -> R.string.cf_launcher_taiwan
    },
)

/** The 16:9 render budget, before it's reshaped to the window's aspect ratio. Defaults to the GPU profile's size. */
enum class RenderResolution(val size: String, val label: String) {
    HD("1280x720", "720p"), FULL_HD("1920x1080", "1080p");

    companion object {
        private const val KEY_RESOLUTION = "resolution"

        fun current(context: Context, default: String): RenderResolution =
            prefs(context).getString(KEY_RESOLUTION, null)?.let { saved -> entries.firstOrNull { it.name == saved } }
                ?: entries.first { it.size == default }

        fun save(context: Context, resolution: RenderResolution) {
            prefs(context).edit().putString(KEY_RESOLUTION, resolution.name).apply()
        }
    }
}

object GamePath {
    private const val KEY_GAME_PATH = "game_path"

    private val defaultPath = File(Environment.getExternalStorageDirectory(), "WoW Forever")

    data class Status(
        val exeExists: Boolean = false,
        val dataExists: Boolean = false,
        val buildInfoExists: Boolean = false,
        val products: Set<String> = emptySet(),
        val hasStorageAccess: Boolean = true,
    ) {
        val hasForever get() = TARGET_PRODUCT in products
        val isLegacyBeta get() = !hasForever && LEGACY_PRODUCT in products
        val isWrongGame get() = buildInfoExists && products.isNotEmpty() && !hasForever && !isLegacyBeta
        val needsInstall get() = !isWrongGame && !(hasForever && dataExists)
        val isReady get() = exeExists && dataExists && hasForever && hasStorageAccess
    }

    fun status(context: Context, path: String): Status {
        val root = File(path)
        return Status(
            exeExists = File(root, "$FLAVOR_DIR/$EXE_NAME").exists(),
            dataExists = File(root, "Data").listFiles()?.isNotEmpty() == true,
            buildInfoExists = File(root, BUILD_INFO).isFile,
            products = productsOf(root),
            hasStorageAccess = StorageUtils.hasStoragePermission(context, path),
        )
    }

    /**
     * The folder the user picked, as long as it still exists. Otherwise the first default location (internal storage, then
     * each SD card) that holds an install, preferring the full release over the beta.
     */
    fun load(context: Context): String {
        val saved = prefs(context).getString(KEY_GAME_PATH, null)?.let(::File)
        if (saved != null && saved.isDirectory) return saved.absolutePath
        val defaults = listOf(defaultPath) + context.getExternalFilesDirs(null).drop(1).filterNotNull()
            .map { File(it.path.substringBefore("/Android/"), defaultPath.name) }
        val usable = defaults.firstOrNull { TARGET_PRODUCT in productsOf(it) } ?: defaults.firstOrNull { LEGACY_PRODUCT in productsOf(it) }
        return (usable ?: saved ?: defaultPath).absolutePath
    }

    /** Installs into [picked] if it's empty, or into a new "WoW Forever" folder inside it (e.g. an SD card's root). */
    fun installDirFor(picked: File): File =
        if (picked.listFiles().isNullOrEmpty()) picked else File(picked, defaultPath.name)

    fun save(context: Context, path: String) {
        prefs(context).edit().putString(KEY_GAME_PATH, path).apply()
    }

    fun isReady(context: Context, path: String = load(context)): Boolean =
        path.isNotEmpty() && status(context, path).isReady

    fun findGameRoot(picked: File): File? =
        sequenceOf(picked, picked.parentFile, File(picked, "WoW Forever"), File(picked, "World of Warcraft"))
            .filterNotNull()
            .firstOrNull { File(it, BUILD_INFO).isFile }

    fun freeSpaceBytes(path: String): Long =
        generateSequence(File(path)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

    private fun productsOf(root: File) = WowClientDownloader.installedProducts(File(root, BUILD_INFO))
}

@Composable
private fun QuickConfiguration(
    panel: Color,
    goldLine: Color,
    resolution: RenderResolution,
    context: Context,
    enabled: Boolean,
    onResolutionChanged: (RenderResolution) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, goldLine, RoundedCornerShape(5.dp)).background(panel).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(R.string.cf_launcher_quick_config), color = WowGold, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
        HorizontalDivider(color = goldLine)
        OptionMenu(stringResource(R.string.cf_launcher_resolution, resolution.label), Icons.Default.AspectRatio, RenderResolution.entries, resolution, { it.label }, enabled) {
            RenderResolution.save(context, it)
            onResolutionChanged(it)
        }
    }
}

@Composable
private fun InstallCard(isUpgrade: Boolean, gamePath: String, freeSpaceBytes: Long, enabled: Boolean, onChangeLocation: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .border(1.dp, WowGold.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2838).copy(alpha = 0.85f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Download, contentDescription = null, tint = WowGold, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                SectionTitle(if (isUpgrade) stringResource(R.string.cf_launcher_upgrade_card) else stringResource(R.string.cf_launcher_install_title), WowGold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isUpgrade) {
                    stringResource(R.string.cf_launcher_upgrade_description, FLAVOR_DIR)
                } else {
                    stringResource(R.string.cf_launcher_install_description)
                },
                fontSize = 12.sp,
                color = Color(0xFFCBD5E1),
                lineHeight = 16.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.cf_launcher_install_location, gamePath, freeSpaceBytes / 1e9),
                fontSize = 11.sp,
                color = WowSubtle,
            )
            if (!isUpgrade) {
                LinkButton(stringResource(R.string.cf_launcher_change_location), Icons.Default.FolderOpen, enabled = enabled, onClick = onChangeLocation)
                Text(
                    text = stringResource(R.string.cf_launcher_locate_existing),
                    fontSize = 11.sp,
                    color = WowSubtle,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, color: Color) {
    Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = color)
}

@Composable
private fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(0.85f).height(56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
        shape = RoundedCornerShape(14.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = text, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun LinkButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = WowMuted)
        Spacer(modifier = Modifier.width(6.dp))
        Text(text, fontSize = 10.sp, color = WowMuted)
    }
}

@Composable
private fun <T> OptionMenu(
    text: String,
    icon: ImageVector,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        LinkButton(text, icon, enabled) { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    trailingIcon = { if (option == selected) Icon(Icons.Default.Check, contentDescription = null, tint = WowGold) },
                    onClick = {
                        expanded = false
                        if (option != selected) onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun CheckItem(label: String, ready: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (ready) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ready) Color(0xFF48BB78) else Color(0xFFED8936),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = label, fontSize = 13.sp, color = if (ready) Color(0xFFCBD5E1) else Color(0xFFED8936))
    }
}

private class StorageAccessDeniedException(cause: Throwable) : Exception(cause)

private fun Throwable.isPermissionDenied() =
    message?.let { "EPERM" in it || "Operation not permitted" in it } == true

private const val PROTON_VERSION = "proton-11.0-90624-arm64ec"
private const val DXVK_VERSION = "2.4.1-wow-aarch64-test"

private typealias GpuProfile = WowGraphicsProfile

private fun detectWowGpu(context: Context): GpuProfile {
    val renderer = GPUInformation.getRenderer(context)
    val isAdreno8xx = GPUInformation.isAdreno8Elite(context) ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            listOf("SM8735", "SM8750", "SM8845", "SM8850").any { Build.SOC_MODEL.contains(it, ignoreCase = true) }) ||
        Build.HARDWARE.contains("sun", ignoreCase = true)
    return WowGraphicsProfile.detect(renderer, isAdreno8xx)
}

/**
 * Reshapes the GPU's 16:9 render budget to the current window's aspect ratio so the game fills
 * non-16:9 screens (e.g. a foldable's near-square inner display) instead of being letterboxed.
 * The pixel count stays the same as [baseSize], so GPU cost matches the 16:9 default.
 */
private fun fitScreenSizeToWindow(context: Context, baseSize: String): String {
    val (windowWidth, windowHeight) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    }
    return fitScreenSize(baseSize, windowWidth, windowHeight)
}

internal fun fitScreenSize(baseSize: String, windowWidth: Int, windowHeight: Int): String {
    if (windowWidth <= 0 || windowHeight <= 0) return baseSize
    val (baseWidth, baseHeight) = baseSize.split("x").map { it.toInt() }
    val aspect = maxOf(windowWidth, windowHeight).toFloat() / minOf(windowWidth, windowHeight)
    val height = sqrt(baseWidth * baseHeight / aspect)
    val width = height * aspect
    return "${(width / 2).roundToInt() * 2}x${(height / 2).roundToInt() * 2}"
}

private fun prepareLaunch(context: Context, gameRoot: File, gpu: GpuProfile, screenSize: String, classicForever: Boolean = false, onStatus: (String) -> Unit): String {
    BattleNetSignIn.removeLoginFileOrThrow(gameRoot)
    installBundledComponents(context, gpu, onStatus)

    check(File(gameRoot, BUILD_INFO).exists()) { context.getString(R.string.cf_launcher_missing_build_info, BUILD_INFO, gameRoot.absolutePath) }
    try {
        ensureGameConfig(gameRoot, screenSize, GameRegion.saved(context))
        installCameraZoomAddon(gameRoot, prefs(context).getFloat("camera_zoom", 2.6f))
        if (classicForever) {
            val contract = File(context.filesDir, "forever/contract.json")
            contract.parentFile?.mkdirs()
            require(!java.nio.file.Files.isSymbolicLink(contract.toPath())) { context.getString(R.string.cf_launcher_unsafe_contract_path) }
            val temporary = File.createTempFile("forever-contract-", ".tmp", contract.parentFile)
            context.assets.open("forever/contract.json").use { input -> temporary.outputStream().use(input::copyTo) }
            try {
                java.nio.file.Files.move(temporary.toPath(), contract.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                temporary.delete()
                throw IllegalStateException(context.getString(R.string.cf_launcher_install_contract_failed), e)
            }
            // Fail before credentials are staged or the game is started if native patching is unavailable.
            try {
                com.wowforever.launcher.ForeverPatchBridge
            } catch (e: LinkageError) {
                throw IllegalStateException(context.getString(R.string.cf_launcher_patch_unavailable), e)
            }
            ensureClassicForeverConfig(gameRoot, screenSize)
        }
    } catch (e: Exception) {
        if (e.isPermissionDenied()) throw StorageAccessDeniedException(e)
        throw e
    }

    val arm64Exe = File(gameRoot, "$FLAVOR_DIR/$EXE_NAME")
    BattleNetSignIn.removeLoginFile(gameRoot)
    val loginMode = if (classicForever) BattleNetSignIn.ServerMode.CLASSIC_FOREVER else BattleNetSignIn.ServerMode.OFFICIAL
    BattleNetSignIn.load(context, loginMode)?.let { login ->
        BattleNetSignIn.writeLoginFile(gameRoot, login)
        BattleNetSignIn.startLoginWatcher(gameRoot)
    }
    if (!arm64Exe.exists()) {
        try {
            WowClientDownloader.download(gameRoot, onStatus)
        } catch (e: Exception) {
            if (!arm64Exe.exists()) throw IllegalStateException(context.getString(R.string.cf_launcher_download_client_failed, EXE_NAME, e.message ?: ""), e)
            Timber.w(e, "Client update check failed, launching the existing $EXE_NAME")
        }
    }

    onStatus(context.getString(R.string.cf_launcher_configuring_container, gpu.label))
    val containerManager = ContainerManager(context)
    val config = containerConfig(context, gameRoot, gpu, screenSize).apply {
        put("execArgs", if (classicForever) "-d3d11 ${classicForeverConfigArgs()}" else "-d3d11")
    }
    val container = containerManager.getContainerById(CONTAINER_ID)
    if (container == null) {
        onStatus(context.getString(R.string.cf_launcher_create_prefix))
        containerManager.createContainer(CONTAINER_ID, config)
    } else {
        container.loadData(config)
        container.saveData()
    }
    check(containerManager.hasContainer(CONTAINER_ID)) { context.getString(R.string.cf_launcher_container_failed) }
    return CONTAINER_ID
}

private fun installCameraZoomAddon(gameRoot: File, zoom: Float) {
    val addon = File(gameRoot, "$FLAVOR_DIR/Interface/AddOns/WoWForeverCameraZoom")
    addon.mkdirs()
    File(addon, "WoWForeverCameraZoom.toc").writeText("## Title: WoW Forever Camera Zoom\n## Interface: 16001\nWoWForeverCameraZoom.lua\n")
    File(addon, "WoWForeverCameraZoom.lua").writeText(
        "local frame = CreateFrame(\"Frame\")\n" +
            "frame:RegisterEvent(\"PLAYER_ENTERING_WORLD\")\n" +
            "frame:SetScript(\"OnEvent\", function()\n" +
            "  C_Timer.After(1, function()\n" +
            "    SetCVar(\"cameraDistanceMaxZoomFactor\", \"${zoom.coerceIn(1f, 2.6f)}\")\n" +
            "    CameraZoomOut(50)\n" +
            "  end)\n" +
            "end)\n",
    )
}

private fun containerConfig(context: Context, gameRoot: File, gpu: GpuProfile, screenSize: String): JSONObject {
    val samsungEnv = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) " FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1" else ""
    val driverDir = File(context.filesDir, "contents/adrenotools/${gpu.driver}")
    val maliEnv = if (gpu.mali) " ADRENOTOOLS_DRIVER_PATH=${driverDir.path}/ ADRENOTOOLS_DRIVER_NAME=libvulkan_panfrost.so WINEDLLOVERRIDES=${WowGraphicsProfile.MALI_COMPILER_OVERRIDE}" else ""
    val envVars = "WRAPPER_MAX_IMAGE_COUNT=0 ZINK_DESCRIPTORS=lazy ZINK_DEBUG=compact,deck_emu MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB mesa_glthread=true WINEESYNC=0 MESA_VK_WSI_PRESENT_MODE=mailbox TU_DEBUG=${gpu.tuDebug} VKD3D_SHADER_MODEL=6_0 PULSE_LATENCY_MSEC=144$maliEnv$samsungEnv"
    val graphicsConfig = if (gpu.mali) {
        "version=${gpu.driver},adrenotoolsTurnip=1,${WowGraphicsProfile.MALI_GRAPHICS_OPTIONS},quality=high"
    } else {
        "version=${gpu.driver},adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high"
    }
    return JSONObject().apply {
        put("id", CONTAINER_ID)
        put("name", "WoW Forever")
        put("screenSize", screenSize)
        put("envVars", envVars)
        put("graphicsDriver", "Wrapper")
        put("graphicsDriverVersion", gpu.driver)
        put("graphicsDriverConfig", graphicsConfig)
        put("displayRenderer", "vulkan")
        put("dxwrapper", "dxvk-$DXVK_VERSION-1")
        put("dxwrapperConfig", if (gpu.mali) "version=$DXVK_VERSION-1,${WowGraphicsProfile.MALI_DXVK_OPTIONS}" else "version=$DXVK_VERSION-1")
        put("wineVersion", "$PROTON_VERSION-1")
        put("containerVariant", "bionic")
        put("fexcoreVersion", "2609-0")
        put("drives", "D:/storage/emulated/0/DownloadE:${File(context.filesDir.parentFile, "storage").path}G:${gameRoot.path}")
        put("executablePath", "G:\\$FLAVOR_DIR\\$EXE_NAME")
        put("execArgs", "-d3d11")
        put("showFPS", true)
        // Keep running in the background: a suspended client drops its Battle.net connection, e.g. while the
        // player fetches an authenticator code from another app.
        put("suspendPolicy", Container.SUSPEND_POLICY_NEVER)
        put("startupSelection", Container.STARTUP_SELECTION_AGGRESSIVE.toInt())
        put("wow64Mode", true)
        put("wincomponents", "direct3d=0,directsound=0,directinput8=0,directinput=0,directmusic=0,directshow=0,directplay=0,vcrun2010=0,wmdecoder=0,opengl=0")
    }
}

private val CONFIG_DEFAULTS = linkedMapOf(
    "agentUID" to "\"$TARGET_PRODUCT\"",
    "gxApi" to "\"D3D11\"",
    "textLocale" to "\"enUS\"",
    "audioLocale" to "\"enUS\"",
    "gxMaximize" to "\"1\"",
    "graphicsQuality" to "\"0\"",
    "ResampleQuality" to "\"0\"",
    "RenderScale" to "\"1\"",
    "farclip" to "\"1200\"",
    "horizonClip" to "\"1200\"",
    "RAIDfarclip" to "\"1200\"",
    "RAIDhorizonClip" to "\"1200\"",
    "shadowMode" to "\"0\"",
    "graphicsShadowQuality" to "\"0\"",
    "raidGraphicsShadowQuality" to "\"0\"",
    "worldBaseMip" to "\"0\"",
    "RAIDworldBaseMip" to "\"0\"",
    "graphicsTextureResolution" to "\"2\"",
    "raidGraphicsTextureResolution" to "\"2\"",
    "componentTextureLevel" to "\"0\"",
    "RAIDcomponentTextureLevel" to "\"0\"",
    "entityShadowFadeScale" to "\"0\"",
    "refraction" to "\"0\"",
    "groundEffectDensity" to "\"16\"",
    "GamePadEnable" to "\"1\"",
    "InputDeviceInterfaceStyle" to "\"1\"",
    // Answers the first-run Screen Narrator prompt, which otherwise blocks login.txt auto-login.
    "showScreenNarrationDialog" to "\"0\"",
    "accessibilityScreenNarrationEnabled" to "\"0\"",
)

internal fun ensureGameConfig(root: File, screenSize: String, region: GameRegion?) {
    val flavorDir = File(root, FLAVOR_DIR)
    flavorDir.mkdirs()
    val flavorInfo = File(flavorDir, ".flavor.info")
    if (!flavorInfo.exists()) {
        flavorInfo.writeText("Product Flavor!STRING:0\n$TARGET_PRODUCT\n")
    }
    // Handheld defaults are only written on first boot so in-game changes stick, with three exceptions that are
    // forced on every launch. gxApi: DXVK only works with D3D11, and a config copied from a Mac would otherwise
    // select Metal. Resolutions match the container, which the launcher sizes: WoW's "auto" picks a 720p size
    // because it sees a low-end Intel GPU via Wine, and saves that size on exit as if the player chose it.
    // The portal is the region picked in the launcher, or kept as is (filled from the install's region when
    // missing); without the Battle.net app to supply it, WoW otherwise stops at a region picker before login.
    val configWtf = File(root, CONFIG_WTF)
    val betaConfigWtf = File(root, "$LEGACY_FLAVOR_DIR/WTF/Config.wtf")
    if (!configWtf.exists() && betaConfigWtf.isFile) {
        // Carry the player's settings over from the beta, minus the lines that pointed it at the beta servers.
        configWtf.parentFile?.mkdirs()
        val betaOnly = listOf("SET portal ", "SET agentUID ", "SET CACHE-")
        val carried = betaConfigWtf.readLines().filterNot { line -> betaOnly.any { line.startsWith(it, ignoreCase = true) } }
        configWtf.writeText((carried + "SET agentUID ${CONFIG_DEFAULTS.getValue("agentUID")}").joinToString("\n") + "\n")
    }
    if (!configWtf.exists()) {
        configWtf.parentFile?.mkdirs()
        configWtf.writeText(CONFIG_DEFAULTS.entries.joinToString("\n") { "SET ${it.key} ${it.value}" } + "\n")
    }

    val forced = mapOf("gxApi" to CONFIG_DEFAULTS.getValue("gxApi"), "portal" to "\"${region?.name ?: portalOf(root)}\"") +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" }
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = configWtf.readLines()
    if (!original.containsAll(forcedLines)) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        configWtf.writeText((kept + forcedLines).joinToString("\n") + "\n")
    }
}

internal fun classicForeverConfigArgs() = "-config ClassicForever.wtf"
internal fun classicForeverMayApply(inspectionStatus: String, sessionActive: Boolean, processAlive: Boolean) =
    sessionActive && processAlive && inspectionStatus in setOf("VALIDATED", "ALREADY_PATCHED")
internal fun classicForeverStartupBudgetExpired(startedAtNanos: Long, nowNanos: Long) =
    nowNanos - startedAtNanos >= CLASSIC_FOREVER_STARTUP_BUDGET_NANOS

internal const val CLASSIC_FOREVER_STARTUP_BUDGET_NANOS = 10 * 60_000_000_000L

internal fun ensureClassicForeverConfig(root: File, screenSize: String) {
    val classic = File(root, "$FLAVOR_DIR/WTF/ClassicForever.wtf")
    classic.parentFile?.mkdirs()
    require(!java.nio.file.Files.isSymbolicLink(classic.toPath())) {
        app.gamenative.utils.LocaleHelper.localize("Unsafe Classic Forever config path.", "La ruta de configuración de Classic Forever no es segura.")
    }
    if (!classic.exists()) {
        val defaults = CONFIG_DEFAULTS.filterKeys { it != "agentUID" }
        classic.writeText(defaults.entries.joinToString("\n") { (key, value) -> "SET $key $value" } + "\n")
    }
    val forced = mapOf("gxApi" to "\"D3D11\"", "portal" to "\"auth.gpon.com.co\"") +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" }
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = classic.readLines()
    if (!original.containsAll(forcedLines)) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        classic.writeText((kept + forcedLines).joinToString("\n") + "\n")
    }
}

private object ForeverPatchWorker {
    private class Session {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        val scanActivation = ClassicForeverScanActivation()
        val scanRequestedAtNanos = java.util.concurrent.atomic.AtomicLong()
        @Volatile var processReady = false
        @Volatile var processIdentity: Pair<Int, Long>? = null
        var debugId: Long = 0L
        var eventHandler: ((Any) -> Unit)? = null
    }
    @Volatile private var active: Session? = null
    @Volatile private var worker: Thread? = null

    @Synchronized fun requestScan(debugId: Long): Boolean {
        val session = active ?: return false
        if (session.debugId != debugId || session.cancelled.get()) return false
        if (worker?.isAlive != true) return false
        if (session.scanActivation.isRequested) return true
        session.scanRequestedAtNanos.set(System.nanoTime())
        return session.scanActivation.arm { ClassicForeverPatchDebug.recordScanRequested(debugId, session.scanRequestedAtNanos.get()) }
    }

    @Synchronized fun scanIsActive(debugId: Long): Boolean {
        val session = active ?: return false
        val phase = ClassicForeverPatchDebug.snapshots.value.phase
        return session.debugId == debugId && session.scanActivation.isRequested && !session.cancelled.get() && worker?.isAlive == true &&
            phase in setOf(ClassicForeverPatchDebug.Phase.SEARCHING, ClassicForeverPatchDebug.Phase.STORE_FOUND, ClassicForeverPatchDebug.Phase.APPLYING, ClassicForeverPatchDebug.Phase.PATCHED)
    }

    @Synchronized fun stop() {
        val session = active
        if (session != null) {
            session.cancelled.set(true)
            unregisterEvents(session)
            ClassicForeverPatchDebug.end(session.debugId)
        } else {
            ClassicForeverPatchDebug.reset()
        }
        active = null
        worker?.interrupt()
        worker = null
    }

    @Synchronized fun start(context: Context, root: File) {
        stop()
        val session = Session()
        session.debugId = ClassicForeverPatchDebug.begin()
        active = session
        val loginSignal = ClassicForeverLoginSignal(
            File(root, "$FLAVOR_DIR/Logs/Connection.log"),
            onEvent = { event ->
                if (active === session && !session.cancelled.get()) {
                    ClassicForeverPatchDebug.recordConnectionEvent(session.debugId, event)
                    Timber.i(
                        "ClassicForever login event=%s attempt=%d code=%s eventMillis=%d readMillis=%d readNanos=%d",
                        event.kind.name, event.attempt, event.code?.toString() ?: "none",
                        event.eventWallMillis, event.readWallMillis, event.readMonotonicNanos,
                    )
                }
            },
            onFreshLoginError = { code ->
                app.gamenative.Diagnostics.report(
                    context, "login", code.toString(), "Fresh login error $code",
                    ClassicForeverPatchDebug.snapshots.value.entries.map { it.message },
                )
            },
        )
        val contract = File(context.filesDir, "forever/contract.json").absolutePath
        val exe = File(root, "$FLAVOR_DIR/$EXE_NAME").absolutePath
        val eventHandler: (Any) -> Unit = { stopSession(session) }
        session.eventHandler = eventHandler
        PluviaApp.events.on<AndroidEvent.ForceCloseApp, Unit>(eventHandler)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(eventHandler)
        worker = Thread({
            val loginObserver = Thread({
                while (active === session && !session.cancelled.get()) {
                    loginSignal.poll()
                    try { Thread.sleep(1_000) } catch (_: InterruptedException) { return@Thread }
                }
            }, "ClassicForeverLoginDiagnostics").apply { isDaemon = true; start() }
            var target: Pair<Int, Long>? = null
            var patched = false
            var lastNativeState: String? = null
            var scanAttempt = 0
            fun report(message: String, phase: ClassicForeverPatchDebug.Phase = ClassicForeverPatchDebug.Phase.ERROR) {
                if (session.cancelled.get() || active !== session) return
                ClassicForeverPatchDebug.setPhase(session.debugId, phase)
                ClassicForeverPatchDebug.add(session.debugId, message)
                if (phase == ClassicForeverPatchDebug.Phase.ERROR) app.gamenative.Diagnostics.report(
                    context, "patch", "patch_failed", message,
                    ClassicForeverPatchDebug.snapshots.value.entries.map { it.message },
                )
                Timber.i("Classic Forever patch status: %s", message)
            }
            fun logNativeResult(phase: String, result: JSONObject) {
                val coverage = result.optJSONObject("coverage")
                val status = result.optString("status", "ERROR").takeIf { it in setOf("VALIDATED", "PATCHED", "ALREADY_PATCHED", "NOT_FOUND", "INCOMPLETE", "REJECTED", "ERROR") } ?: "UNKNOWN"
                val errorKind = result.optString("errorKind", "none").takeIf { it.matches(Regex("[a-z_]{1,48}")) } ?: "unknown"
                val complete = coverage?.takeIf { it.has("complete") }?.optBoolean("complete")?.toString() ?: "n/a"
                val state = "$phase|$status|$errorKind|$complete"
                val shouldLog = state != lastNativeState
                lastNativeState = state
                fun count(name: String) = coverage?.takeIf { it.has(name) }?.optLong(name)?.toString() ?: "n/a"
                if (shouldLog) Timber.i(
                    "ClassicForever native phase=%s status=%s errorKind=%s readBytes=%s readOps=%s readErrors=%s complete=%s",
                    phase,
                    status,
                    errorKind,
                    count("readBytes"),
                    count("readOps"),
                    count("readErrors"),
                    complete,
                )
                if (phase == "inspect" || phase == "apply") {
                    ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_phase_result, phase, status, errorKind, count("readBytes"), count("readErrors"), complete))
                } else if (phase == "find") {
                    ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_process_discovery, status))
                }
            }
            fun nativeOperation(operation: ClassicForeverPatchDebug.Operation, call: () -> String): JSONObject {
                val started = ClassicForeverPatchDebug.operationBegin(session.debugId, operation)
                Timber.i("ClassicForever timing phase=%s beginNanos=%d", operation.name, started)
                try {
                    return JSONObject(call())
                } finally {
                    val ended = System.nanoTime()
                    ClassicForeverPatchDebug.operationEnd(session.debugId, operation, started, ended)
                    Timber.i(
                        "ClassicForever timing phase=%s endNanos=%d durationMs=%d",
                        operation.name, ended, (ended - started).coerceAtLeast(0L) / 1_000_000L,
                    )
                }
            }
            try {
                session.scanActivation.awaitWake(Long.MAX_VALUE)
                if (active === session && !session.cancelled.get()) Timber.i("ClassicForever process discovery and memory scanning started")
                while (active === session && !session.cancelled.get()) {
                    if (target != null && !isSameProcessAlive(target!!.first, target!!.second)) {
                        if (!patched) report(context.getString(R.string.cf_launcher_patch_process_exit))
                        return@Thread
                    }
                    if (!patched && classicForeverStartupBudgetExpired(session.scanRequestedAtNanos.get(), System.nanoTime())) {
                        report(context.getString(R.string.cf_launcher_patch_timeout))
                        return@Thread
                    }
                    val identity = target
                    if (identity == null) {
                        val attempt = ++scanAttempt
                        val elapsed = (System.nanoTime() - session.scanRequestedAtNanos.get()).coerceAtLeast(0L) / 1_000_000L
                        val scanText = context.getString(R.string.cf_launcher_scan_start, attempt, elapsed)
                        ClassicForeverPatchDebug.add(session.debugId, scanText)
                        Timber.i("ClassicForever %s", scanText)
                        val found = nativeOperation(ClassicForeverPatchDebug.Operation.FIND) {
                            com.wowforever.launcher.ForeverPatchBridge.findOwnedGameProcesses(exe)
                        }
                        logNativeResult("find", found)
                        when (found.optString("status")) {
                            "INCOMPLETE" -> Unit
                            "NOT_FOUND" -> {
                                if (found.has("errorKind")) {
                                    report(context.getString(R.string.cf_launcher_patch_discovery_rejected)); return@Thread
                                }
                            }
                            "VALIDATED" -> {
                                val candidates = found.optJSONArray("candidates")
                                if (candidates?.length() == 1) {
                                    val c = candidates.getJSONObject(0)
                                    val pid = c.optInt("pid"); val ticks = c.optLong("startTicks")
                                    if (pid > 0 && ticks > 0) {
                                         target = pid to ticks
                                         session.processIdentity = target
                                          session.processReady = true
                                          ClassicForeverPatchDebug.setScanReady(session.debugId)
                                          ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.SEARCHING)
                                          ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_process_found))
                                         continue
                                     }
                                }
                            }
                            else -> { report(context.getString(R.string.cf_launcher_patch_discovery_failed)); return@Thread }
                        }
                    } else {
                        val (pid, ticks) = identity
                        val applyAttempt = ++scanAttempt
                        val applyElapsed = (System.nanoTime() - session.scanRequestedAtNanos.get()).coerceAtLeast(0L) / 1_000_000L
                        val applyStart = context.getString(R.string.cf_launcher_apply_start, applyAttempt, applyElapsed)
                        ClassicForeverPatchDebug.add(session.debugId, applyStart)
                        Timber.i("Classic Forever %s", applyStart)
                        if (!patched && classicForeverStartupBudgetExpired(session.scanRequestedAtNanos.get(), System.nanoTime())) {
                            report(context.getString(R.string.cf_launcher_patch_inspect_timeout))
                            return@Thread
                        }
                        if (!patched) ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.APPLYING)
                        if (active !== session || session.cancelled.get() || !isSameProcessAlive(pid, ticks)) return@Thread
                        val applied = nativeOperation(ClassicForeverPatchDebug.Operation.APPLY) {
                            com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame(pid, ticks, exe, contract, true)
                        }
                        logNativeResult("apply", applied)
                        val appliedStatus = applied.optString("status", "ERROR").takeIf { it in setOf("PATCHED", "ALREADY_PATCHED", "NOT_FOUND", "INCOMPLETE", "REJECTED", "ERROR") } ?: "UNKNOWN"
                        val writeAttempted = applied.optInt("writeAttempts", 0) > 0 ||
                            applied.optLong("bytesWritten", 0L) > 0L ||
                            applied.optInt("possiblePartialWrites", 0) > 0 ||
                            applied.optBoolean("mutationUnknown", false)
                        if (appliedStatus in setOf("NOT_FOUND", "INCOMPLETE") && !writeAttempted) {
                            // Read-only misses and incomplete scans are retried on the next cycle.
                            if (patched) {
                                report(context.getString(R.string.cf_launcher_patch_not_verified, appliedStatus), ClassicForeverPatchDebug.Phase.SEARCHING)
                            } else {
                                ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.SEARCHING)
                            }
                        } else if (appliedStatus !in setOf("PATCHED", "ALREADY_PATCHED")) {
                            report(context.getString(R.string.cf_launcher_patch_failed, appliedStatus)); return@Thread
                        } else {
                            if (active !== session || session.cancelled.get() || !isSameProcessAlive(pid, ticks)) return@Thread
                            val firstVerifiedPatch = !patched
                            patched = true
                            if (firstVerifiedPatch) report(context.getString(R.string.cf_launcher_patch_verified, appliedStatus), ClassicForeverPatchDebug.Phase.PATCHED)
                            else ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.PATCHED)
                        }
                    }
                    if (patched) Thread.sleep(5_000L)
                    else Thread.sleep(500L)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                if (active === session && !session.cancelled.get()) { Timber.e("Classic Forever patch worker failed (%s)", e.javaClass.simpleName); ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_patch_worker_error, e.javaClass.simpleName)); report(context.getString(R.string.cf_launcher_patch_worker_failed)) }
            } finally {
                loginObserver.interrupt()
                if (active === session && session.cancelled.get()) unregisterEvents(session)
            }
        }, "classic-forever-patch").also { it.isDaemon = true; it.start() }
        requestScan(session.debugId)
    }

    @Synchronized private fun stopSession(session: Session) {
        if (active === session) stop()
    }

    @Synchronized private fun unregisterEvents(session: Session) {
        val handler = session.eventHandler ?: return
        session.eventHandler = null
        PluviaApp.events.off<AndroidEvent.ForceCloseApp, Unit>(handler)
        PluviaApp.events.off<AndroidEvent.GuestProgramTerminated, Unit>(handler)
    }

    private fun isSameProcessAlive(pid: Int, startTicks: Long): Boolean = try {
        val stat = File("/proc/$pid/stat").readText()
        val fields = stat.substring(stat.lastIndexOf(')') + 1).trim().split(Regex("\\s+"))
        fields.size > 19 && fields[19].toLongOrNull() == startTicks
    } catch (_: Exception) { false }
}

internal fun requestClassicForeverScan(sessionId: Long): Boolean = ForeverPatchWorker.requestScan(sessionId)
internal fun classicForeverScanActive(sessionId: Long): Boolean = ForeverPatchWorker.scanIsActive(sessionId)

/** One-shot scan request with a latched wake, so arming before or during worker wait cannot lose a notification. */
internal class ClassicForeverScanActivation {
    private val claimed = java.util.concurrent.atomic.AtomicBoolean()
    private val wake = java.util.concurrent.CountDownLatch(1)
    val isRequested: Boolean get() = wake.count == 0L

    fun arm(onArmed: () -> Unit): Boolean {
        if (!claimed.compareAndSet(false, true)) return false
        onArmed()
        wake.countDown()
        return true
    }

    fun awaitWake(timeoutMillis: Long): Boolean = wake.await(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
}

private val RESOLUTION_KEYS = listOf("gxFullscreenResolution", "gxWindowedResolution")

private const val CONFIG_WTF = "$FLAVOR_DIR/WTF/Config.wtf"

// The portal Config.wtf already points at, else the install's region from .build.info.
private fun portalOf(root: File) =
    File(root, CONFIG_WTF).takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("SET portal ", ignoreCase = true) }
        ?.substringAfter(" ")?.substringAfter(" ")?.trim('"')?.takeIf { it.isNotBlank() }
        ?: WowClientDownloader.readBuildInfo(File(root, BUILD_INFO))?.get("Branch")?.takeIf { it.isNotBlank() }?.uppercase() ?: "US"

private fun installBundledComponents(context: Context, gpu: GpuProfile, onStatus: (String) -> Unit) {
    installDriver(context, "Turnip-WoW-scheduler-test", "turnip-wow-scheduler-test.zip", onStatus)
    installDriver(context, "Turnip-V32-RP6sched", "turnip-V32-RP6sched.zip", onStatus)
    if (gpu.mali) installDriver(context, gpu.driver, WowGraphicsProfile.panvkVersion(gpu.driver).asset, onStatus)

    val protonDir = File(ImageFs.getSharedProtonDir(context), PROTON_VERSION)
    if (!File(protonDir, "profile.json").exists() || !File(protonDir, "bin/wine").exists()) {
        onStatus(context.getString(R.string.cf_launcher_extract_proton))
        check(extractBundledWcp(context, "$PROTON_VERSION.wcp", protonDir)) { context.getString(R.string.cf_launcher_extract_components_failed) }
        File(protonDir, "bin").listFiles()?.forEach {
            it.setExecutable(true, false)
            it.setReadable(true, false)
        }
    }

    val dxvkDir = File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_DXVK), DXVK_VERSION)
    if (!File(dxvkDir, "profile.json").exists()) {
        onStatus(context.getString(R.string.cf_launcher_extract_dxvk))
        if (!extractBundledWcp(context, "dxvk-$DXVK_VERSION.wcp", dxvkDir)) Timber.e("Failed to extract DXVK")
    }

    ImageFsInstaller.ensureBionicLib(context, ImageFs.find(context).rootDir)
    ContentsManager(context).syncContents()
}

private fun installDriver(context: Context, driverName: String, assetZip: String, onStatus: (String) -> Unit) {
    val driverDir = File(context.filesDir, "contents/adrenotools/$driverName")
    if (WowGraphicsProfile.PANVK_VERSIONS.any { it.driver == driverName }) {
        if (!PanvkRuntimeFiles.isValidInstall(driverName, driverDir)) {
            onStatus(context.getString(R.string.cf_launcher_repair_panvk))
            FileUtils.delete(driverDir)
            driverDir.mkdirs()
            val extracted = try {
                FileUtils.extractZipFromAssets(context, "bundled_components/$assetZip", driverDir)
            } catch (e: Exception) {
                throw IllegalStateException(context.getString(R.string.cf_launcher_extract_panvk_failed, assetZip), e)
            }
            check(extracted && PanvkRuntimeFiles.isValidInstall(driverName, driverDir)) {
                context.getString(R.string.cf_launcher_panvk_invalid, assetZip)
            }
        }
        return
    }
    if (!File(driverDir, "meta.json").exists()) {
        onStatus(context.getString(R.string.cf_launcher_install_driver, driverName))
        driverDir.mkdirs()
        if (!FileUtils.extractZipFromAssets(context, "bundled_components/$assetZip", driverDir)) {
            Timber.e("Error extracting driver $driverName from $assetZip")
        }
    }
}

private fun extractBundledWcp(context: Context, assetName: String, destination: File): Boolean {
    destination.mkdirs()
    return TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "bundled_components/$assetName", destination)
}

@Composable
private fun ClassicForeverRemoteBuildNotice(
    remoteVersion: String?,
    snapshot: ClassicForeverStatusSnapshot?,
    now: Long,
) {
    if (remoteVersion == null) return
    val admission = if (snapshot?.isCurrent(now) == true) {
        snapshot.feed.buildAdmission(remoteVersion)
    } else {
        BuildAdmission.UNKNOWN
    }
    val message = when (admission) {
        BuildAdmission.ANNOUNCED -> stringResource(R.string.cf_launcher_cf_build_announced, remoteVersion)
        BuildAdmission.NOT_ANNOUNCED -> stringResource(R.string.cf_launcher_cf_build_not_announced, remoteVersion)
        BuildAdmission.UNKNOWN -> stringResource(R.string.cf_launcher_cf_build_unknown, remoteVersion)
    }
    Text(message, color = if (admission == BuildAdmission.ANNOUNCED) Color(0xFFE4D5B8) else WowGold, fontSize = 9.sp, lineHeight = 11.sp)
}
