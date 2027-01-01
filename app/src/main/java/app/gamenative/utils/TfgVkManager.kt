package app.gamenative.utils

import android.content.Context
import app.gamenative.ui.screen.wow.VANILLA_CONTAINER_ID
import app.gamenative.ui.screen.wow.WOW_CONTAINER_ID
import com.winlator.container.Container
import com.winlator.core.FileUtils
import com.winlator.core.envvars.EnvVars
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.File

/** Installs and enables the TFG Vulkan layer for the WoW Mali PanVK/System Vulkan and Adreno Turnip containers. */
object TfgVkManager {
    private const val TAG = "TfgVkManager"
    private const val LAYER_NAME = "VK_LAYER_TFG_framegen"
    private const val LIB_FILENAME = "libtfg.so"
    private const val MANIFEST_FILENAME = "VkLayer_TFG_framegen.json"
    private const val MANIFEST_ASSET = "tfg/$MANIFEST_FILENAME"
    private const val LAYER_RELATIVE_DIR = ".local/share/vulkan/explicit_layer.d"
    private const val LIB_RELATIVE_DIR = ".local/lib"

    @JvmStatic
    fun isTarget(container: Container): Boolean =
        (container.id == WOW_CONTAINER_ID || container.id == VANILLA_CONTAINER_ID) &&
            container.containerVariant.equals(Container.BIONIC, ignoreCase = true) &&
            (container.graphicsDriverVersion.contains("panvk", ignoreCase = true) ||
                container.graphicsDriverVersion.contains("turnip", ignoreCase = true) ||
                // Mali System Vulkan (e.g. Pixel 10a) stores driver "System" under the wrapper-gamenative driver
                (container.graphicsDriverVersion.equals("System", ignoreCase = true) &&
                    container.graphicsDriver.equals("wrapper-gamenative", ignoreCase = true)))

    internal fun pacingEnabled(container: Container): Boolean =
        container.id != VANILLA_CONTAINER_ID || container.getExtra("fpsLimiterEnabled") != "false"

    private fun runtimeDir(container: Container) = File(container.rootDir, ".config/tfg")

    private val currentTarget = MutableStateFlow<Int?>(null)
    val targetFps = currentTarget.asStateFlow()

    fun readControl(container: Container): Pair<Boolean, Int> = runCatching {
        val (enabled, target) = File(runtimeDir(container), "control").readText().trim().split(' ')
        require(enabled == "0" || enabled == "1")
        (enabled == "1") to target.toInt().also { require(it == 30 || it == 45 || it == 60) }
    }.getOrDefault(true to 45)

    fun writeControl(container: Container, enabled: Boolean, target: Int) {
        val dir = runtimeDir(container)
        dir.mkdirs()
        val tmp = File(dir, "control.tmp")
        tmp.writeText("${if (enabled) 1 else 0} $target\n")
        android.system.Os.rename(tmp.path, File(dir, "control").path)
        currentTarget.value = target
    }

    fun readStats(container: Container): Pair<Float, Float>? = runCatching {
        val file = File(runtimeDir(container), "stats")
        if (System.currentTimeMillis() - file.lastModified() > 3000L) return null
        val (real, total) = file.readText().trim().split(' ')
        real.toFloat() to total.toFloat()
    }.getOrNull()

    /** Installs the standard explicit-layer manifest and enables it for the game process. */
    @JvmStatic
    fun applyLaunchEnv(context: Context, container: Container, envVars: EnvVars): Boolean {
        if (!isTarget(container)) return false
        val existingLayers = envVars["VK_INSTANCE_LAYERS"]
            .split(":", ",")
            .filter { it.isNotBlank() && it != LAYER_NAME }

        // TFG paces original frames even when frame generation is off.
        if (!pacingEnabled(container)) {
            envVars.put("VK_INSTANCE_LAYERS", existingLayers.joinToString(":"))
            return false
        }

        return try {
            val root = container.rootDir
            val layerDir = File(root, LAYER_RELATIVE_DIR)
            val library = File(root, "$LIB_RELATIVE_DIR/$LIB_FILENAME")
            val manifest = File(layerDir, MANIFEST_FILENAME)
            val sourceLibrary = File(context.applicationInfo.nativeLibraryDir, LIB_FILENAME)
            if (!sourceLibrary.isFile) {
                Timber.tag(TAG).w("TFG native library not packaged: %s", sourceLibrary.absolutePath)
                return false
            }

            layerDir.mkdirs()
            sourceLibrary.copyTo(library, overwrite = true)
            context.assets.open(MANIFEST_ASSET).bufferedReader().use { reader ->
                FileUtils.writeString(manifest, reader.readText())
            }
            FileUtils.chmod(library, 0b111101101)
            FileUtils.chmod(manifest, 0b110100100)

            val dir = runtimeDir(container)
            dir.mkdirs()
            if (container.id == VANILLA_CONTAINER_ID) {
                writeControl(container, readControl(container).first, 60)
            }
            File(dir, "stats").delete()
            envVars.put("REALMDECK_TFG_DIR", dir.absolutePath)
            val currentPath = envVars["VK_LAYER_PATH"]
            envVars.put(
                "VK_LAYER_PATH",
                listOf(currentPath, layerDir.absolutePath).filter { it.isNotEmpty() }.joinToString(":"),
            )
            envVars.put("VK_INSTANCE_LAYERS", (existingLayers + LAYER_NAME).joinToString(":"))
            Timber.tag(TAG).i("Enabled %s for %s", LAYER_NAME, container.graphicsDriverVersion)
            true
        } catch (error: Exception) {
            Timber.tag(TAG).e(error, "Failed to install TFG Vulkan layer")
            false
        }
    }
}
