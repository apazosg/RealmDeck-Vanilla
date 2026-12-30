package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import android.os.Environment
import android.view.WindowManager
import app.gamenative.R
import app.gamenative.utils.StorageUtils
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

object WoWLauncherState {
    var shouldAutoLaunch = false
}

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
        val hasForever get() = WowClientDownloader.TARGET_PRODUCT in products
        val isLegacyBeta get() = !hasForever && WowClientDownloader.LEGACY_PRODUCT in products
        val isWrongGame get() = buildInfoExists && products.isNotEmpty() && !hasForever && !isLegacyBeta
        val needsInstall get() = !isWrongGame && !(hasForever && dataExists)
        val isReady get() = exeExists && dataExists && hasForever && hasStorageAccess
    }

    fun status(context: Context, path: String): Status {
        val root = File(path)
        return Status(
            exeExists = File(root, "${WowClientDownloader.FLAVOR_DIR}/${WowClientDownloader.EXE_NAME}").exists(),
            dataExists = File(root, "Data").listFiles()?.isNotEmpty() == true,
            buildInfoExists = File(root, WowClientDownloader.BUILD_INFO).isFile,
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
        val usable = defaults.firstOrNull { WowClientDownloader.TARGET_PRODUCT in productsOf(it) }
            ?: defaults.firstOrNull { WowClientDownloader.LEGACY_PRODUCT in productsOf(it) }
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
            .firstOrNull { File(it, WowClientDownloader.BUILD_INFO).isFile }

    fun freeSpaceBytes(path: String): Long =
        generateSequence(File(path)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

    private fun productsOf(root: File) = WowClientDownloader.installedProducts(File(root, WowClientDownloader.BUILD_INFO))
}

/**
 * Reshapes the GPU's 16:9 render budget to the current window's aspect ratio so the game fills
 * non-16:9 screens (e.g. a foldable's near-square inner display) instead of being letterboxed.
 * The pixel budget stays the same as [baseSize], even when [minAspect] limits the fit.
 */
internal fun fitScreenSizeToWindow(context: Context, baseSize: String, minAspect: Float = 0f): String {
    val (windowWidth, windowHeight) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    }
    return fitScreenSize(baseSize, windowWidth, windowHeight, minAspect)
}

internal fun fitScreenSize(baseSize: String, windowWidth: Int, windowHeight: Int, minAspect: Float = 0f): String {
    if (windowWidth <= 0 || windowHeight <= 0) return baseSize
    val (baseWidth, baseHeight) = baseSize.split("x").map { it.toInt() }
    val windowAspect = maxOf(windowWidth, windowHeight).toFloat() / minOf(windowWidth, windowHeight)
    val aspect = maxOf(windowAspect, minAspect)
    val height = sqrt(baseWidth * baseHeight / aspect)
    val width = height * aspect
    val evenHeight = (height / 2).roundToInt() * 2
    val evenWidth = if (windowAspect < minAspect) {
        // Round up against the actual even height so rounding cannot undo the aspect floor.
        kotlin.math.ceil(evenHeight * minAspect / 2).toInt() * 2
    } else {
        (width / 2).roundToInt() * 2
    }
    return "${evenWidth}x$evenHeight"
}

internal fun classicForeverMayApply(inspectionStatus: String, sessionActive: Boolean, processAlive: Boolean) =
    sessionActive && processAlive && inspectionStatus == "VALIDATED"
internal fun classicForeverStartupBudgetExpired(startedAtNanos: Long, nowNanos: Long) =
    nowNanos - startedAtNanos >= CLASSIC_FOREVER_STARTUP_BUDGET_NANOS

internal const val CLASSIC_FOREVER_STARTUP_BUDGET_NANOS = 10 * 60_000_000_000L
