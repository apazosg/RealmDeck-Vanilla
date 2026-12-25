package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import android.view.InputDevice
import app.gamenative.R
import app.gamenative.ui.screen.wow.WowClientDownloader.BUILD_INFO
import app.gamenative.ui.screen.wow.WowClientDownloader.EXE_NAME
import app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.LEGACY_FLAVOR_DIR
import app.gamenative.ui.screen.wow.WowClientDownloader.TARGET_PRODUCT
import app.gamenative.ui.screen.wow.assistant.AssistantSavedVariables
import app.gamenative.ui.screen.wow.addons.ForeverAddons
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.FileUtils
import com.winlator.core.TarCompressorUtils
import com.winlator.inputcontrols.ControllerManager
import com.winlator.xenvironment.ImageFs
import com.winlator.xenvironment.ImageFsInstaller
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.zip.ZipOutputStream

internal const val WOW_CONTAINER_ID = "wow_forever"
internal const val VANILLA_CONTAINER_ID = "realmdeck_vanilla_112"
private const val PROTON_VERSION = "proton-11.0-14.1-arm64ec"
private const val PROTON_VERSION_CODE = 18
private const val PROTON_ASSET = "DroidDeck-proton-11.0-14.1-arm64ec.wcp"
private const val DXVK_VERSION = "3.2-upstream-arm64-1011dd9"
internal const val DEFAULT_CAMERA_ZOOM = 0.5f
internal val CAMERA_ZOOM_RANGE = 0.25f..3.34f
internal const val DEFAULT_RENDER_SCALE_PERCENT = 100
internal const val CAMERA_SENSITIVITY_PERCENT = "camera_sensitivity_percent"
internal const val DEFAULT_CAMERA_SENSITIVITY_PERCENT = 100

private fun graphicsDriverConfig(gpu: WowGraphicsProfile, maliOptions: String = WowGraphicsProfile.MALI_GRAPHICS_OPTIONS): String =
    if (gpu.mali) "version=${gpu.driver},adrenotoolsTurnip=1,$maliOptions,quality=high"
    else "version=${gpu.driver},adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high"

private fun dxvkConfig(gpu: WowGraphicsProfile): String =
    if (gpu.mali) "version=$DXVK_VERSION-1,${WowGraphicsProfile.MALI_DXVK_OPTIONS}" else "version=$DXVK_VERSION-1"

internal fun prefs(context: Context) = context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
internal const val CAS_SIZE_LIMIT = "casContainerSizeLimit"
internal const val RENDER_SCALE_PERCENT = "render_scale_percent"

internal class StorageAccessDeniedException(cause: Throwable) : Exception(cause)

internal fun Throwable.isPermissionDenied() =
    message?.let { "EPERM" in it || "Operation not permitted" in it } == true

internal fun prepareLaunch(
    context: Context,
    gameRoot: File,
    gpu: WowGraphicsProfile,
    screenSize: String,
    serverMode: BattleNetSignIn.ServerMode = BattleNetSignIn.ServerMode.OFFICIAL,
    graphicsQuality: WowGraphicsQuality = WowGraphicsQuality.saved(context),
    renderScalePercent: Int,
    onStatus: (String) -> Unit,
): String {
    app.gamenative.Diagnostics.recordLaunchPhase("runtime", "$PROTON_VERSION-$PROTON_VERSION_CODE")
    val hasPhysicalGamepad = InputDevice.getDeviceIds().any { id -> ControllerManager.isGameController(InputDevice.getDevice(id)) }
    val launchEpoch = System.currentTimeMillis() / 1000
    val addonStore = ForeverAddons.Store(File(gameRoot, FLAVOR_DIR))
    if (addonStore.hasPendingTransaction()) addonStore.recover()
    AssistantSavedVariables.recover(context, gameRoot, forceSnapshotCheck = true)
    BattleNetSignIn.removeLoginFileOrThrow(gameRoot)
    installBundledComponents(context, gpu, onStatus)

    check(File(gameRoot, BUILD_INFO).exists()) { context.getString(R.string.cf_launcher_missing_build_info, BUILD_INFO, gameRoot.absolutePath) }
    try {
        val storageLimitGb = prefs(context).getInt(CAS_SIZE_LIMIT, 0)
        ensureGameConfig(gameRoot, screenSize, GameRegion.saved(context), graphicsQuality, storageLimitGb, renderScalePercent, hasPhysicalGamepad)
        installRealmDeckBridgeAddon(context, File(gameRoot, FLAVOR_DIR), prefs(context).getFloat("camera_zoom", DEFAULT_CAMERA_ZOOM), hasPhysicalGamepad, launchEpoch)
        if (serverMode != BattleNetSignIn.ServerMode.OFFICIAL) {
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
            if (serverMode == BattleNetSignIn.ServerMode.CLASSIC_FOREVER) {
                ensureClassicForeverConfig(gameRoot, screenSize, graphicsQuality, storageLimitGb, renderScalePercent, hasPhysicalGamepad)
            } else if (serverMode == BattleNetSignIn.ServerMode.FOREVER_EU) {
                ensureForeverEuConfig(gameRoot, screenSize, graphicsQuality, storageLimitGb, renderScalePercent, hasPhysicalGamepad)
            } else {
                ensureForeverPlusConfig(gameRoot, screenSize, graphicsQuality, storageLimitGb, renderScalePercent, hasPhysicalGamepad)
            }
        }
    } catch (e: Exception) {
        if (e.isPermissionDenied()) throw StorageAccessDeniedException(e)
        throw e
    }

    val arm64Exe = File(gameRoot, "$FLAVOR_DIR/$EXE_NAME")
    BattleNetSignIn.removeLoginFile(gameRoot)
    if (!arm64Exe.exists()) {
        try {
            WowClientDownloader.download(gameRoot, useLatest = serverMode != BattleNetSignIn.ServerMode.CLASSIC_FOREVER, onStatus = onStatus)
        } catch (e: Exception) {
            if (!arm64Exe.exists()) throw IllegalStateException(context.getString(R.string.cf_launcher_download_client_failed, EXE_NAME, e.message ?: ""), e)
            Timber.w(e, "Client update check failed, launching the existing $EXE_NAME")
        }
    }

    onStatus(context.getString(R.string.cf_launcher_configuring_container, gpu.label))
    val containerManager = ContainerManager(context)
    val config = containerConfig(context, gameRoot, gpu, screenSize).apply {
        put("execArgs", when (serverMode) {
            BattleNetSignIn.ServerMode.OFFICIAL -> "-d3d11"
            BattleNetSignIn.ServerMode.CLASSIC_FOREVER -> "-d3d11 ${classicForeverConfigArgs()}"
            BattleNetSignIn.ServerMode.FOREVER_PLUS -> "-d3d11 ${foreverPlusConfigArgs()}"
            BattleNetSignIn.ServerMode.FOREVER_EU -> "-d3d11 ${foreverEuConfigArgs()}"
        })
    }
    val container = containerManager.getContainerById(WOW_CONTAINER_ID)
    val prefixState: String
    if (container == null) {
        onStatus(context.getString(R.string.cf_launcher_create_prefix))
        containerManager.createContainer(WOW_CONTAINER_ID, config)
        prefixState = "created"
    } else {
        container.loadData(config)
        container.saveData()
        prefixState = "reused"
    }
    check(containerManager.hasContainer(WOW_CONTAINER_ID)) { context.getString(R.string.cf_launcher_container_failed) }
    app.gamenative.Diagnostics.recordLaunchPhase("prefix", prefixState)
    BattleNetSignIn.load(context, serverMode)?.let { login ->
        BattleNetSignIn.stageLoginFile(gameRoot, login)
    }
    return WOW_CONTAINER_ID
}

internal fun migrateLegacyRealmDeckAddons(context: Context, flavorRoot: File) {
    val interfaceDir = File(flavorRoot, "Interface")
    if (legacyRealmDeckAddons(interfaceDir).any { it.isDirectory }) {
        installRealmDeckBridgeAddon(context, flavorRoot, prefs(context).getFloat("camera_zoom", DEFAULT_CAMERA_ZOOM))
    }
}

private fun legacyRealmDeckAddons(interfaceDir: File) =
    listOf("AddOns", ".forever-addons/disabled").flatMap { folder ->
        listOf("WoWForeverCameraZoom", "WoWForeverAssistantBridge").map { name -> File(interfaceDir, "$folder/$name") }
    }

private fun installRealmDeckBridgeAddon(
    context: Context,
    flavorRoot: File,
    zoom: Float,
    hasPhysicalGamepad: Boolean = false,
    launchEpoch: Long = System.currentTimeMillis() / 1000,
) {
    val interfaceDir = File(flavorRoot, "Interface")
    val disabled = File(interfaceDir, ".forever-addons/disabled")
    val disabledAddon = File(disabled, "RealmDeckBridge")
    val addon = if (disabledAddon.exists()) disabledAddon else File(interfaceDir, "AddOns/RealmDeckBridge")
    addon.mkdirs()
    for (name in listOf("AssistantChatWorld.lua", "CameraZoom.lua", "MobileHUD.lua", "MobileUI.lua")) {
        context.assets.open("assistant/$name").use { input ->
            File(addon, name).outputStream().use(input::copyTo)
        }
    }
    val configuredZoom = zoom.coerceIn(CAMERA_ZOOM_RANGE)
    File(addon, "Config.lua").writeText("local _, addon = ...\naddon.cameraZoom = $configuredZoom\n")
    context.assets.open("assistant/RealmDeckBridge.toc").use { input ->
        File(addon, "RealmDeckBridge.toc").outputStream().use(input::copyTo)
    }
    val addonsDir = File(interfaceDir, "AddOns")
    for (name in listOf("ForeverGo", "ForeverGo_Touch", "ForeverGo_Controller")) {
        copyAssetTree(context, "wow/addons/$name", File(addonsDir, name))
    }
    File(addonsDir, "ForeverGo/Settings.lua").writeText(
        "ForeverGoAppSettings = { heartbeat = time(), keys = { { key = 'STICK', point = 'BOTTOMLEFT', x = 56, y = 36, size = 174, maxScale = 1.8 }, { key = 'JUMP', point = 'BOTTOMRIGHT', x = 168.5, y = 22, size = 42 } }, session = { v = '${if (hasPhysicalGamepad) "pad" else "touch"}', at = $launchEpoch } }\n",
    )
    legacyRealmDeckAddons(interfaceDir).forEach { retireLegacyAddon(it, interfaceDir) }
}

private fun copyAssetTree(context: Context, assetPath: String, destination: File) {
    val entries = context.assets.list(assetPath).orEmpty()
    if (entries.isEmpty()) {
        destination.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input -> destination.outputStream().use(input::copyTo) }
    } else {
        destination.mkdirs()
        entries.forEach { entry -> copyAssetTree(context, "$assetPath/$entry", File(destination, entry)) }
    }
}

private fun retireLegacyAddon(addon: File, interfaceDir: File) {
    if (!addon.exists()) return
    val retired = File(interfaceDir, ".forever-addons/retired")
    retired.mkdirs()
    var destination = File(retired, addon.name)
    var suffix = 1
    while (java.nio.file.Files.exists(destination.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
        destination = File(retired, "${addon.name}-$suffix").also { suffix++ }
    }
    java.nio.file.Files.move(addon.toPath(), destination.toPath())
}

private fun containerConfig(context: Context, gameRoot: File, gpu: WowGraphicsProfile, screenSize: String): JSONObject {
    val samsungEnv = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) " FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1" else ""
    val driverDir = File(context.filesDir, "contents/adrenotools/${gpu.driver}")
    val maliEnv = if (gpu.mali) {
        val adrenotoolsEnv = if (gpu.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) "" else " ADRENOTOOLS_DRIVER_PATH=${driverDir.path}/ ADRENOTOOLS_DRIVER_NAME=libvulkan_panfrost.so"
        "$adrenotoolsEnv WINEDLLOVERRIDES=${WowGraphicsProfile.MALI_COMPILER_OVERRIDE}"
    } else ""
    val envVars = "WRAPPER_MAX_IMAGE_COUNT=0 ZINK_DESCRIPTORS=lazy ZINK_DEBUG=compact,deck_emu MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB mesa_glthread=true WINEESYNC=0 MESA_VK_WSI_PRESENT_MODE=mailbox TU_DEBUG=${gpu.tuDebug} VKD3D_SHADER_MODEL=6_0 PULSE_LATENCY_MSEC=144$maliEnv$samsungEnv"
    val graphicsConfig = if (gpu.mali) {
        val options = WowGraphicsProfile.MALI_GRAPHICS_OPTIONS
            .replace("bcnEmulation=none", "bcnEmulation=full")
            .replace("bcnEmulationCache=0", "bcnEmulationCache=1") + ",transcoder=gpu"
        graphicsDriverConfig(gpu, options)
    } else graphicsDriverConfig(gpu)
    return JSONObject().apply {
        put("id", WOW_CONTAINER_ID)
        put("name", "WoW Forever")
        put("screenSize", screenSize)
        put("envVars", envVars)
        put("graphicsDriver", if (gpu.mali && gpu.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) "wrapper-gamenative" else "Wrapper")
        put("graphicsDriverVersion", gpu.driver)
        put("graphicsDriverConfig", graphicsConfig)
        put(
            "displayRenderer",
            if (Build.MODEL.contains("2602BPC18G") && Build.VERSION.SDK_INT >= 36) "surfaceflinger" else "vulkan",
        )
        put("dxwrapper", "dxvk-$DXVK_VERSION-1")
        put("dxwrapperConfig", dxvkConfig(gpu))
        put("wineVersion", "$PROTON_VERSION-$PROTON_VERSION_CODE")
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

internal suspend fun prepareVanillaLaunch(
    context: Context,
    gamePath: String,
    driver: String,
    screenSize: String,
    renderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    onStatus: (String) -> Unit,
): String {
    val effectiveScreenSize = scaledRenderResolution(screenSize, renderScalePercent.coerceIn(33, 200))
    val gameRoot = File(gamePath).absoluteFile
    val executable = File(gameRoot, "WoW.exe")
    check(executable.isFile) { "OctoWoW client not found at ${executable.absolutePath}" }
    installBundledQuestie(context, gameRoot)
    installClassicApi(gameRoot, onStatus)
    installVanillaD3d9(context, gameRoot)
    val gpu = WowGraphicsProfile.detect(com.winlator.core.GPUInformation.getRenderer(context), false).copy(
        driver = driver,
        screenSize = effectiveScreenSize,
        label = "Mali",
        edition = "Mali / PanVK",
        mali = true,
    )
    installBundledComponents(context, gpu, onStatus)
    onStatus("Configuring RealmDeck Vanilla container")
    val mesaCache = File(context.cacheDir, "vanilla-mesa/${gpu.driver}").apply { mkdirs() }
    val dxvkCache = File(gameRoot, ".dxvk-cache").apply { mkdirs() }
    val systemVulkan = gpu.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER
    val graphicsConfig = if (systemVulkan) {
        val options = WowGraphicsProfile.MALI_GRAPHICS_OPTIONS
            .replace("bcnEmulation=none", "bcnEmulation=full")
            .replace("bcnEmulationCache=0", "bcnEmulationCache=1") + ",transcoder=gpu"
        graphicsDriverConfig(gpu, options)
    } else graphicsDriverConfig(gpu)
    val config = JSONObject().apply {
        put("id", VANILLA_CONTAINER_ID)
        put("name", "RealmDeck Vanilla")
        put("screenSize", effectiveScreenSize)
        put("envVars", "WRAPPER_MAX_IMAGE_COUNT=0 ZINK_DESCRIPTORS=lazy ZINK_DEBUG=compact,deck_emu WINEESYNC=0 MESA_VK_WSI_PRESENT_MODE=mailbox WINEDLLOVERRIDES=d3d9,winmm=n,b DXVK_HUD=fps " +
            "MESA_SHADER_CACHE_DISABLE=false MESA_SHADER_CACHE_MAX_SIZE=512MB MESA_SHADER_CACHE_DIR=${mesaCache.path} " +
            "DXVK_SHADER_CACHE=1 DXVK_SHADER_CACHE_PATH=G:/${dxvkCache.name}")
        put("graphicsDriver", "wrapper-gamenative")
        put("graphicsDriverVersion", gpu.driver)
        put("graphicsDriverConfig", "$graphicsConfig,presentMode=mailbox")
        put("displayRendererMode", "gl")
        put("dxwrapper", "dxvk-$DXVK_VERSION-1")
        put("dxwrapperConfig", dxvkConfig(gpu))
        put("wineVersion", "$PROTON_VERSION-$PROTON_VERSION_CODE")
        put("containerVariant", "bionic")
        put("fexcoreVersion", "2609-0")
        put("emulator", "wowbox64")
        put("box64Version", "0.4.2")
        put("drives", "D:/storage/emulated/0/DownloadE:${File(context.filesDir.parentFile, "storage").path}G:${gameRoot.path}")
        put("executablePath", "G:\\WoW.exe")
        put("execArgs", "")
        put("showFPS", true)
        put("suspendPolicy", Container.SUSPEND_POLICY_NEVER)
        put("startupSelection", Container.STARTUP_SELECTION_AGGRESSIVE.toInt())
        put("wow64Mode", true)
        put("wincomponents", "direct3d=0,directsound=0,directinput8=0,directinput=0,directmusic=0,directplay=0,opengl=0")
    }
    val manager = ContainerManager(context)
    val existing = manager.getContainerById(VANILLA_CONTAINER_ID)
    if (existing == null) manager.createContainer(VANILLA_CONTAINER_ID, config)
    else existing.loadData(config).also { existing.saveData() }
    check(manager.hasContainer(VANILLA_CONTAINER_ID)) { "RealmDeck Vanilla container creation failed" }
    val vanillaPrefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
    ensureVanillaConfig(gameRoot, effectiveScreenSize, vanillaPrefs.getString("graphics_quality", null))
    installRealmDeckVanillaAddon(
        context,
        gameRoot,
        effectiveScreenSize.substringAfter('x').toInt(),
        if (vanillaPrefs.contains("camera_zoom")) vanillaPrefs.getFloat("camera_zoom", 1f) else null,
    )
    return VANILLA_CONTAINER_ID
}

internal fun installBundledQuestie(context: Context, gameRoot: File) {
    val store = ForeverAddons.Store(gameRoot)
    if (store.hasPendingTransaction()) store.recover()
    for (addon in store.list()) {
        val folder = addon.folders.firstOrNull { it.equals("Questie-Octo", ignoreCase = true) } ?: continue
        val base = if (addon.enabled) "AddOns" else ".forever-addons/disabled"
        val arrow = File(gameRoot, "Interface/$base/$folder/Map/Arrow.lua")
        if (arrow.isFile) {
            val source = arrow.readText()
            val anchor = "frame:SetPoint(\"CENTER\",UIParent,\"CENTER\",0,"
            val updated = source.replace("${anchor}-100)", "${anchor}135)")
                .replace("${anchor}-80)", "${anchor}135)")
            if (updated != source) arrow.writeText(updated)
        }
        return
    }

    val archive = File.createTempFile("questie-octo-", ".zip", context.cacheDir)
    try {
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            fun addTree(assetPath: String, archivePath: String) {
                val entries = context.assets.list(assetPath).orEmpty()
                if (entries.isEmpty()) {
                    zip.putNextEntry(java.util.zip.ZipEntry(archivePath))
                    context.assets.open(assetPath).use { it.copyTo(zip) }
                    zip.closeEntry()
                } else {
                    entries.forEach { entry -> addTree("$assetPath/$entry", "$archivePath/$entry") }
                }
            }
            addTree("vanilla/addons/Questie-Octo", "Questie-Octo")
        }
        store.installLocal(archive)
    } finally {
        archive.delete()
    }
}

internal val isVanillaPixel10a: Boolean get() = android.os.Build.MODEL == "Pixel 10a"

private fun installVanillaD3d9(context: Context, gameRoot: File) {
    val dll = File(gameRoot, "d3d9.dll")
    if (dll.exists()) {
        if (dll.length() != 8_097_792L) return
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(dll.readBytes())
        if (hash.joinToString("") { "%02x".format(it) } != "6db168cd45c664e8143d69936f5f70bbb7e1f51e806537e1b95f21843bf2edfb") return
    }

    val temporary = File.createTempFile("d3d9-", ".tmp", gameRoot)
    try {
        context.assets.open("dxvk-2.7.1-gplasync/x32/d3d9.dll").use { input -> temporary.outputStream().use(input::copyTo) }
        android.system.Os.rename(temporary.path, dll.path)
    } finally {
        temporary.delete()
    }
}

private fun ensureVanillaConfig(gameRoot: File, screenSize: String, quality: String?) {
    val server = "play.octowow.st"
    val realmList = File(gameRoot, "realmlist.wtf")
    val directive = "set realmlist \"$server\""
    val previous = if (realmList.isFile) realmList.readText() else ""
    val realmLine = Regex("(?im)^[ \\t]*set[ \\t]+realmlist[ \\t]+[^\\r\\n]*")
    val updatedRealm = if (realmLine.containsMatchIn(previous)) realmLine.replace(previous, directive)
        else "$directive\r\n$previous"
    if (updatedRealm != previous) realmList.writeText(updatedRealm)
    val config = File(gameRoot, "WTF/Config.wtf")
    config.parentFile?.mkdirs()
    val bytes = if (config.isFile) config.readBytes() else byteArrayOf()
    val (charset, bomSize) = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
        else -> Charsets.ISO_8859_1 to 0
    }
    val content = String(bytes, bomSize, bytes.size - bomSize, charset)
    val newline = if ("\r\n" in content) "\r\n" else "\n"
    val settings = linkedMapOf("realmList" to server, "gxResolution" to screenSize, "gxCursor" to "1", "scriptMemory" to "0") + when (quality?.lowercase()) {
        "low" -> mapOf(
            "farclip" to "300", "horizonfarclip" to "2112", "frillDensity" to "16",
            "detailDoodadAlpha" to "0", "smallCull" to "0.01", "baseMip" to "1", "lodDist" to "100",
            "waterLOD" to "0", "specular" to "0", "pixelShaders" to "1", "M2UseShaders" to "1",
        )
        "medium" -> mapOf(
            "farclip" to "600", "horizonfarclip" to "2112", "frillDensity" to "128",
            "detailDoodadAlpha" to "50", "smallCull" to "0.01", "baseMip" to "0", "lodDist" to "200",
            "waterLOD" to "1", "specular" to "1", "pixelShaders" to "1", "M2UseShaders" to "1",
        )
        "high" -> mapOf(
            "farclip" to "777", "horizonfarclip" to "2112", "frillDensity" to "256",
            "detailDoodadAlpha" to "100", "smallCull" to "0.01", "baseMip" to "0", "lodDist" to "300",
            "waterLOD" to "2", "specular" to "1", "pixelShaders" to "1", "M2UseShaders" to "1",
        )
        else -> emptyMap()
    }
    val settingLine = Regex("(?im)^[ \\t]*SET[ \\t]+([^ \\t]+)[ \\t]+[^\\r\\n]*")
    val settingsByName = settings.entries.associate { it.key.lowercase() to it.value }
    var updated = settingLine.replace(content) { match ->
        settingsByName[match.groupValues[1].lowercase()]?.let { "SET ${match.groupValues[1]} \"$it\"" } ?: match.value
    }
    val present = settingLine.findAll(content).map { it.groupValues[1].lowercase() }.toSet()
    val additions = settings.filterKeys { it.lowercase() !in present }.map { (key, value) -> "SET $key \"$value\"" }
    if (additions.isNotEmpty()) updated += (if (updated.isEmpty() || updated.endsWith("\n")) "" else newline) + additions.joinToString(newline) + newline
    if (updated != content || !config.exists()) {
        config.writeBytes(bytes.copyOfRange(0, bomSize) + updated.toByteArray(charset))
    }
}

private fun installRealmDeckVanillaAddon(context: Context, gameRoot: File, height: Int, cameraZoom: Float?) {
    val addon = File(gameRoot, "Interface/AddOns/RealmDeckVanilla")
    addon.mkdirs()
    copyAssetTree(context, "vanilla/Round.lua", File(addon, "Round.lua"))
    copyAssetTree(context, "vanilla/RoundCircle.tga", File(addon, "RoundCircle.tga"))
    copyAssetTree(context, "vanilla/RoundRing.tga", File(addon, "RoundRing.tga"))
    copyAssetTree(context, "vanilla/Touch.lua", File(addon, "Touch.lua"))
    context.assets.open("assistant/AssistantChatWorldVanilla.lua").use { input ->
        File(addon, "AssistantChatWorldVanilla.lua").outputStream().use(input::copyTo)
    }
    context.assets.open("assistant/AssistantChatWorldBindings.xml").use { input ->
        File(addon, "Bindings.xml").outputStream().use(input::copyTo)
    }
    File(addon, "RealmDeckVanilla.toc").writeText("## Title: RealmDeck Vanilla\n## Interface: 11200\n## SavedVariablesPerCharacter: RealmDeckTouchLayout\nRealmDeckVanilla.lua\nRound.lua\nTouch.lua\nAssistantChatWorldVanilla.lua\nBindings.xml\n")
    File(addon, "RealmDeckVanilla.lua").writeText(
        """-- Turtle Smallfolk uses a plain quote search in applyChar. Scan bytes instead,
-- only during decoding, and leave escaped quotes and validation to the parser.
if type(Smallfolk) == "table" and type(Smallfolk.loads) == "function" and type(applyChar) == "function" then
  local loads = Smallfolk.loads
  Smallfolk.loads = function(msg, limit)
    local find = string.find
    string.find = function(text, pattern, start, plain)
      if text == msg and pattern == '"' and plain and start and start > 0 then
        for i = start, string.len(text) do
          if string.byte(text, i) == 34 then return i, i end
        end
        error("Unterminated Smallfolk string at byte " .. start)
      end
      return find(text, pattern, start, plain)
    end
    local ok, value = pcall(loads, msg, limit)
    string.find = find
    if not ok then error(value, 0) end
    return value
  end
end

-- The server sends OctoRadio blocks even to clients without the radio addon.
-- Register last: AIO rejects duplicates and keeps the existing handler.
if type(AIO) == "table" and type(AIO.RegisterEvent) == "function" then
  local radio = CreateFrame("Frame")
  radio:RegisterEvent("PLAYER_LOGIN")
  radio:SetScript("OnEvent", function()
    pcall(AIO.RegisterEvent, "OctoRadio", function() end)
  end)
end

-- MobileContext: signature D3, enabled, interact, Vanilla layout profile 4, even parity.
local hud = CreateFrame("Frame", nil, UIParent)
hud:SetFrameStrata("TOOLTIP")
hud:Hide()
local px = UIParent:GetHeight() / $height
hud:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16 * px, -px)
hud:SetWidth(52 * px)
hud:SetHeight(44 * px)
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetAllPoints(hud)
bg:SetTexture(0, 0, 0)
for _, i in ipairs({0, 1, 4, 6, 7, 8, 12, 58}) do
  local cell = hud:CreateTexture(nil, "OVERLAY")
  cell:SetTexture(1, 1, 1)
  cell:SetWidth(4 * px)
  cell:SetHeight(4 * px)
  cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
end
-- Panel bit and width 127/255: eight bits together preserve parity.
local panel = CreateFrame("Frame", nil, hud)
panel:SetAllPoints(hud)
panel:Hide()
for _, i in ipairs({9, 16, 17, 18, 19, 20, 21, 22}) do
  local cell = panel:CreateTexture(nil, "OVERLAY")
  cell:SetTexture(1, 1, 1)
  cell:SetWidth(4 * px)
  cell:SetHeight(4 * px)
  cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
end
-- Vanilla uses the spare stick bytes for the wheel centre and percentage.
local cells = {}
local function makeCell(i)
  local cell = hud:CreateTexture(nil, "OVERLAY")
  cells[i] = cell
  cell:SetTexture(1, 1, 1)
  cell:SetWidth(4 * px)
  cell:SetHeight(4 * px)
  cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
  cell:Hide()
end
makeCell(10)
makeCell(13)
makeCell(62)
makeCell(64)
for i = 24, 55 do makeCell(i) end
-- Each pair of rows carries x, y, diameter, presence and even parity.
for i = 65, 142 do makeCell(i) end
local function writeControl(first, control)
  local value = floor(control[1] * 255 / 1440 + 0.5) + 256 * floor(control[2] * 255 / 664 + 0.5) + 65536 * floor(control[3] * 255 / 664 + 0.5)
  local parity = 1
  for i = first, first + 23 do
    if mod(value, 2) == 1 then cells[i]:Show(); parity = 1 - parity else cells[i]:Hide() end
    value = floor(value / 2)
  end
  cells[first + 24]:Show()
  if parity == 1 then cells[first + 25]:Show() else cells[first + 25]:Hide() end
  return control
end
local lastStick, lastJump, lastSettings
local lastX, lastY, lastSize, lastEdit, lastAutoLoot, lastBagLeft
hud:SetScript("OnUpdate", function()
  -- Vanilla uses the spare opacity byte for the left edge of the right-hand bags.
  local bagLeft = 255
  for _, name in ipairs(ContainerFrame1.bags) do
    local frame = getglobal(name)
    if frame:IsVisible() and frame:GetLeft() then
      bagLeft = math.min(bagLeft, floor(255 * frame:GetLeft() * frame:GetEffectiveScale() / (UIParent:GetWidth() * UIParent:GetEffectiveScale())))
    end
  end
  if RealmDeckJump ~= lastJump then lastJump = writeControl(65, RealmDeckJump) end
  if RealmDeckStick ~= lastStick then lastStick = writeControl(91, RealmDeckStick) end
  if RealmDeckSettings ~= lastSettings then lastSettings = writeControl(117, RealmDeckSettings) end
  if lastBagLeft ~= bagLeft or lastEdit ~= RealmDeckTouchEditing or lastX ~= RealmDeckWheelX or lastY ~= RealmDeckWheelY or lastSize ~= RealmDeckWheelPercent or lastAutoLoot ~= RealmDeckTouchLayout.autoLoot then
    lastBagLeft = bagLeft
    lastX, lastY, lastSize, lastEdit, lastAutoLoot = RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent, RealmDeckTouchEditing, RealmDeckTouchLayout.autoLoot
    if lastAutoLoot then cells[62]:Show() else cells[62]:Hide() end
    local parity = (lastEdit and 1 or 0) + (lastAutoLoot and 1 or 0)
    if bagLeft < 255 then cells[10]:Show(); parity = parity + 1 else cells[10]:Hide() end
    if lastEdit then cells[13]:Show() else cells[13]:Hide() end
    local value = floor((lastX or 1320) * 255 / 1440 + 0.5) + 256 * floor((lastY or 414) * 255 / 664 + 0.5) + 65536 * (lastSize or 100)
    value = value + 16777216 * math.max(0, bagLeft)
    for i = 24, 55 do
      if mod(value, 2) == 1 then cells[i]:Show(); parity = 1 - parity else cells[i]:Hide() end
      value = floor(value / 2)
    end
    if mod(parity, 2) == 1 then cells[64]:Show() else cells[64]:Hide() end
  end
  if SpellBookFrame and SpellBookFrame:IsVisible() then panel:Show() else panel:Hide() end
end)
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:SetScript("OnEvent", function()
  if event == "PLAYER_ENTERING_WORLD" then hud:Show() else hud:Hide() end
end)
local target = ${cameraZoom?.coerceIn(1f, 50f) ?: "nil"}
if target then
  local frame = CreateFrame("Frame")
  frame:RegisterEvent("PLAYER_ENTERING_WORLD")
  frame:SetScript("OnEvent", function()
    frame:SetScript("OnUpdate", function()
      frame:SetScript("OnUpdate", nil)
      SetCVar("cameraDistanceMaxFactor", "1")
      SetCVar("cameraDistanceMax", tostring(target))
      CameraZoomOut(50)
    end)
  end)
end
""".trimIndent() + "\n",
    )
}

private val CONFIG_DEFAULTS = linkedMapOf(
    "agentUID" to "\"$TARGET_PRODUCT\"",
    "gxApi" to "\"D3D11\"",
    "textLocale" to "\"enUS\"",
    "audioLocale" to "\"enUS\"",
    "gxMaximize" to "\"1\"",
    "graphicsQuality" to "\"0\"",
    "ResampleQuality" to "\"0\"",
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

internal fun ensureGameConfig(
    root: File,
    screenSize: String,
    region: GameRegion?,
    graphicsQuality: WowGraphicsQuality? = null,
    storageLimitGb: Int = 0,
    renderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    hasPhysicalGamepad: Boolean = false,
) {
    val flavorDir = File(root, FLAVOR_DIR)
    flavorDir.mkdirs()
    val flavorInfo = File(flavorDir, ".flavor.info")
    if (!flavorInfo.exists()) {
        flavorInfo.writeText("Product Flavor!STRING:0\n$TARGET_PRODUCT\n")
    }
    // Handheld defaults are only written on first boot so in-game changes stick, except for launcher-managed
    // settings forced on every launch. gxApi: DXVK only works with D3D11, and a config copied from a Mac would otherwise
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

    val forced = mapOf(
        "gxApi" to CONFIG_DEFAULTS.getValue("gxApi"),
        "portal" to "\"${region?.name ?: portalOf(root)}\"",
        CAS_SIZE_LIMIT to "\"$storageLimitGb\"",
        "InputDeviceInterfaceStyle" to if (hasPhysicalGamepad) "\"1\"" else "\"0\"",
    ) +
        (graphicsQuality?.settings?.mapValues { (_, value) -> "\"$value\"" } ?: emptyMap()) +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" } + ("RenderScale" to "\"${renderScalePercent / 100.0}\"")
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = configWtf.readLines()
    if (!original.containsAll(forcedLines)) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        configWtf.writeText((kept + forcedLines).joinToString("\n") + "\n")
    }
}

internal fun classicForeverConfigArgs() = "-config ClassicForever.wtf"
internal fun foreverPlusConfigArgs() = "-config ForeverPlus.wtf"
internal fun foreverEuConfigArgs() = "-config FConfig.wtf"

internal fun ensureClassicForeverConfig(
    root: File,
    screenSize: String,
    graphicsQuality: WowGraphicsQuality? = null,
    storageLimitGb: Int = 0,
    renderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    hasPhysicalGamepad: Boolean = false,
) {
    val classic = File(root, "$FLAVOR_DIR/WTF/ClassicForever.wtf")
    classic.parentFile?.mkdirs()
    require(!java.nio.file.Files.isSymbolicLink(classic.toPath())) {
        app.gamenative.utils.LocaleHelper.localize("Unsafe Classic Forever config path.", "La ruta de configuración de Classic Forever no es segura.")
    }
    if (!classic.exists()) {
        val defaults = CONFIG_DEFAULTS.filterKeys { it != "agentUID" }
        classic.writeText(defaults.entries.joinToString("\n") { (key, value) -> "SET $key $value" } + "\n")
    }
    val forced = mapOf(
        "gxApi" to "\"D3D11\"",
        "portal" to "\"auth.gpon.com.co\"",
        CAS_SIZE_LIMIT to "\"$storageLimitGb\"",
        "InputDeviceInterfaceStyle" to if (hasPhysicalGamepad) "\"1\"" else "\"0\"",
    ) +
        (graphicsQuality?.settings?.mapValues { (_, value) -> "\"$value\"" } ?: emptyMap()) +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" } + ("RenderScale" to "\"${renderScalePercent / 100.0}\"")
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = classic.readLines()
    if (!original.containsAll(forcedLines)) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        classic.writeText((kept + forcedLines).joinToString("\n") + "\n")
    }
}

internal fun ensureForeverPlusConfig(
    root: File,
    screenSize: String,
    graphicsQuality: WowGraphicsQuality? = null,
    storageLimitGb: Int = 0,
    renderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    hasPhysicalGamepad: Boolean = false,
) {
    val config = File(root, "$FLAVOR_DIR/WTF/ForeverPlus.wtf")
    config.parentFile?.mkdirs()
    if (!config.exists()) {
        config.writeText(CONFIG_DEFAULTS.entries.joinToString("\n") { (key, value) -> "SET $key $value" } + "\n")
    }
    val forced = mapOf(
        "gxApi" to "\"D3D11\"",
        "portal" to "\"play.wowforeverplus.net\"",
        CAS_SIZE_LIMIT to "\"$storageLimitGb\"",
        "InputDeviceInterfaceStyle" to if (hasPhysicalGamepad) "\"1\"" else "\"0\"",
    ) +
        (graphicsQuality?.settings?.mapValues { (_, value) -> "\"$value\"" } ?: emptyMap()) +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" } + ("RenderScale" to "\"${renderScalePercent / 100.0}\"")
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = config.readLines()
    val hasTextLocale = original.any { Regex("^\\s*SET\\s+textLocale(\\s|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    if (!original.containsAll(forcedLines) || !hasTextLocale) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        val updated = kept + forcedLines + if (hasTextLocale) emptyList() else listOf("SET textLocale \"enUS\"")
        config.writeText(updated.joinToString("\n") + "\n")
    }
}

internal fun ensureForeverEuConfig(
    root: File,
    screenSize: String,
    graphicsQuality: WowGraphicsQuality? = null,
    storageLimitGb: Int = 0,
    renderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    hasPhysicalGamepad: Boolean = false,
) {
    val config = File(root, "$FLAVOR_DIR/WTF/FConfig.wtf")
    config.parentFile?.mkdirs()
    if (!config.exists()) {
        config.writeText(CONFIG_DEFAULTS.entries.joinToString("\n") { (key, value) -> "SET $key $value" } + "\n")
    }
    val forced = mapOf(
        "gxApi" to "\"D3D11\"",
        "portal" to "\"logon.foreverwow.biz:1119\"",
        CAS_SIZE_LIMIT to "\"$storageLimitGb\"",
        "InputDeviceInterfaceStyle" to if (hasPhysicalGamepad) "\"1\"" else "\"0\"",
    ) +
        (graphicsQuality?.settings?.mapValues { (_, value) -> "\"$value\"" } ?: emptyMap()) +
        RESOLUTION_KEYS.associateWith { "\"$screenSize\"" } + ("RenderScale" to "\"${renderScalePercent / 100.0}\"")
    val forcedLines = forced.map { (key, value) -> "SET $key $value" }
    val original = config.readLines()
    val hasTextLocale = original.any { Regex("^\\s*SET\\s+textLocale(\\s|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    if (!original.containsAll(forcedLines) || !hasTextLocale) {
        val kept = original.filterNot { line -> forced.keys.any { line.startsWith("SET $it ", ignoreCase = true) } }
        val updated = kept + forcedLines + if (hasTextLocale) emptyList() else listOf("SET textLocale \"enUS\"")
        config.writeText(updated.joinToString("\n") + "\n")
    }
}

private val RESOLUTION_KEYS = listOf("gxFullscreenResolution", "gxWindowedResolution")

private const val CONFIG_WTF = "$FLAVOR_DIR/WTF/Config.wtf"

// The portal Config.wtf already points at, else the install's region from .build.info.
internal fun portalOf(root: File) =
    File(root, CONFIG_WTF).takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("SET portal ", ignoreCase = true) }
        ?.substringAfter(" ")?.substringAfter(" ")?.trim('"')?.takeIf { it.isNotBlank() }
        ?: WowClientDownloader.readBuildInfo(File(root, BUILD_INFO))?.get("Branch")?.takeIf { it.isNotBlank() }?.uppercase() ?: "US"

internal fun installBundledComponents(context: Context, gpu: WowGraphicsProfile, onStatus: (String) -> Unit) {
    installDriver(context, "Turnip-WoW-scheduler-test", "turnip-wow-scheduler-test.zip", onStatus)
    installDriver(context, "Turnip-V32-RP6sched", "turnip-V32-RP6sched.zip", onStatus)
    if (gpu.mali && gpu.driver != WowGraphicsProfile.SYSTEM_VULKAN_DRIVER) {
        installDriver(context, gpu.driver, WowGraphicsProfile.panvkVersion(gpu.driver).asset, onStatus)
    }

    val protonDir = File(ImageFs.getSharedProtonDir(context), PROTON_VERSION)
    if (!File(protonDir, "profile.json").exists() || !File(protonDir, "bin/wine").exists()) {
        onStatus(context.getString(R.string.cf_launcher_extract_proton))
        check(extractBundledWcp(context, PROTON_ASSET, protonDir)) { context.getString(R.string.cf_launcher_extract_components_failed) }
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
