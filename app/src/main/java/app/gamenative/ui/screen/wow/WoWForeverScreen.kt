package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.screen.wow.WowClientDownloader.BUILD_INFO
import app.gamenative.ui.screen.wow.WowClientDownloader.EXE_NAME
import app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_PRODUCT
import app.gamenative.ui.screen.wow.WowClientDownloader.TARGET_PRODUCT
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
    val gpu = remember { detectWowGpu(context) }

    var gamePath by remember { mutableStateOf(GamePath.load(context)) }
    var files by remember { mutableStateOf(GamePath.Status()) }
    var isLaunching by remember { mutableStateOf(false) }
    var launchJob by remember { mutableStateOf<Job?>(null) }
    var classicForever by remember { mutableStateOf(context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).getBoolean("classic_forever", false)) }
    val serverMode = if (classicForever) BattleNetSignIn.ServerMode.CLASSIC_FOREVER else BattleNetSignIn.ServerMode.OFFICIAL
    var hasSavedLogin by remember(classicForever) { mutableStateOf(BattleNetSignIn.load(context, serverMode) != null) }
    var region by remember(gamePath, files) { mutableStateOf(GameRegion.current(context, gamePath)) }
    var resolution by remember { mutableStateOf(RenderResolution.current(context, gpu.screenSize)) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(READY_STATUS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var versionStatus by remember { mutableStateOf<WowClientDownloader.VersionCheckResult?>(null) }
    var isCheckingVersion by remember { mutableStateOf(false) }
    val classicStatusStore = remember(context) { ClassicForeverStatusStore(context) }
    var classicStatus by remember { mutableStateOf<ClassicForeverStatusSnapshot?>(null) }
    var classicLocalBuild by remember { mutableStateOf<String?>(null) }
    var classicBuildRevision by remember { mutableIntStateOf(0) }
    var isRefreshingClassicStatus by remember { mutableStateOf(false) }
    var classicStatusJob by remember { mutableStateOf<Job?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf("") }
    var appUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
    var isDownloadingAppUpdate by remember { mutableStateOf(false) }
    var appUpdateProgress by remember { mutableFloatStateOf(0f) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    var showAppUpdatePermissionDialog by remember { mutableStateOf(false) }
    var pendingInstallPermission by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var showUpgradeDialog by remember { mutableStateOf(false) }

    suspend fun fetchAppUpdate(): AppUpdater.Release? {
        val release = AppUpdater.check()
        appUpdate = release
        if (release != null) {
            showAppUpdateDialog = true
        }
        return release
    }

    fun checkAppUpdate() {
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
                Timber.e(e, "Error downloading app update")
                errorMessage = "App update download failed: ${e.message}"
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

    DisposableEffect(classicForever, gamePath) {
        onDispose { classicStatusJob?.cancel() }
    }

    fun checkFiles(): Boolean {
        files = GamePath.status(context, gamePath)
        if (files.isWrongGame) {
            errorMessage = "Incompatible game (${files.products.joinToString()}). WoW Forever requires World of Warcraft Forever ($TARGET_PRODUCT)."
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
        ForeverPatchWorker.stop()
        BattleNetSignIn.removeLoginFile(File(gamePath))
        errorMessage = null
        statusText = "Preparing components..."

        launchJob = scope.launch {
            try {
                val screenSize = fitScreenSizeToWindow(context, resolution.size)
                val containerId = withContext(Dispatchers.IO) {
                    prepareLaunch(context, File(gamePath), gpu, screenSize, classicForever) { msg ->
                        scope.launch(Dispatchers.Main) { statusText = msg }
                    }
                }
                // Prepare the scanner session; process discovery starts after the explicit login action.
                if (classicForever) ForeverPatchWorker.start(context, File(gamePath))
                statusText = "Booting into World of Warcraft..."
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
                errorMessage = e.message ?: "Launch failed"
                statusText = "Launch failed"
                isLaunching = false
            }
        }
    }

    LifecycleResumeEffect(gamePath, classicForever) {
        // Storage access may have just been granted, which can reveal an install that was invisible before.
        if (!isUpdating && !isLaunching) gamePath = GamePath.load(context)
        checkFiles()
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

    // Progress shows under the cards, which is below the fold on a landscape handheld.
    val scrollState = rememberScrollState()
    LaunchedEffect(isUpdating, isLaunching) {
        if (isUpdating || isLaunching) scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun downloadGameFiles(failure: String, work: (File, (String) -> Unit) -> Unit, onSuccess: () -> Unit) {
        if (isUpdating || isLaunching) return
        if (!files.hasStorageAccess) {
            showStoragePermissionDialog = true
            return
        }
        isUpdating = true
        updateStatusText = "Connecting to Blizzard CDN..."
        errorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work(File(gamePath)) { msg -> scope.launch(Dispatchers.Main) { updateStatusText = msg } }
                }
                isUpdating = false
                onSuccess()
            } catch (e: Exception) {
                Timber.e(e, failure)
                if (e.isPermissionDenied()) denyStorageAccess()
                errorMessage = "$failure: ${e.message}"
                isUpdating = false
            }
        }
    }

    fun performInstall() {
        showUpgradeDialog = false
        downloadGameFiles("Install failed", WowClientDownloader::install) {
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
        downloadGameFiles("Update failed", { root, onStatus -> WowClientDownloader.updateGame(root, target, onStatus) }) {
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
                    checkAppUpdate()
                }
            }
            !WoWLauncherState.shouldAutoLaunch -> {
                checkVersionStatus()
                checkAppUpdate()
            }
            else -> {
                val updateJob = async { fetchAppUpdate() }
                if (!classicForever) fetchVersionStatus() else checkVersionStatus()
                val update = updateJob.await()
                Timber.i("WoWForeverScreen LaunchedEffect: isOutdated=${versionStatus?.isOutdated}, appUpdate=$update")
                WoWLauncherState.shouldAutoLaunch = false
                if ((!classicForever && versionStatus?.isOutdated == true) || update != null) {
                    PluviaApp.events.emit(AndroidEvent.ClearBootingSplash)
                } else {
                    launchGame()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(WowBackgroundGradient))
            .padding(24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "WORLD OF WARCRAFT",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Serif,
                    letterSpacing = 3.sp,
                    color = Color(0xFFF0E6D2)
                )
                Text(
                    text = "FOREVER (ARM64 NATIVE)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = WowGold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = "${gpu.edition} Edition", fontSize = 11.sp, color = WowSubtle)
            }

            Spacer(modifier = Modifier.height(20.dp))

            Card(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .border(1.dp, Color(0xFF2A3C54), RoundedCornerShape(16.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF131D2E).copy(alpha = 0.85f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    SectionTitle("ENVIRONMENT READINESS", WowGold)
                    Spacer(modifier = Modifier.height(14.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CheckItem(label = if (files.exeExists) "ARM64 Binary ($EXE_NAME)" else "ARM64 Binary (downloads on Play)", ready = files.exeExists)
                        CheckItem(label = "Game Asset Archives (Data/)", ready = files.dataExists)
                        CheckItem(
                            label = when {
                                files.isWrongGame -> "Install Info ($BUILD_INFO - requires $TARGET_PRODUCT)"
                                files.isLegacyBeta -> "Install Info ($BUILD_INFO - beta, upgrade required)"
                                else -> "Install Info ($BUILD_INFO)"
                            },
                            ready = files.hasForever,
                        )
                        CheckItem(label = "All Files Access Permission", ready = files.hasStorageAccess)
                        CheckItem(
                            label = if (hasSavedLogin) "${serverMode.label} Login (Configured)" else "${serverMode.label} Login (Configure below play button)",
                            ready = hasSavedLogin,
                        )
                        appUpdate?.let {
                            CheckItem(
                                label = "App Build: v${BuildConfig.VERSION_NAME} (v${it.version} available)",
                                ready = false,
                            )
                        } ?: CheckItem(
                            label = "App Build: v${BuildConfig.VERSION_NAME}",
                            ready = true,
                        )
                        versionStatus?.let { version ->
                            CheckItem(
                                label = if (classicForever) {
                                    "Official client build ${version.localVersion} (Classic Forever compatibility unverified)"
                                } else if (version.isOutdated) {
                                    "Client Build: ${version.localVersion} (Update ${version.remoteVersion} available)"
                                } else {
                                    "Client Build: ${version.localVersion} (Up to date)"
                                },
                                ready = !version.isOutdated,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = Color(0xFF1E2D44))
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(text = "Target Path: $gamePath", fontSize = 11.sp, color = WowSubtle, maxLines = 2)

                    Row {
                        OptionMenu("Region: ${region.label}", Icons.Default.Public, GameRegion.entries, region, { it.label }, !isLaunching && !classicForever) {
                            GameRegion.save(context, it)
                            region = it
                        }
                        OptionMenu("Resolution: ${resolution.label}", Icons.Default.AspectRatio, RenderResolution.entries, resolution, { it.label }, !isLaunching) {
                            RenderResolution.save(context, it)
                            resolution = it
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = classicForever, enabled = !isLaunching && !isUpdating, onCheckedChange = { enabled ->
                            classicForever = enabled
                            context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE).edit().putBoolean("classic_forever", enabled).apply()
                            hasSavedLogin = BattleNetSignIn.load(context, if (enabled) BattleNetSignIn.ServerMode.CLASSIC_FOREVER else BattleNetSignIn.ServerMode.OFFICIAL) != null
                        })
                        Column {
                            Text("Experimental Classic Forever (auth.gpon.com.co)", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                            Text("Current ARM64 client compatibility is unverified; private server patch is experimental.", fontSize = 10.sp, color = WowMuted)
                        }
                    }

                    errorMessage?.let {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(text = "Error: $it", fontSize = 12.sp, color = WowError, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (classicForever) {
                Spacer(modifier = Modifier.height(16.dp))
                ClassicForeverStatusPanel(
                    snapshot = classicStatus,
                    localBuild = classicLocalBuild,
                    refreshing = isRefreshingClassicStatus,
                    onRefresh = ::refreshClassicStatus,
                )
            }

            if (files.needsInstall && files.hasStorageAccess) {
                Spacer(modifier = Modifier.height(16.dp))
                InstallCard(
                    isUpgrade = files.isLegacyBeta,
                    gamePath = gamePath,
                    freeSpaceBytes = remember(gamePath, isUpdating) { GamePath.freeSpaceBytes(gamePath) },
                    enabled = !isUpdating && !isLaunching,
                    onChangeLocation = { folderPicker.launch(null) },
                )
            }

            versionStatus?.takeIf { it.isOutdated && !files.needsInstall }?.let { version ->
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .border(1.dp, Color(0xFFE53E3E).copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2D1515).copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = WowError, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            SectionTitle("GAME UPDATE REQUIRED", WowError)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (classicForever) {
                                "Blizzard's latest client build is ${version.remoteVersion}; local files are ${version.localVersion}. Classic Forever admission is shown separately and does not select or block this update."
                            } else {
                                "Live servers require build ${version.remoteVersion}, but local files are build ${version.localVersion}. Logging in may fail or disconnect at realm selection."
                            },
                            fontSize = 12.sp,
                            color = Color(0xFFFED7D7),
                            lineHeight = 16.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Tap Update below to download the latest files directly from Blizzard's CDN.",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }

            appUpdate?.let { update ->
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .border(1.dp, WowGold.copy(alpha = 0.6f), RoundedCornerShape(16.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2838).copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = WowGold, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            SectionTitle("APP UPDATE AVAILABLE (v${update.version})", WowGold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "A new release is available on GitHub. Tap below to view notes and update.",
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 16.sp,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        PrimaryButton(
                            text = when {
                                isDownloadingAppUpdate -> "DOWNLOADING UPDATE..."
                                downloadedApk?.exists() == true -> "INSTALL UPDATE (v${update.version})"
                                else -> "UPDATE APP (v${update.version})"
                            },
                            icon = Icons.Default.Refresh,
                            enabled = !isDownloadingAppUpdate && !isLaunching && !isUpdating,
                            onClick = {
                                if (downloadedApk?.exists() == true) {
                                    performAppUpdate()
                                } else {
                                    showAppUpdateDialog = true
                                }
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isLaunching || isUpdating || (isCheckingVersion && WoWLauncherState.shouldAutoLaunch)) {
                    CircularProgressIndicator(color = WowGold, modifier = Modifier.size(36.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = when {
                            isUpdating -> updateStatusText
                            isLaunching -> statusText
                            else -> "Checking for game updates..."
                        },
                        fontSize = 13.sp,
                        color = Color(0xFFE2E8F0),
                        textAlign = TextAlign.Center
                    )
                } else {
                    when {
                        !files.hasStorageAccess -> PrimaryButton(
                            text = "GRANT STORAGE PERMISSION",
                            icon = Icons.Default.FolderOpen,
                            enabled = !isLaunching && !isUpdating,
                            onClick = { StorageUtils.requestManageExternalStoragePermission(context) },
                        )
                        files.needsInstall -> {
                            PrimaryButton(
                                text = if (files.isLegacyBeta) "UPGRADE TO FULL RELEASE" else "DOWNLOAD & INSTALL",
                                icon = Icons.Default.Download,
                                enabled = !isLaunching && !isUpdating,
                                onClick = ::performInstall,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { folderPicker.launch(null) },
                                modifier = Modifier.fillMaxWidth(0.85f).height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp), tint = WowGold)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("LOCATE EXISTING FILES", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = WowGold)
                            }
                        }
                        versionStatus?.isOutdated == true -> {
                            PrimaryButton(
                                text = "UPDATE TO ${versionStatus?.remoteVersion}",
                                icon = Icons.Default.Refresh,
                                enabled = canPlay,
                                onClick = ::performUpdate,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = ::launchGame,
                                enabled = canPlay,
                                modifier = Modifier.fillMaxWidth(0.85f).height(48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(text = if (classicForever) "PLAY WITH CURRENT CLIENT" else "LAUNCH ANYWAY (OUTDATED)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = WowError)
                            }
                        }
                        else -> PrimaryButton(
                            text = if (files.isWrongGame) "WOW FOREVER REQUIRED" else "PLAY WORLD OF WARCRAFT",
                            icon = Icons.Default.PlayArrow,
                            enabled = canPlay,
                            onClick = ::launchGame,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LinkButton("Refresh Status", Icons.Default.Refresh) {
                            checkFiles()
                            checkVersionStatus()
                            checkAppUpdate()
                        }
                        if (!files.needsInstall) {
                            LinkButton("Change Location", Icons.Default.FolderOpen) { folderPicker.launch(null) }
                        }
                        LinkButton(
                            text = if (hasSavedLogin) "Update ${serverMode.label} Login" else "Configure ${serverMode.label} Login",
                            icon = Icons.Default.Key,
                        ) {
                            showLoginDialog = true
                        }
                        if (hasSavedLogin) {
                            LinkButton("Forget Saved Login", Icons.Default.Delete) {
                                BattleNetSignIn.forget(context, serverMode)
                                BattleNetSignIn.removeLoginFile(File(gamePath))
                                hasSavedLogin = false
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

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
            onDismissRequest = { showUpgradeDialog = false },
            title = { Text(text = "WoW Forever Has Launched", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = "Blizzard has moved WoW Forever from beta to its full release, and the beta client in this folder " +
                        "is being retired.\n\nThe full release lives in a new $FLAVOR_DIR folder next to Data/. Upgrading reuses " +
                        "the game data you already have, so only the new ARM64 client downloads (about 100 MB).\n\n" +
                        "Already copied the full release from a PC? Choose that folder instead.",
                    fontSize = 13.sp,
                    color = Color(0xFFE2E8F0),
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = ::performInstall,
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("UPGRADE NOW", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showUpgradeDialog = false
                        folderPicker.launch(null)
                    }) {
                        Text("CHOOSE FOLDER", color = WowMuted)
                    }
                    TextButton(onClick = { showUpgradeDialog = false }) {
                        Text("LATER", color = WowMuted)
                    }
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }

    if (showStoragePermissionDialog) {
        AlertDialog(
            onDismissRequest = { showStoragePermissionDialog = false },
            title = { Text(text = "Storage Permission Required", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = WowGold) },
            text = {
                Text(
                    text = "Android requires 'All files access' for WoW Forever to read and update game files in this directory.\n\nPlease enable 'Allow access to manage all files' on the next screen.",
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
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("OPEN SETTINGS", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStoragePermissionDialog = false }) {
                    Text("CANCEL", color = WowMuted)
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
        )
    }

    if (showAppUpdateDialog) {
        appUpdate?.let { update ->
            AlertDialog(
                onDismissRequest = {
                    if (!isDownloadingAppUpdate) showAppUpdateDialog = false
                },
                title = {
                    Text(
                        text = "App Update Available (v${update.version})",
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
                                text = "Downloading: ${(appUpdateProgress * 100).toInt()}%",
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
                        colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = when {
                                isDownloadingAppUpdate -> "DOWNLOADING..."
                                downloadedApk?.exists() == true -> "INSTALL NOW"
                                else -> "UPDATE NOW"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                dismissButton = {
                    if (!isDownloadingAppUpdate) {
                        TextButton(onClick = { showAppUpdateDialog = false }) {
                            Text("LATER", color = WowMuted)
                        }
                    }
                },
                containerColor = Color(0xFF1B2838),
                shape = RoundedCornerShape(16.dp),
            )
        }
    }

    if (showAppUpdatePermissionDialog) {
        AlertDialog(
            onDismissRequest = { showAppUpdatePermissionDialog = false },
            title = {
                Text(
                    text = "Install Permission Required",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = WowGold,
                )
            },
            text = {
                Text(
                    text = "Android requires permission to install apps from WoW Forever.\n\nPlease enable 'Allow from this source' on the next screen.",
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
                    colors = ButtonDefaults.buttonColors(containerColor = WowBronze, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("OPEN SETTINGS", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAppUpdatePermissionDialog = false }) {
                    Text("CANCEL", color = WowMuted)
                }
            },
            containerColor = Color(0xFF1B2838),
            shape = RoundedCornerShape(16.dp),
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
                SectionTitle(if (isUpgrade) "WOW FOREVER HAS LAUNCHED" else "INSTALL WORLD OF WARCRAFT", WowGold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isUpgrade) {
                    "This folder has the Forever beta, which Blizzard is retiring. Upgrade to install the full release into " +
                        "$FLAVOR_DIR/. Your existing game data is reused, so only the new client downloads (about 100 MB)."
                } else {
                    "Downloads the ARM64 game client and archive indexes (about 250 MB) from Blizzard's CDN. The rest of the " +
                        "game streams in as you play and can grow past 50 GB, so pick a location with room to spare."
                },
                fontSize = 12.sp,
                color = Color(0xFFCBD5E1),
                lineHeight = 16.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Install location: $gamePath (${"%.1f".format(freeSpaceBytes / 1e9)} GB free)",
                fontSize = 11.sp,
                color = WowSubtle,
            )
            if (!isUpgrade) {
                LinkButton("Change Install Location", Icons.Default.FolderOpen, enabled = enabled, onClick = onChangeLocation)
                Text(
                    text = "Already copied the game from a PC? Use Locate Existing Files below.",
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
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = WowMuted)
        Spacer(modifier = Modifier.width(6.dp))
        Text(text, fontSize = 12.sp, color = WowMuted)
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

private const val PANVK_ASSET = "panvk-mali.zip"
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

    check(File(gameRoot, BUILD_INFO).exists()) { "Missing $BUILD_INFO in $gameRoot. Copy it from your WoW install." }
    try {
        ensureGameConfig(gameRoot, screenSize, GameRegion.saved(context))
        if (classicForever) {
            val contract = File(context.filesDir, "forever/contract.json")
            contract.parentFile?.mkdirs()
            require(!java.nio.file.Files.isSymbolicLink(contract.toPath())) { "Unsafe Classic Forever contract path." }
            val temporary = File.createTempFile("forever-contract-", ".tmp", contract.parentFile)
            context.assets.open("forever/contract.json").use { input -> temporary.outputStream().use(input::copyTo) }
            try {
                java.nio.file.Files.move(temporary.toPath(), contract.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                temporary.delete()
                throw IllegalStateException("Couldn't install the Classic Forever contract.", e)
            }
            // Fail before credentials are staged or the game is started if native patching is unavailable.
            try {
                com.wowforever.launcher.ForeverPatchBridge
            } catch (e: LinkageError) {
                throw IllegalStateException("Classic Forever patch support is unavailable in this app build.", e)
            }
            ensureClassicForeverConfig(gameRoot, screenSize)
        }
    } catch (e: Exception) {
        if (e.isPermissionDenied()) throw StorageAccessDeniedException(e)
        throw e
    }

    val arm64Exe = File(gameRoot, "$FLAVOR_DIR/$EXE_NAME")
    BattleNetSignIn.removeLoginFile(gameRoot)
    if (!classicForever) {
        BattleNetSignIn.load(context, BattleNetSignIn.ServerMode.OFFICIAL)?.let { login ->
            BattleNetSignIn.writeLoginFile(gameRoot, login)
            BattleNetSignIn.startLoginWatcher(gameRoot)
        }
    }
    if (!arm64Exe.exists()) {
        try {
            WowClientDownloader.download(gameRoot, onStatus)
        } catch (e: Exception) {
            if (!arm64Exe.exists()) throw IllegalStateException("Couldn't download $EXE_NAME: ${e.message}", e)
            Timber.w(e, "Client update check failed, launching the existing $EXE_NAME")
        }
    }

    onStatus("Configuring ${gpu.label} container...")
    val containerManager = ContainerManager(context)
    val config = containerConfig(context, gameRoot, gpu, screenSize).apply {
        put("execArgs", if (classicForever) "-d3d11 ${classicForeverConfigArgs()}" else "-d3d11")
    }
    val container = containerManager.getContainerById(CONTAINER_ID)
    if (container == null) {
        onStatus("Creating prefix environment (first boot)...")
        containerManager.createContainer(CONTAINER_ID, config)
    } else {
        container.loadData(config)
        container.saveData()
    }
    check(containerManager.hasContainer(CONTAINER_ID)) { "Container creation failed. Check system storage and logs." }
    return CONTAINER_ID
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
    require(!java.nio.file.Files.isSymbolicLink(classic.toPath())) { "Unsafe Classic Forever config path." }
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
    private val mainHandler = Handler(Looper.getMainLooper())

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
        )
        val contract = File(context.filesDir, "forever/contract.json").absolutePath
        val exe = File(root, "$FLAVOR_DIR/$EXE_NAME").absolutePath
        val eventHandler: (Any) -> Unit = { stopSession(session) }
        session.eventHandler = eventHandler
        PluviaApp.events.on<AndroidEvent.ForceCloseApp, Unit>(eventHandler)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(eventHandler)
        worker = Thread({
            var target: Pair<Int, Long>? = null
            var patched = false
            var lastNativeState: String? = null
            var scanAttempt = 0
            fun report(message: String, phase: ClassicForeverPatchDebug.Phase = ClassicForeverPatchDebug.Phase.ERROR) {
                if (session.cancelled.get() || active !== session) return
                ClassicForeverPatchDebug.setPhase(session.debugId, phase)
                ClassicForeverPatchDebug.add(session.debugId, message)
                Timber.i("Classic Forever patch status: %s", message)
                mainHandler.post { if (!session.cancelled.get()) app.gamenative.ui.util.SnackbarManager.show(message) }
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
                    ClassicForeverPatchDebug.add(session.debugId, "$phase result: $status; error=$errorKind; readBytes=${count("readBytes")}; readErrors=${count("readErrors")}; complete=$complete")
                } else if (phase == "find") {
                    ClassicForeverPatchDebug.add(session.debugId, "process discovery: $status")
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
                if (active === session && !session.cancelled.get()) Timber.i("ClassicForever process discovery and memory scanning started after explicit login action")
                while (active === session && !session.cancelled.get()) {
                    // Preserve login diagnostics after the explicit login action; discovery does not depend on Glue.
                    loginSignal.poll()
                    if (target != null && !isSameProcessAlive(target!!.first, target!!.second)) {
                        if (!patched) report("Classic Forever game process exited before patch verification.")
                        return@Thread
                    }
                    if (!patched && classicForeverStartupBudgetExpired(session.scanRequestedAtNanos.get(), System.nanoTime())) {
                        report("Classic Forever process discovery and memory scan timed out within 10 minutes of scan request; no patch was applied.")
                        return@Thread
                    }
                    val identity = target
                    if (identity == null) {
                        val attempt = ++scanAttempt
                        val elapsed = (System.nanoTime() - session.scanRequestedAtNanos.get()).coerceAtLeast(0L) / 1_000_000L
                        val scanText = "Process discovery START #$attempt after scan request +${elapsed} ms"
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
                                    report("Classic Forever discovery rejected the executable; no patch was applied."); return@Thread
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
                                          ClassicForeverPatchDebug.add(session.debugId, "Game process found; compatible memory store not yet validated")
                                         continue
                                     }
                                }
                            }
                            else -> { report("Classic Forever discovery failed; no patch was applied."); return@Thread }
                        }
                    } else {
                        val (pid, ticks) = identity
                        val inspectAttempt = ++scanAttempt
                        val inspectElapsed = (System.nanoTime() - session.scanRequestedAtNanos.get()).coerceAtLeast(0L) / 1_000_000L
                        val inspectStart = "Inspect START #$inspectAttempt after scan request +${inspectElapsed} ms"
                        ClassicForeverPatchDebug.add(session.debugId, inspectStart)
                        Timber.i("ClassicForever %s", inspectStart)
                        val inspected = nativeOperation(ClassicForeverPatchDebug.Operation.INSPECT) {
                            com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame(pid, ticks, exe, contract, false)
                        }
                        logNativeResult("inspect", inspected)
                        val status = inspected.optString("status", "ERROR")
                        if (patched && status !in setOf("VALIDATED", "ALREADY_PATCHED")) {
                            report("Classic Forever patch is no longer verified ($status).")
                            return@Thread
                        }
                        if (classicForeverMayApply(status, active === session && !session.cancelled.get(), isSameProcessAlive(pid, ticks))) {
                            if (!patched || status != "ALREADY_PATCHED") {
                                ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.STORE_FOUND)
                            }
                            ClassicForeverPatchDebug.add(session.debugId, "Compatible memory store validated ($status)")
                            val applyAttempt = ++scanAttempt
                            val applyElapsed = (System.nanoTime() - session.scanRequestedAtNanos.get()).coerceAtLeast(0L) / 1_000_000L
                            val applyStart = "Applying START #$applyAttempt after scan request +${applyElapsed} ms"
                            if (!patched || status != "ALREADY_PATCHED") {
                                ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.APPLYING)
                            }
                            ClassicForeverPatchDebug.add(session.debugId, applyStart)
                            Timber.i("ClassicForever %s", applyStart)
                            if (!patched && classicForeverStartupBudgetExpired(session.scanRequestedAtNanos.get(), System.nanoTime())) {
                                report("Classic Forever patch inspection timed out within 10 minutes of scan request.")
                                return@Thread
                            }
                            val applied = nativeOperation(ClassicForeverPatchDebug.Operation.APPLY) {
                                com.wowforever.launcher.ForeverPatchBridge.inspectOwnedGame(pid, ticks, exe, contract, true)
                            }
                            logNativeResult("apply", applied)
                            val appliedStatus = applied.optString("status", "ERROR").takeIf { it in setOf("PATCHED", "ALREADY_PATCHED", "NOT_FOUND", "INCOMPLETE", "REJECTED", "ERROR") } ?: "UNKNOWN"
                            if (appliedStatus !in setOf("PATCHED", "ALREADY_PATCHED")) {
                                report("Classic Forever patch failed ($appliedStatus); credentials were not logged."); return@Thread
                            }
                            if (active !== session || session.cancelled.get() || !isSameProcessAlive(pid, ticks)) return@Thread
                            val firstVerifiedPatch = !patched
                            patched = true
                            if (firstVerifiedPatch) report("Classic Forever patch verified ($appliedStatus).", ClassicForeverPatchDebug.Phase.PATCHED)
                            else ClassicForeverPatchDebug.setPhase(session.debugId, ClassicForeverPatchDebug.Phase.PATCHED)
                        } else if (status !in setOf("INCOMPLETE", "NOT_FOUND")) {
                            report("Classic Forever patch inspection failed ($status); no patch was applied."); return@Thread
                        }
                    }
                    if (patched) Thread.sleep(5_000L)
                    else Thread.sleep(500L)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                if (active === session && !session.cancelled.get()) { Timber.e("Classic Forever patch worker failed (%s)", e.javaClass.simpleName); ClassicForeverPatchDebug.add(session.debugId, "Worker error: ${e.javaClass.simpleName}"); report("Classic Forever patch worker failed.") }
            } finally {
                if (active === session && session.cancelled.get()) unregisterEvents(session)
            }
        }, "classic-forever-patch").also { it.isDaemon = true; it.start() }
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
    if (gpu.mali) installDriver(context, WowGraphicsProfile.PANVK_DRIVER, PANVK_ASSET, onStatus)

    val protonDir = File(ImageFs.getSharedProtonDir(context), PROTON_VERSION)
    if (!File(protonDir, "profile.json").exists() || !File(protonDir, "bin/wine").exists()) {
        onStatus("Extracting Proton 11 ARM64EC (takes ~10s)...")
        check(extractBundledWcp(context, "$PROTON_VERSION.wcp", protonDir)) { "Failed to extract Proton or graphics components." }
        File(protonDir, "bin").listFiles()?.forEach {
            it.setExecutable(true, false)
            it.setReadable(true, false)
        }
    }

    val dxvkDir = File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_DXVK), DXVK_VERSION)
    if (!File(dxvkDir, "profile.json").exists()) {
        onStatus("Extracting DXVK ARM64...")
        if (!extractBundledWcp(context, "dxvk-$DXVK_VERSION.wcp", dxvkDir)) Timber.e("Failed to extract DXVK")
    }

    ImageFsInstaller.ensureBionicLib(context, ImageFs.find(context).rootDir)
    ContentsManager(context).syncContents()
}

private fun installDriver(context: Context, driverName: String, assetZip: String, onStatus: (String) -> Unit) {
    val driverDir = File(context.filesDir, "contents/adrenotools/$driverName")
    if (driverName == WowGraphicsProfile.PANVK_DRIVER) {
        if (!PanvkRuntimeFiles.isValidInstall(driverDir)) {
            onStatus("Repairing Mali PanVK driver installation...")
            FileUtils.delete(driverDir)
            driverDir.mkdirs()
            val extracted = try {
                FileUtils.extractZipFromAssets(context, "bundled_components/$assetZip", driverDir)
            } catch (e: Exception) {
                throw IllegalStateException("Failed to extract bundled Mali PanVK runtime from $assetZip", e)
            }
            check(extracted && PanvkRuntimeFiles.isValidInstall(driverDir)) {
                "Bundled Mali PanVK runtime is missing or invalid: bundled_components/$assetZip"
            }
        }
        return
    }
    if (!File(driverDir, "meta.json").exists()) {
        onStatus("Installing $driverName driver...")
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
