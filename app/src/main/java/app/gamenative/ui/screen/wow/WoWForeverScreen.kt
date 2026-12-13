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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.gamenative.BuildConfig
import app.gamenative.R
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.component.ControllerModalInput
import app.gamenative.ui.component.ControllerDialogActions
import app.gamenative.ui.component.ControllerNavigationLegend
import app.gamenative.ui.component.ControllerNavigation
import app.gamenative.ui.component.controllerPopupInput
import app.gamenative.ui.component.focusHighlight
import app.gamenative.ui.screen.wow.WowClientDownloader.BUILD_INFO
import app.gamenative.ui.screen.wow.WowClientDownloader.EXE_NAME
import app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_PRODUCT
import app.gamenative.ui.screen.wow.WowClientDownloader.TARGET_PRODUCT
import app.gamenative.ui.screen.wow.addons.ForeverAddonsScreen
import app.gamenative.ui.screen.wow.assistant.AssistantSettings
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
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
import com.winlator.core.GPUInformation
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import org.json.JSONObject
import timber.log.Timber
import java.io.File

object WoWLauncherState {
    var shouldAutoLaunch = false
}

private const val READY_STATUS = "Ready to launch"

internal enum class LauncherBackground(
    val preferenceValue: String,
    val labelRes: Int,
    val drawableRes: Int,
) {
    ORIGINAL("original", R.string.cf_launcher_background_original, R.drawable.classic_forever_background),
    ORGRIMMAR("orgrimmar", R.string.cf_launcher_background_orgrimmar, R.drawable.wow_background_orgrimmar),
    STORMWIND("stormwind", R.string.cf_launcher_background_stormwind, R.drawable.wow_background_stormwind),
    BOOTY_BAY("booty_bay", R.string.cf_launcher_background_booty_bay, R.drawable.wow_background_booty_bay);

    companion object {
        fun fromPreference(value: String?): LauncherBackground =
            entries.firstOrNull { it.preferenceValue == value } ?: ORIGINAL
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WoWForeverScreen(
    onLaunch: (appId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var overlayAccess by remember {
        mutableStateOf(
            context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
                .getString("overlay_access", "gesture") ?: "gesture"
        )
    }
    val detectedGpu = remember { detectWowGpu(context) }
    var maliDriver by remember {
        val savedDriver = prefs(context).getString("panvk_driver", null)
        val selectedDriver = when {
            savedDriver == null -> WowGraphicsProfile.PANVK_BETA_DRIVER
            savedDriver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER -> WowGraphicsProfile.SYSTEM_VULKAN_DRIVER
            else -> WowGraphicsProfile.panvkVersion(savedDriver).driver
        }
        mutableStateOf(WowGraphicsProfile.MALI_DRIVER_OPTIONS.first { it.driver == selectedDriver })
    }
    val maliDriverLabel = if (maliDriver.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) {
        context.getString(R.string.cf_launcher_system_vulkan)
    } else maliDriver.label
    val gpu = remember(detectedGpu, maliDriver) {
        if (detectedGpu.mali) detectedGpu.copy(driver = maliDriver.driver) else detectedGpu
    }

    var gamePath by remember { mutableStateOf(GamePath.load(context)) }
    var files by remember { mutableStateOf(GamePath.Status()) }
    var gameFilesSize by remember { mutableStateOf<Long?>(null) }
    var gameFilesSizeRevision by remember { mutableIntStateOf(0) }
    var isLaunching by remember { mutableStateOf(false) }
    var launchJob by remember { mutableStateOf<Job?>(null) }
    var serverMode by remember {
        val saved = context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
        mutableStateOf(saved.getString("server_mode", null)?.let { runCatching { BattleNetSignIn.ServerMode.valueOf(it) }.getOrNull() }
            ?: if (saved.getBoolean("classic_forever", false)) BattleNetSignIn.ServerMode.CLASSIC_FOREVER else BattleNetSignIn.ServerMode.OFFICIAL)
    }
    val classicForever = serverMode == BattleNetSignIn.ServerMode.CLASSIC_FOREVER
    var launcherBackground by remember {
        mutableStateOf(
            LauncherBackground.fromPreference(
                context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
                    .getString("launcher_background", LauncherBackground.ORIGINAL.preferenceValue)
            )
        )
    }
    var hasSavedLogin by remember(serverMode) { mutableStateOf(BattleNetSignIn.load(context, serverMode) != null) }
    var region by remember(gamePath, files) { mutableStateOf(GameRegion.current(context, gamePath)) }
    var resolution by remember { mutableStateOf(RenderResolution.current(context, gpu.screenSize)) }
    var graphicsQuality by remember { mutableStateOf(WowGraphicsQuality.saved(context)) }
    var renderScalePercent by remember { mutableIntStateOf(prefs(context).getInt(RENDER_SCALE_PERCENT, DEFAULT_RENDER_SCALE_PERCENT)) }
    var cameraZoom by remember {
        mutableFloatStateOf(prefs(context).getFloat("camera_zoom", DEFAULT_CAMERA_ZOOM).coerceIn(CAMERA_ZOOM_RANGE))
    }
    var showLoginDialog by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(READY_STATUS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var versionStatus by remember { mutableStateOf<WowClientDownloader.VersionCheckResult?>(null) }
    var isCheckingVersion by remember { mutableStateOf(false) }
    val classicStatusStore = remember(context) { ClassicForeverStatusStore(context) }
    var classicStatus by remember { mutableStateOf<ClassicForeverStatusSnapshot?>(null) }
    var foreverPlusPlayers by remember { mutableStateOf<Int?>(null) }
    var foreverEuPlayers by remember { mutableStateOf<Int?>(null) }
    var statusClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var classicLocalBuild by remember(gamePath, classicForever) { mutableStateOf<String?>(null) }
    var classicBuildRevision by remember { mutableIntStateOf(0) }
    var isRefreshingClassicStatus by remember { mutableStateOf(false) }
    var classicStatusJob by remember { mutableStateOf<Job?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf("") }
    var downgradeResult by remember(gamePath, classicForever) { mutableStateOf<String?>(null) }
    var showDowngradeDialog by remember { mutableStateOf(false) }
    var downgradeVersions by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoadingDowngradeVersions by remember { mutableStateOf(false) }
    var downgradeVersionsError by remember { mutableStateOf(false) }
    var downgradeVersionsPath by remember { mutableStateOf<String?>(null) }
    var downgradeVersionsJob by remember { mutableStateOf<Job?>(null) }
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
    var showFeedback by remember { mutableStateOf(false) }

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

    LaunchedEffect(serverMode) {
        foreverPlusPlayers = null
        foreverEuPlayers = null
        when (serverMode) {
            BattleNetSignIn.ServerMode.FOREVER_PLUS -> {
                while (isActive) {
                    foreverPlusPlayers = ForeverPlusStatus.fetchPlayers()
                    delay(30_000)
                }
            }
            BattleNetSignIn.ServerMode.FOREVER_EU -> {
                while (isActive) {
                    foreverEuPlayers = ForeverEuStatus.fetchPlayers()
                    delay(30_000)
                }
            }
            else -> Unit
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
        if (isLaunching || isUpdating || files.isWrongGame) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isLaunching = true
        val diagnosticsSessionId = app.gamenative.Diagnostics.beginGameSession(
            context, File(gamePath), region.name, when (serverMode) {
                BattleNetSignIn.ServerMode.OFFICIAL -> "official"
                BattleNetSignIn.ServerMode.CLASSIC_FOREVER -> "private"
                BattleNetSignIn.ServerMode.FOREVER_PLUS -> "forever_plus"
                BattleNetSignIn.ServerMode.FOREVER_EU -> "forever_eu"
            },
            GPUInformation.getRenderer(context), gpu.driver,
        )
        ForeverPatchWorker.stop()
        BattleNetSignIn.removeLoginFile(File(gamePath))
        errorMessage = null
        statusText = context.getString(R.string.cf_launcher_preparing)

        val launchMode = serverMode
        launchJob = scope.launch {
            try {
                val screenSize = if (gpu.mali) "960x424" else fitScreenSizeToWindow(context, resolution.size)
                val launchRenderScalePercent = renderScalePercent
                val containerId = withContext(Dispatchers.IO) {
                    prepareLaunch(context, File(gamePath), gpu, screenSize, launchMode, graphicsQuality, launchRenderScalePercent) { msg ->
                        scope.launch(Dispatchers.Main) { statusText = msg }
                    }
                }
                // Watch for login before Wine can submit the saved credentials.
                if (launchMode != BattleNetSignIn.ServerMode.OFFICIAL) ForeverPatchWorker.start(context, File(gamePath), diagnosticsSessionId, launchMode)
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
                app.gamenative.Diagnostics.reportLaunchFailure(context, e.message ?: "WoW launch failed")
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

    fun downloadGameFiles(source: String, failure: String, work: suspend (File, (String) -> Unit) -> Unit, onSuccess: () -> Unit) {
        if (isUpdating || isLaunching) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        val root = File(gamePath)
        isUpdating = true
        app.gamenative.Diagnostics.setGameContext(
            context, root, region.name, when (serverMode) {
                BattleNetSignIn.ServerMode.OFFICIAL -> "official"
                BattleNetSignIn.ServerMode.CLASSIC_FOREVER -> "private"
                BattleNetSignIn.ServerMode.FOREVER_PLUS -> "forever_plus"
                BattleNetSignIn.ServerMode.FOREVER_EU -> "forever_eu"
            },
            GPUInformation.getRenderer(context), gpu.driver,
        )
        updateStatusText = context.getString(R.string.cf_launcher_connecting)
        errorMessage = null
        downgradeResult = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work(root) { msg -> scope.launch(Dispatchers.Main) { updateStatusText = msg } }
                }
                isUpdating = false
                gameFilesSizeRevision++
                if (File(gamePath) == root) onSuccess()
            } catch (cancelled: CancellationException) {
                isUpdating = false
                throw cancelled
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
            val unsupportedClassicBuild = classicForever && classicStatus?.isCurrent() == true &&
                classicStatus?.feed?.buildAdmission(target.remoteVersion) == BuildAdmission.NOT_ANNOUNCED
            if (!unsupportedClassicBuild) launchGame()
        }
    }

    val canDowngrade = !isLaunching && !isUpdating && files.hasStorageAccess && files.hasForever
    val availableGameUpdate = versionStatus?.takeIf { it.isOutdated && !files.needsInstall }

    fun showDowngradeVersions() {
        if (!canDowngrade || isLoadingDowngradeVersions) return
        val requestedPath = gamePath
        downgradeVersionsPath = requestedPath
        downgradeVersions = emptyList()
        downgradeVersionsError = false
        isLoadingDowngradeVersions = true
        showDowngradeDialog = true
        downgradeVersionsJob = scope.launch {
            try {
                val installedVersion = withContext(Dispatchers.IO) {
                    WowClientDownloader.readClassicForeverBuild(File(requestedPath, BUILD_INFO))
                } ?: error(context.getString(R.string.cf_launcher_downgrade_local_unknown))
                WowClientDownloader.olderClientVersions(installedVersion).collect { versions ->
                    if (downgradeVersionsJob == coroutineContext[Job] && showDowngradeDialog && gamePath == requestedPath) downgradeVersions = versions
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Timber.e(e, "Could not list older WoW client versions")
                if (downgradeVersionsJob == coroutineContext[Job] && showDowngradeDialog && gamePath == requestedPath) downgradeVersionsError = true
            } finally {
                if (downgradeVersionsJob == coroutineContext[Job]) isLoadingDowngradeVersions = false
            }
        }
    }

    fun performDowngrade(target: String) {
        val requestedPath = downgradeVersionsPath ?: return
        if (!showDowngradeDialog || requestedPath != gamePath || !canDowngrade) return
        showDowngradeDialog = false
        downgradeVersionsJob?.cancel()
        downgradeVersionsJob = null
        isLoadingDowngradeVersions = false
        downloadGameFiles("downgrade", context.getString(R.string.cf_launcher_downgrade_failed), { root, onStatus ->
            check(root.absoluteFile == File(requestedPath).absoluteFile) { context.getString(R.string.cf_launcher_downgrade_list_error) }
            WowClientDownloader.downgradeClassicForever(root, target, onStatus)
        }) {
            checkFiles()
            classicBuildRevision++
            versionStatus = null
            checkVersionStatus()
            downgradeResult = context.getString(R.string.cf_launcher_downgrade_restored, target)
        }
    }

    fun dismissDowngradeDialog() {
        showDowngradeDialog = false
        downgradeVersionsJob?.cancel()
        downgradeVersionsJob = null
        downgradeVersions = emptyList()
        isLoadingDowngradeVersions = false
        downgradeVersionsError = false
        downgradeVersionsPath = null
    }

    LaunchedEffect(gamePath) {
        if (downgradeVersionsPath != null && downgradeVersionsPath != gamePath) dismissDowngradeDialog()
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
                if (serverMode == BattleNetSignIn.ServerMode.OFFICIAL) fetchVersionStatus() else checkVersionStatus()
                Timber.i("WoWForeverScreen LaunchedEffect: isOutdated=${versionStatus?.isOutdated}")
                WoWLauncherState.shouldAutoLaunch = false
                if (serverMode == BattleNetSignIn.ServerMode.OFFICIAL && versionStatus?.isOutdated == true) {
                    PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                } else {
                    launchGame()
                }
            }
        }
    }

    LaunchedEffect(Unit) { checkAppUpdate() }

    val panel = Color(0xD9161A1D)
    @Composable
    fun LocalChatToggle() {
        val settings = remember { AssistantSettings(context) }
        var enabled by remember { mutableStateOf(settings.chatEnabled) }
        OutlinedButton(
            onClick = { enabled = !enabled; settings.chatEnabled = enabled },
            modifier = Modifier.fillMaxWidth().height(56.dp).background(panel, RoundedCornerShape(5.dp)).focusHighlight(RoundedCornerShape(5.dp)),
            shape = RoundedCornerShape(5.dp), contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text(stringResource(R.string.cf_local_dictation), Modifier.weight(1f), color = WowGold)
            Switch(
                checked = enabled,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = WowForeverDialogStyle.ink,
                    checkedTrackColor = WowForeverDialogStyle.gold,
                    uncheckedThumbColor = WowForeverDialogStyle.muted,
                    uncheckedTrackColor = WowForeverDialogStyle.background,
                    uncheckedBorderColor = WowForeverDialogStyle.border,
                ),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
    val goldLine = Color(0xFFC69A48)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0C1115))) {
        Box(Modifier.fillMaxSize()) {
            Image(painterResource(launcherBackground.drawableRes), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xD9000000), Color.Transparent, Color(0x99000000)))))
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(52.dp).background(Color(0xB3101215)).padding(start = 12.dp, top = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).padding(start = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    var showServers by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { showServers = true }, enabled = !isLaunching && !isUpdating, modifier = Modifier.height(36.dp).focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 10.dp), shape = RoundedCornerShape(5.dp)) {
                            Text(stringResource(R.string.cf_launcher_server, when (serverMode) {
                                BattleNetSignIn.ServerMode.OFFICIAL -> stringResource(R.string.cf_launcher_official)
                                BattleNetSignIn.ServerMode.CLASSIC_FOREVER -> stringResource(R.string.cf_launcher_classic_forever)
                                BattleNetSignIn.ServerMode.FOREVER_PLUS -> serverMode.label
                                BattleNetSignIn.ServerMode.FOREVER_EU -> serverMode.label
                            }), color = WowGold, fontSize = 12.sp, maxLines = 1)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = WowGold)
                        }
                        DropdownMenu(expanded = showServers, onDismissRequest = { showServers = false }, modifier = Modifier.controllerPopupInput { showServers = false }) {
                            BattleNetSignIn.ServerMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)),
                                     text = { Text(when (mode) {
                                         BattleNetSignIn.ServerMode.OFFICIAL -> stringResource(R.string.cf_launcher_official)
                                         BattleNetSignIn.ServerMode.CLASSIC_FOREVER -> stringResource(R.string.cf_launcher_classic_forever)
                                         BattleNetSignIn.ServerMode.FOREVER_PLUS -> mode.label
                                         BattleNetSignIn.ServerMode.FOREVER_EU -> mode.label
                                     }) },
                                    trailingIcon = { if (serverMode == mode) Icon(Icons.Default.Check, contentDescription = null, tint = WowGold) },
                                    onClick = {
                                        showServers = false
                                        serverMode = mode
                                        context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit()
                                            .putString("server_mode", mode.name)
                                            .putBoolean("classic_forever", mode == BattleNetSignIn.ServerMode.CLASSIC_FOREVER).apply()
                                        hasSavedLogin = BattleNetSignIn.load(context, mode) != null
                                    },
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = { showAddons = true }, modifier = Modifier.height(36.dp).focusHighlight(ButtonDefaults.textShape)) { Text("ADDONS", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
                if (classicForever) TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.gg/mjVnZdKYX"))) }, modifier = Modifier.height(36.dp).focusHighlight(ButtonDefaults.textShape)) { Text("DISCORD", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
                if (serverMode == BattleNetSignIn.ServerMode.FOREVER_PLUS || serverMode == BattleNetSignIn.ServerMode.FOREVER_EU) TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (serverMode == BattleNetSignIn.ServerMode.FOREVER_EU) "https://foreverwow.biz" else "https://wowforeverplus.net/"))) }, modifier = Modifier.height(36.dp).focusHighlight(ButtonDefaults.textShape)) { Text("WEB", color = Color(0xFFF3E6C8), fontSize = 11.sp) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 36.dp, vertical = 10.dp)) {
                val compact = maxHeight < 560.dp || maxWidth < 760.dp
                val mainPanelWidth = (maxWidth * if (compact) 0.52f else 0.58f).coerceAtMost(if (compact) 390.dp else 480.dp)
                val quickPanelWidth = (maxWidth * 0.25f).coerceAtMost(if (compact) 190.dp else 210.dp)
                val playersSuffix = when (serverMode) {
                    BattleNetSignIn.ServerMode.FOREVER_PLUS -> " · ${stringResource(R.string.cf_launcher_forever_plus_players_online, foreverPlusPlayers?.toString() ?: "—")}"
                    BattleNetSignIn.ServerMode.FOREVER_EU -> " · ${stringResource(R.string.cf_launcher_forever_plus_players_online, foreverEuPlayers?.toString() ?: "—")}"
                    else -> ""
                }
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
                                    Text(statusLabel, Modifier.weight(1f), color = if (fresh && classicStatus?.feed?.let { it.login == true && it.world == true } == true) Color(0xFF85D54A) else Color(0xFFE4D5B8), fontSize = 10.sp, maxLines = 1)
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
                                Button(onClick = { when { !files.hasStorageAccess -> StorageUtils.requestManageExternalStoragePermission(context); files.needsInstall -> performInstall(); else -> launchGame() } }, enabled = !isLaunching && !isUpdating && (!files.hasStorageAccess || files.needsInstall || !files.isWrongGame), modifier = Modifier.weight(1f).fillMaxHeight().focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = WowBronze), shape = RoundedCornerShape(5.dp)) {
                                    Icon(if (files.needsInstall) Icons.Default.Download else Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(when { !files.hasStorageAccess -> R.string.cf_launcher_allow_files; files.needsInstall -> if (files.isLegacyBeta) R.string.cf_launcher_update_client else R.string.cf_launcher_install_game; else -> R.string.cf_launcher_play }), fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.width(122.dp).fillMaxHeight().focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(5.dp)) { Text(stringResource(R.string.cf_launcher_game_files), color = WowGold, fontSize = 10.sp, maxLines = 1) }
                            }
                            ClientDowngradeControl(classicForever, classicLocalBuild, canDowngrade, ::showDowngradeVersions)
                            if (availableGameUpdate != null) {
                                TextButton(onClick = ::performUpdate, enabled = canPlay, modifier = Modifier.fillMaxWidth().height(30.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text(stringResource(R.string.cf_launcher_update_game), color = WowGold, fontSize = 10.sp)
                                }
                            }
                            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                                when {
                                    errorMessage != null -> Text(errorMessage!!, color = WowError, fontSize = 11.sp, lineHeight = 15.sp)
                                    isUpdating -> Text(updateStatusText, color = WowGold, fontSize = 11.sp, lineHeight = 15.sp)
                                    isLaunching -> Text(statusText, color = WowGold, fontSize = 11.sp, lineHeight = 15.sp)
                                    else -> downgradeResult?.let { Text(it, color = WowGold, fontSize = 11.sp, lineHeight = 15.sp) }
                                }
                                if (classicForever) ClassicForeverBuildNotices(classicLocalBuild, availableGameUpdate?.remoteVersion, classicStatus, statusClock)
                                appUpdate?.let { update ->
                                    TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.fillMaxWidth().focusHighlight(ButtonDefaults.textShape)) {
                                        Text(stringResource(R.string.cf_launcher_app_update_available, update.version) + " · " + stringResource(R.string.cf_launcher_app_update_whats_new), color = WowGold, fontSize = 10.sp)
                                    }
                                }
                                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.cf_launcher_server, serverMode.label) + playersSuffix, Modifier.weight(1f), color = Color(0xFFE9DCC6), fontSize = 10.sp, lineHeight = 14.sp)
                                }
                            }
                            if (isUpdating) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = WowGold)
                        }
                        Column(Modifier.width(quickPanelWidth).align(Alignment.Bottom)) {
                             OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.fillMaxWidth().height(56.dp).background(panel, RoundedCornerShape(5.dp)).focusHighlight(RoundedCornerShape(5.dp)), shape = RoundedCornerShape(5.dp)) {
                                 Icon(Icons.Default.Settings, contentDescription = null, tint = WowGold)
                                 Spacer(Modifier.width(8.dp))
                                 Text(stringResource(R.string.cf_launcher_settings), color = WowGold)
                             }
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
                            Button(onClick = { when { !files.hasStorageAccess -> StorageUtils.requestManageExternalStoragePermission(context); files.needsInstall -> performInstall(); else -> launchGame() } }, enabled = !isLaunching && !isUpdating && (!files.hasStorageAccess || files.needsInstall || !files.isWrongGame), modifier = Modifier.weight(1f).height(40.dp).focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = WowBronze), shape = RoundedCornerShape(5.dp)) {
                                Icon(if (files.needsInstall) Icons.Default.Download else Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isLaunching) statusText else stringResource(when { isUpdating -> R.string.cf_launcher_updating; !files.hasStorageAccess -> R.string.cf_launcher_allow_files; files.needsInstall -> if (files.isLegacyBeta) R.string.cf_launcher_update_client else R.string.cf_launcher_install_game; else -> R.string.cf_launcher_play }), fontWeight = FontWeight.Bold, maxLines = 1, fontSize = 11.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                             OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.width(122.dp).height(40.dp).focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(5.dp)) { Text(stringResource(R.string.cf_launcher_game_files), color = WowGold, fontSize = 10.sp) }
                        }
                        ClientDowngradeControl(classicForever, classicLocalBuild, canDowngrade, ::showDowngradeVersions)
                        if (availableGameUpdate != null) {
                            TextButton(onClick = ::performUpdate, enabled = canPlay, modifier = Modifier.height(30.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                Text(stringResource(R.string.cf_launcher_update_game), color = WowGold, fontSize = 10.sp)
                            }
                        }
                        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            if (!isUpdating && !isLaunching) downgradeResult?.let { Text(it, color = WowGold, fontSize = 11.sp, lineHeight = 15.sp) }
                            if (classicForever) ClassicForeverBuildNotices(classicLocalBuild, availableGameUpdate?.remoteVersion, classicStatus, statusClock)
                            Text(stringResource(R.string.cf_launcher_selected, serverMode.label) + playersSuffix, color = Color(0xFFE9DCC6), fontSize = 10.sp, lineHeight = 14.sp)
                            if (isUpdating) Text(updateStatusText, color = WowGold, fontSize = 11.sp)
                            errorMessage?.let { Text(it, color = WowError, fontSize = 11.sp) }
                        }
                        if (isLaunching || isUpdating) LinearProgressIndicator(Modifier.fillMaxWidth(0.8f), color = WowGold)
                    }
                        Column(Modifier.width(quickPanelWidth)) {
                             OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.fillMaxWidth().height(56.dp).background(panel, RoundedCornerShape(5.dp)).focusHighlight(RoundedCornerShape(5.dp)), shape = RoundedCornerShape(5.dp)) {
                                 Icon(Icons.Default.Settings, contentDescription = null, tint = WowGold)
                                 Spacer(Modifier.width(8.dp))
                                 Text(stringResource(R.string.cf_launcher_settings), color = WowGold)
                             }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(44.dp).background(Color(0xB3101215)).padding(start = 32.dp, end = 32.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(R.string.cf_launcher_app_version, BuildConfig.VERSION_NAME)}   |   ${if (gpu.mali) "Mali / PanVK" else "Adreno / Turnip"}", Modifier.weight(1f), color = Color(0xFFE9DCC6), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.weight(2f), contentAlignment = Alignment.Center) {
                    ControllerNavigationLegend(compact = true)
                }
                appUpdate?.let { TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.height(30.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text(stringResource(R.string.cf_launcher_app_update_whats_new), color = WowGold, fontSize = 10.sp) } }
                TextButton(onClick = { showFeedback = true }, modifier = Modifier.height(30.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text(stringResource(R.string.feedback_button), color = Color(0xFFF1E7D5), fontSize = 11.sp) }
                TextButton(onClick = { showDiagnostics = true }, modifier = Modifier.height(30.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("ⓘ  ${stringResource(R.string.cf_launcher_diagnostics)}", color = Color(0xFFF1E7D5), fontSize = 11.sp) }
            }
        }
    }

    if (showAddons) ForeverAddonsScreen(gamePath = gamePath, onDismiss = { showAddons = false })
    if (showFeedback) FeedbackIssueDialog(context = context, onDismiss = { showFeedback = false })

    if (showSettings) Dialog(
        onDismissRequest = { showSettings = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ControllerModalInput { showSettings = false }
        var storageLimit by remember { mutableStateOf(prefs(context).getInt(CAS_SIZE_LIMIT, 0).toString()) }
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val twoColumns = maxWidth >= 600.dp
            val gameSettings: @Composable ColumnScope.() -> Unit = {
                Text(stringResource(R.string.cf_launcher_graphics_driver), color = WowGold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (gpu.mali) {
                    OptionMenu(stringResource(R.string.cf_launcher_mali_driver, maliDriverLabel), Icons.Default.Settings, WowGraphicsProfile.MALI_DRIVER_OPTIONS, maliDriver, {
                        it.panvkVersion?.let { version -> context.getString(R.string.cf_launcher_panvk_details, version.label, version.releaseDate, version.mesaVersion) }
                            ?: context.getString(R.string.cf_launcher_system_vulkan)
                    }, true) {
                        maliDriver = it
                        context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit().putString("panvk_driver", it.driver).apply()
                    }
                    Text(stringResource(R.string.cf_launcher_panvk_order), color = WowMuted, fontSize = 10.sp)
                } else {
                    Text("Adreno / Turnip", color = Color.White, fontSize = 14.sp)
                }
                OptionMenu(
                    stringResource(R.string.cf_launcher_graphics_quality, stringResource(graphicsQuality.labelRes)),
                    Icons.Default.Settings,
                    WowGraphicsQuality.entries,
                    graphicsQuality,
                    { context.getString(it.labelRes) },
                    true,
                ) {
                    graphicsQuality = it
                    prefs(context).edit().putString("graphics_quality", it.preferenceValue).apply()
                }
                Text(stringResource(R.string.cf_launcher_graphics_quality_next_launch), color = WowMuted, fontSize = 10.sp)
                OptionMenu(stringResource(R.string.cf_launcher_resolution, resolution.label), Icons.Default.AspectRatio, RenderResolution.entries, resolution, { it.label }, !isLaunching) {
                    RenderResolution.save(context, it)
                    resolution = it
                }
                val renderScaleLabel = stringResource(R.string.cf_launcher_render_scale, renderScalePercent)
                Text(renderScaleLabel, color = WowGold)
                Slider(
                    value = renderScalePercent.toFloat(),
                    onValueChange = {
                        val percent = it.roundToInt()
                        if (percent != renderScalePercent) {
                            renderScalePercent = percent
                            prefs(context).edit().putInt(RENDER_SCALE_PERCENT, percent).apply()
                        }
                    },
                    modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)).semantics { contentDescription = renderScaleLabel },
                    valueRange = 33f..200f,
                    colors = SliderDefaults.colors(thumbColor = WowGold, activeTrackColor = WowGold, inactiveTrackColor = WowBronze),
                )
                Text(stringResource(R.string.cf_launcher_graphics_quality_next_launch), color = WowMuted, fontSize = 10.sp)
                OptionMenu(stringResource(R.string.cf_launcher_region, region.localizedLabel(context)), Icons.Default.Public, GameRegion.entries, region, { it.localizedLabel(context) }, !isLaunching) { GameRegion.save(context, it); region = it }
                OutlinedTextField(
                    value = storageLimit,
                    onValueChange = { input ->
                        val gb = if (input.isEmpty()) 0 else input.toIntOrNull()
                        if (gb != null && input.all { it in '0'..'9' }) {
                            storageLimit = input
                            prefs(context).edit().putInt(CAS_SIZE_LIMIT, gb).apply()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.cf_launcher_storage_limit)) },
                    placeholder = { Text("0") },
                    supportingText = { Text(stringResource(R.string.cf_launcher_storage_limit_hint), color = WowMuted) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Text(stringResource(R.string.cf_launcher_camera_distance), color = WowGold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.cf_launcher_camera_nearer), color = Color.White, fontSize = 12.sp)
                    Text(stringResource(R.string.cf_launcher_camera_farther), color = Color.White, fontSize = 12.sp)
                }
                Slider(
                    value = cameraZoom,
                    onValueChange = { cameraZoom = it; prefs(context).edit().putFloat("camera_zoom", it).apply() },
                    modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)),
                    valueRange = CAMERA_ZOOM_RANGE,
                    enabled = !isLaunching,
                    colors = SliderDefaults.colors(thumbColor = WowGold, activeTrackColor = WowGold, inactiveTrackColor = WowBronze),
                )
                Text(stringResource(R.string.cf_launcher_camera_distance_value, String.format(java.util.Locale.ROOT, "%.2f", cameraZoom)), color = Color.White, fontSize = 12.sp)
            }
            val appSettings: @Composable ColumnScope.() -> Unit = {
                LocalChatToggle()
                OptionMenu(
                    stringResource(
                        R.string.cf_launcher_overlay_access,
                        stringResource(if (overlayAccess == "button") R.string.cf_launcher_overlay_button else R.string.cf_launcher_overlay_gesture),
                    ),
                    Icons.Default.Settings,
                    listOf("gesture", "button"),
                    overlayAccess,
                    { context.getString(if (it == "button") R.string.cf_launcher_overlay_button else R.string.cf_launcher_overlay_gesture) },
                    true,
                ) {
                    overlayAccess = it
                    context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit()
                        .putString("overlay_access", it).apply()
                }
                OptionMenu(
                    stringResource(R.string.cf_launcher_background, stringResource(launcherBackground.labelRes)),
                    Icons.Default.Settings,
                    LauncherBackground.entries,
                    launcherBackground,
                    { context.getString(it.labelRes) },
                    true,
                ) {
                    launcherBackground = it
                    context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit()
                        .putString("launcher_background", it.preferenceValue).apply()
                }
                Text(stringResource(R.string.cf_launcher_path, gamePath), color = Color.White, fontSize = 12.sp)
                Text(stringResource(R.string.cf_launcher_app_version, BuildConfig.VERSION_NAME), color = Color.White, fontSize = 12.sp)
                TextButton(onClick = ::checkAppUpdate, enabled = !isCheckingAppUpdate, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(if (isCheckingAppUpdate) R.string.cf_launcher_app_checking else R.string.cf_launcher_app_check_updates), color = WowGold) }
                Text(stringResource(when { isCheckingAppUpdate -> R.string.cf_launcher_app_checking; appUpdateCheckFailed -> R.string.cf_launcher_app_check_error; appUpdate != null -> R.string.cf_launcher_app_update_found; else -> R.string.cf_launcher_app_up_to_date }), color = if (appUpdateCheckFailed) WowError else WowMuted, fontSize = 11.sp)
                appUpdate?.let { update -> TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_app_update_whats_new) + " / " + stringResource(R.string.cf_launcher_update_app), color = WowGold) } }
                TextButton(onClick = { checkFiles(); checkVersionStatus(); checkAppUpdate(); if (classicForever) refreshClassicStatus() }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_refresh_status), color = WowGold) }
                if (hasSavedLogin) TextButton(onClick = { BattleNetSignIn.forget(context, serverMode); BattleNetSignIn.removeLoginFile(File(gamePath)); hasSavedLogin = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_forget_login), color = WowGold) }
            }
            Surface(
                modifier = Modifier.widthIn(max = 1100.dp).fillMaxWidth().heightIn(max = 650.dp).frameBorder(),
                shape = WowForeverDialogStyle.shape,
                color = WowForeverDialogStyle.background,
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cf_launcher_settings), Modifier.weight(1f), color = WowGold, style = MaterialTheme.typography.titleLarge)
                        if (!ControllerNavigation.isController) {
                            TextButton(onClick = { showSettings = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = WowGold)) { Text(stringResource(R.string.cf_launcher_close)) }
                        }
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
                    ControllerNavigationLegend()
                }
            }
        }
    }

    if (showDiagnostics) AlertDialog(modifier = Modifier.frameBorder(), onDismissRequest = { showDiagnostics = false }, title = { Text(stringResource(R.string.cf_launcher_diagnostic_title), color = WowGold) }, text = {
        ControllerModalInput { showDiagnostics = false }
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            errorMessage?.let { error ->
                DiagnosticSection(stringResource(R.string.cf_launcher_diagnostic_error)) {
                    Text(error, color = WowError, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
            DiagnosticSection(stringResource(R.string.cf_launcher_diagnostic_installation)) {
                CheckItem(if (files.exeExists) context.getString(R.string.cf_launcher_arm64_binary, EXE_NAME) else context.getString(R.string.cf_launcher_arm64_play), files.exeExists)
                CheckItem(stringResource(R.string.cf_launcher_game_assets), files.dataExists)
                CheckItem(stringResource(R.string.cf_launcher_install_info, BUILD_INFO), files.hasForever)
                CheckItem(stringResource(R.string.cf_launcher_storage_permission), files.hasStorageAccess)
                CheckItem(stringResource(R.string.cf_launcher_login, serverMode.label), hasSavedLogin)
                if (files.needsInstall && files.hasStorageAccess) InstallCard(files.isLegacyBeta, gamePath, GamePath.freeSpaceBytes(gamePath), !isUpdating && !isLaunching) { folderPicker.launch(null) }
            }
            DiagnosticSection(stringResource(R.string.cf_launcher_diagnostic_environment)) {
                Text(stringResource(R.string.cf_launcher_build_gpu, gamePath, BuildConfig.VERSION_NAME, gpu.edition), color = Color.White, fontSize = 12.sp, lineHeight = 18.sp)
                gameFilesSize?.let { Text(stringResource(R.string.cf_launcher_space_used, Formatter.formatFileSize(context, it)), color = Color.White, fontSize = 12.sp) }
            }
            if (versionStatus != null || appUpdate != null || files.hasForever) {
                DiagnosticSection(stringResource(R.string.cf_launcher_diagnostic_versions)) {
                    versionStatus?.let {
                        Text(stringResource(R.string.cf_launcher_client_versions, it.localVersion, it.remoteVersion, if (it.isOutdated) context.getString(R.string.cf_launcher_update_available_suffix) else ""), color = Color.White, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    if (versionStatus?.isOutdated == true && !files.needsInstall) TextButton(onClick = ::performUpdate, enabled = canPlay, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_update_client), color = WowGold) }
                    if (files.hasForever) TextButton(onClick = ::showDowngradeVersions, enabled = canDowngrade, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_downgrade), color = WowGold) }
                    appUpdate?.let {
                        Text(stringResource(R.string.cf_launcher_app_update_available, it.version), color = WowGold, fontSize = 12.sp)
                        TextButton(onClick = { showAppUpdateDialog = true }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(stringResource(R.string.cf_launcher_update_app), color = WowGold) }
                    }
                }
            }
            if (files.hasForever) {
                if (isUpdating) Text(updateStatusText, color = WowGold, fontSize = 12.sp)
                else downgradeResult?.let { Text(it, color = WowGold, fontSize = 12.sp) }
            }
            if (classicForever) ClassicForeverStatusPanel(classicStatus, classicLocalBuild, isRefreshingClassicStatus, ::refreshClassicStatus)
        }
    }, confirmButton = {
        ControllerDialogActions(confirmButton = {
            if (!ControllerNavigation.isController) {
                TextButton(onClick = { showDiagnostics = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold)) { Text(stringResource(R.string.cf_launcher_close)) }
            }
        })
    }, containerColor = WowForeverDialogStyle.background, titleContentColor = WowForeverDialogStyle.gold, textContentColor = WowForeverDialogStyle.muted, shape = WowForeverDialogStyle.shape)

    if (showDowngradeDialog) AlertDialog(
        modifier = Modifier.frameBorder(),
        onDismissRequest = ::dismissDowngradeDialog,
        title = { Text(stringResource(R.string.cf_launcher_downgrade_title), color = WowGold) },
        text = {
            ControllerModalInput { dismissDowngradeDialog() }
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    isLoadingDowngradeVersions && downgradeVersions.isEmpty() -> Text(stringResource(R.string.cf_launcher_downgrade_checking), color = WowMuted)
                    downgradeVersions.isEmpty() && downgradeVersionsError -> Text(stringResource(R.string.cf_launcher_downgrade_list_error), color = WowError)
                    downgradeVersions.isEmpty() -> Text(stringResource(R.string.cf_launcher_downgrade_no_versions), color = WowMuted)
                }
                downgradeVersions.forEach { version ->
                    TextButton(
                        onClick = { performDowngrade(version) },
                        enabled = canDowngrade && downgradeVersionsPath == gamePath,
                        modifier = Modifier.fillMaxWidth().focusHighlight(ButtonDefaults.textShape),
                    ) { Text(version, color = WowGold) }
                }
                if (isLoadingDowngradeVersions && downgradeVersions.isNotEmpty()) {
                    Text(stringResource(R.string.cf_launcher_downgrade_checking), color = WowMuted, fontSize = 12.sp)
                }
                if (downgradeVersionsError && downgradeVersions.isNotEmpty()) {
                    Text(stringResource(R.string.cf_launcher_downgrade_list_error), color = WowError, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            ControllerDialogActions(confirmButton = {
                if (!ControllerNavigation.isController) TextButton(onClick = ::dismissDowngradeDialog, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) {
                    Text(stringResource(R.string.cf_launcher_close), color = WowGold)
                }
            })
        },
        containerColor = WowForeverDialogStyle.background,
        titleContentColor = WowForeverDialogStyle.gold,
        textContentColor = WowForeverDialogStyle.muted,
        shape = WowForeverDialogStyle.shape,
    )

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
                ControllerModalInput { showUpgradeDialog = false }
                Text(
                    text = stringResource(R.string.cf_launcher_upgrade_body, FLAVOR_DIR),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                ControllerDialogActions(
                    confirmButton = {
                        Button(
                            onClick = ::performInstall,
                            modifier = Modifier.focusHighlight(WowForeverDialogStyle.shape),
                            colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                            shape = WowForeverDialogStyle.shape,
                        ) {
                            Text(stringResource(R.string.cf_launcher_upgrade_now), fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        Row {
                            TextButton(modifier = Modifier.focusHighlight(ButtonDefaults.textShape), onClick = {
                                showUpgradeDialog = false
                                folderPicker.launch(null)
                            }) {
                                Text(stringResource(R.string.cf_launcher_choose_folder), color = WowForeverDialogStyle.gold)
                            }
                            TextButton(onClick = { showUpgradeDialog = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) {
                                Text(stringResource(R.string.cf_launcher_later), color = WowForeverDialogStyle.gold)
                            }
                        }
                    }
                )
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
                ControllerModalInput { showStoragePermissionDialog = false }
                Text(
                    text = stringResource(R.string.cf_launcher_storage_body),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                ControllerDialogActions(
                    confirmButton = {
                        Button(
                            modifier = Modifier.focusHighlight(WowForeverDialogStyle.shape),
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
                        TextButton(onClick = { showStoragePermissionDialog = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) {
                            Text(stringResource(R.string.cf_launcher_cancel), color = WowForeverDialogStyle.gold)
                        }
                    },
                )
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
                    ControllerModalInput { showAppUpdateDialog = false }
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
                    ControllerDialogActions(
                        confirmButton = {
                            Button(
                                onClick = ::performAppUpdate,
                                modifier = Modifier.focusHighlight(WowForeverDialogStyle.shape),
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
                                TextButton(onClick = { showAppUpdateDialog = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) {
                                    Text(stringResource(R.string.cf_launcher_later), color = WowForeverDialogStyle.gold)
                                }
                            }
                        },
                    )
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
                ControllerModalInput { showAppUpdatePermissionDialog = false }
                Text(
                    text = stringResource(R.string.cf_launcher_install_permission_body),
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                ControllerDialogActions(
                    confirmButton = {
                        Button(
                            modifier = Modifier.focusHighlight(WowForeverDialogStyle.shape),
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
                        TextButton(onClick = { showAppUpdatePermissionDialog = false }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) {
                            Text(stringResource(R.string.cf_launcher_cancel), color = WowForeverDialogStyle.gold)
                        }
                    },
                )
            },
            containerColor = WowForeverDialogStyle.background,
            titleContentColor = WowForeverDialogStyle.gold,
            textContentColor = WowForeverDialogStyle.muted,
            shape = WowForeverDialogStyle.shape,
        )
    }
}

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
        modifier = Modifier.fillMaxWidth(0.85f).height(56.dp).focusHighlight(RoundedCornerShape(14.dp)),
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
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(32.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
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
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(40.dp).focusHighlight(RoundedCornerShape(5.dp)), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), shape = RoundedCornerShape(5.dp)) {
            Icon(icon, contentDescription = null, tint = WowGold, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, Modifier.weight(1f), color = WowGold, fontSize = 12.sp)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = WowGold, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.controllerPopupInput { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    modifier = Modifier.focusHighlight(RoundedCornerShape(5.dp)),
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
private fun DiagnosticSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape)
            .background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle(title, WowGold)
        content()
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

internal fun classicForeverMayApply(inspectionStatus: String, sessionActive: Boolean, processAlive: Boolean) =
    sessionActive && processAlive && inspectionStatus == "VALIDATED"
internal fun classicForeverStartupBudgetExpired(startedAtNanos: Long, nowNanos: Long) =
    nowNanos - startedAtNanos >= CLASSIC_FOREVER_STARTUP_BUDGET_NANOS

internal const val CLASSIC_FOREVER_STARTUP_BUDGET_NANOS = 10 * 60_000_000_000L

private object ForeverPatchWorker {
    private data class LoginAttempt(val number: Int, val observedAtNanos: Long)

    private class Session {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        val loginEvents = java.util.concurrent.LinkedBlockingQueue<LoginAttempt>()
        var visualObserver: Job? = null
        var debugId: Long = 0L
        var eventHandler: ((Any) -> Unit)? = null
    }
    @Volatile private var active: Session? = null
    @Volatile private var worker: Thread? = null

    @Synchronized fun stop() {
        val session = active
        if (session != null) {
            session.cancelled.set(true)
            session.visualObserver?.cancel()
            unregisterEvents(session)
            ClassicForeverReconnect.stop(session.debugId)
            ClassicForeverPatchDebug.end(session.debugId)
        } else {
            ClassicForeverPatchDebug.reset()
        }
        active = null
        worker?.interrupt()
        worker = null
    }

    @Synchronized fun start(context: Context, root: File, diagnosticsSessionId: String, serverMode: BattleNetSignIn.ServerMode) {
        stop()
        val session = Session()
        session.debugId = ClassicForeverPatchDebug.begin(serverMode)
        active = session
        ClassicForeverReconnect.start(context, session.debugId)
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
            var lastNativeState: String? = null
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
            val blockedProcesses = mutableSetOf<Pair<Int, Long>>()
            var lastPatchVerificationNanos: Long? = null
            fun sessionRunning() = active === session && !session.cancelled.get()
            fun attemptRunning() = sessionRunning() && session.loginEvents.isEmpty()
            fun patchVerified(status: String) {
                lastPatchVerificationNanos = System.nanoTime()
                report(context.getString(R.string.cf_launcher_patch_verified, status), ClassicForeverPatchDebug.Phase.PATCHED)
            }
            fun checkAttempt(started: Long) {
                var target: Pair<Int, Long>? = null
                var scanAttempt = 0
                while (attemptRunning()) {
                    if (target != null && !isSameProcessAlive(target.first, target.second)) {
                        report(context.getString(R.string.cf_launcher_patch_process_exit))
                        return
                    }
                    if (classicForeverStartupBudgetExpired(started, System.nanoTime())) {
                        report(context.getString(R.string.cf_launcher_patch_timeout))
                        return
                    }
                    val identity = target
                    if (identity == null) {
                        val attempt = ++scanAttempt
                        val elapsed = (System.nanoTime() - started).coerceAtLeast(0L) / 1_000_000L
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
                                    report(context.getString(R.string.cf_launcher_patch_discovery_rejected))
                                    return
                                }
                            }
                            "VALIDATED" -> {
                                val candidates = found.optJSONArray("candidates")
                                if (candidates?.length() == 1) {
                                    val c = candidates.getJSONObject(0)
                                    val pid = c.optInt("pid")
                                    val ticks = c.optLong("startTicks")
                                    if (pid > 0 && ticks > 0) {
                                        target = pid to ticks
                                        ClassicForeverPatchDebug.setScanReady(session.debugId)
                                        ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_process_found))
                                        continue
                                    }
                                }
                            }
                            else -> { report(context.getString(R.string.cf_launcher_patch_discovery_failed)); return }
                        }
                    } else {
                        val (pid, ticks) = identity
                        val applyAttempt = ++scanAttempt
                        val applyElapsed = (System.nanoTime() - started).coerceAtLeast(0L) / 1_000_000L
                        val applyStart = context.getString(R.string.cf_launcher_apply_start, applyAttempt, applyElapsed)
                        ClassicForeverPatchDebug.add(session.debugId, applyStart)
                        Timber.i("Classic Forever %s", applyStart)
                        if (!attemptRunning() || !isSameProcessAlive(pid, ticks)) return
                        val inspected = nativeOperation(ClassicForeverPatchDebug.Operation.INSPECT) {
                            com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame(pid, ticks, exe, contract, false)
                        }
                        logNativeResult("inspect", inspected)
                        val inspectedStatus = inspected.optString("status", "ERROR").takeIf { it in setOf("VALIDATED", "PATCHED", "ALREADY_PATCHED", "NOT_FOUND", "INCOMPLETE", "REJECTED", "ERROR") } ?: "UNKNOWN"
                        if (inspectedStatus in setOf("PATCHED", "ALREADY_PATCHED")) {
                            if (sessionRunning() && isSameProcessAlive(pid, ticks)) {
                                patchVerified(inspectedStatus)
                            }
                            return
                        } else if (inspectedStatus in setOf("NOT_FOUND", "INCOMPLETE")) {
                            ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.SEARCHING)
                        } else if (inspectedStatus != "VALIDATED") {
                            report(context.getString(R.string.cf_launcher_patch_failed, inspectedStatus))
                            return
                        }
                        if (inspectedStatus == "VALIDATED") {
                            if (identity in blockedProcesses) {
                                report(context.getString(R.string.cf_launcher_patch_failed, "PREVIOUS_APPLY_FAILED"))
                                return
                            }
                            if (classicForeverStartupBudgetExpired(started, System.nanoTime())) {
                                report(context.getString(R.string.cf_launcher_patch_inspect_timeout))
                                return
                            }
                            if (!classicForeverMayApply(inspectedStatus, attemptRunning(), isSameProcessAlive(pid, ticks))) return
                            ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.APPLYING)
                            val applied = try {
                                nativeOperation(ClassicForeverPatchDebug.Operation.APPLY) {
                                    com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame(pid, ticks, exe, contract, true)
                                }
                            } catch (e: Exception) {
                                blockedProcesses.add(identity)
                                throw e
                            }
                            logNativeResult("apply", applied)
                            val appliedStatus = applied.optString("status", "ERROR").takeIf { it in setOf("PATCHED", "ALREADY_PATCHED", "NOT_FOUND", "INCOMPLETE", "REJECTED", "ERROR") } ?: "UNKNOWN"
                            val writeAttempted = applied.optInt("writeAttempts", 0) > 0 || applied.optLong("bytesWritten", 0L) > 0L ||
                                applied.optInt("possiblePartialWrites", 0) > 0 || applied.optBoolean("mutationUnknown", false)
                            if (appliedStatus in setOf("PATCHED", "ALREADY_PATCHED")) {
                                if (sessionRunning() && isSameProcessAlive(pid, ticks)) {
                                    patchVerified(appliedStatus)
                                }
                                return
                            }
                            if (appliedStatus !in setOf("NOT_FOUND", "INCOMPLETE") || writeAttempted) {
                                blockedProcesses.add(identity)
                                report(context.getString(R.string.cf_launcher_patch_failed, appliedStatus))
                                return
                            }
                            ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.SEARCHING)
                        }
                    }
                    Thread.sleep(500L)
                }
            }
            try {
                while (sessionRunning()) {
                    var loginEvent = session.loginEvents.take()
                    // A newer submission supersedes unresolved scans for an older login.
                    while (true) loginEvent = session.loginEvents.poll() ?: break
                    if (!sessionRunning()) break
                    if (lastPatchVerificationNanos?.let { loginEvent.observedAtNanos - it <= 0L } == true) continue
                    ClassicForeverPatchDebug.recordScanRequested(session.debugId, loginEvent.observedAtNanos)
                    Timber.i("ClassicForever attempt=%d process discovery and memory scan started", loginEvent.number)
                    try {
                        checkAttempt(loginEvent.observedAtNanos)
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e("Classic Forever patch worker failed (%s)", e.javaClass.simpleName)
                        ClassicForeverPatchDebug.add(session.debugId, context.getString(R.string.cf_launcher_patch_worker_error, e.javaClass.simpleName))
                        report(context.getString(R.string.cf_launcher_patch_worker_failed))
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                loginObserver.interrupt()
                if (active === session && session.cancelled.get()) unregisterEvents(session)
            }
        }, "classic-forever-patch").also { it.isDaemon = true; it.start() }
        session.visualObserver = CoroutineScope(Dispatchers.Main).launch {
            var previous: ClassicForeverLoginForm.Observation? = null
            var loginVisible = false
            var attempt = 0
            while (isActive && active === session && !session.cancelled.get()) {
                // A fresh in-world signal rules out the login form. Avoid GPU readback during play.
                if (AssistantWorldState.isInWorld()) {
                    if (loginVisible) ClassicForeverReconnect.onLoginScreenLeft(session.debugId, attempt)
                    loginVisible = false
                    previous = null
                    delay(250L)
                    continue
                }
                val observation = if (PluviaApp.isActivityInForeground) ClassicForeverLoginForm.inspectState() else null
                if (!isActive || active !== session || session.cancelled.get()) break
                if (AssistantWorldState.isInWorld()) continue
                if (observation != null) {
                    if (observation.loginScreen) {
                        if (!loginVisible) {
                            loginVisible = true
                            val now = System.nanoTime()
                            ClassicForeverReconnect.onLoginScreen(session.debugId, ++attempt)
                            ClassicForeverPatchDebug.add(session.debugId, "Login screen detected (appearance $attempt)")
                            Timber.i("ClassicForever visual login screen detected appearance=%d", attempt)
                            session.loginEvents.offer(LoginAttempt(attempt, now))
                            app.gamenative.Diagnostics.onClassicForeverLoginVisible(context, diagnosticsSessionId, now)
                        }
                    } else if (loginVisible && previous?.surface === observation.surface && !previous.loginScreen) {
                        loginVisible = false
                        ClassicForeverReconnect.onLoginScreenLeft(session.debugId, attempt)
                    }
                }
                previous = observation
                delay(if (PluviaApp.isActivityInForeground) 250L else 500L)
            }
        }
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

@Composable
private fun ClientDowngradeControl(classicForever: Boolean, localBuild: String?, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(36.dp).focusHighlight(ButtonDefaults.textShape), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), colors = ButtonDefaults.textButtonColors(contentColor = WowGold)) {
            Text(stringResource(R.string.cf_launcher_downgrade), fontSize = 11.sp)
        }
        if (classicForever) {
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.cf_launcher_installed_version, localBuild ?: stringResource(R.string.cf_wow_unknown)), color = Color(0xFFE9DCC6), fontSize = 11.sp)
        }
    }
}

@Composable
private fun ClassicForeverBuildNotices(
    localBuild: String?,
    offeredUpdate: String?,
    snapshot: ClassicForeverStatusSnapshot?,
    now: Long,
) {
    val feed = snapshot?.takeIf { it.isCurrent(now) }?.feed
    val installedNotAnnounced = feed?.buildAdmission(localBuild) == BuildAdmission.NOT_ANNOUNCED
    val target = classicForeverDowngradeTarget(localBuild, snapshot, now)
    val updateIsNextStep = installedNotAnnounced && target == null &&
        feed?.buildAdmission(offeredUpdate) == BuildAdmission.ANNOUNCED
    if (!updateIsNextStep) ClassicForeverRemoteBuildNotice(offeredUpdate, snapshot, now)
    if (!installedNotAnnounced) return
    Row(Modifier.fillMaxWidth().border(1.dp, WowGold, RoundedCornerShape(5.dp)).background(Color(0xE8101215)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = WowGold, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            val notice = if (updateIsNextStep) stringResource(R.string.cf_launcher_cf_update_instead, offeredUpdate.orEmpty())
            else stringResource(R.string.cf_launcher_cf_installed_build_not_announced, localBuild.orEmpty())
            Text(notice, color = WowGold, fontSize = 12.sp, lineHeight = 15.sp)
            if (target != null) Text(stringResource(R.string.cf_launcher_downgrade_to, target), color = WowGold, fontSize = 11.sp)
        }
    }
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
