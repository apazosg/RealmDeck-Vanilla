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

internal const val WOW_CONTAINER_ID = "wow_forever"
private const val PROTON_VERSION = "proton-11.0-14.1-arm64ec"
private const val PROTON_VERSION_CODE = 18
private const val PROTON_ASSET = "DroidDeck-proton-11.0-14.1-arm64ec.wcp"
private const val DXVK_VERSION = "3.2-upstream-arm64-1011dd9"
internal const val DEFAULT_CAMERA_ZOOM = 0.5f
internal val CAMERA_ZOOM_RANGE = 0.25f..3.34f
internal const val DEFAULT_RENDER_SCALE_PERCENT = 100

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
        val options = if (gpu.driver == WowGraphicsProfile.SYSTEM_VULKAN_DRIVER &&
            Build.MANUFACTURER.equals("Google", ignoreCase = true) && Build.MODEL == "Pixel 10a"
        ) WowGraphicsProfile.MALI_GRAPHICS_OPTIONS
            .replace("bcnEmulation=none", "bcnEmulation=full")
            .replace("bcnEmulationCache=0", "bcnEmulationCache=1")
        else WowGraphicsProfile.MALI_GRAPHICS_OPTIONS
        "version=${gpu.driver},adrenotoolsTurnip=1,$options,quality=high"
    } else {
        "version=${gpu.driver},adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high"
    }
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
        put("dxwrapperConfig", if (gpu.mali) "version=$DXVK_VERSION-1,${WowGraphicsProfile.MALI_DXVK_OPTIONS}" else "version=$DXVK_VERSION-1")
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

private fun installBundledComponents(context: Context, gpu: WowGraphicsProfile, onStatus: (String) -> Unit) {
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
