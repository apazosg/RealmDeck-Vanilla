package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import app.gamenative.BuildConfig
import com.winlator.core.GPUInformation

internal data class WowGraphicsProfile(
    val driver: String,
    val tuDebug: String,
    val screenSize: String,
    val label: String,
    val edition: String,
    val mali: Boolean = false,
) {
    companion object {
        const val PANVK_DRIVER = "PanVK-Mali-26.3.1"
        const val PANVK_ZENITH_2700_DRIVER = "PanVK-Mali-27.0.0"
        const val PANVK_BETA_DRIVER = "PanVK-Mali-beta17"
        const val PANVK_JIMVULKAN_DRIVER = "PanVK-Mali-JimVulkan-1.7.0"
        const val SYSTEM_VULKAN_DRIVER = "System"
        const val ADRENO_TEST_DRIVER = "Turnip-WoW-scheduler-test"
        const val ADRENO_8XX_DRIVER = "Turnip-V32-RP6sched"
        const val GPU_DRIVER_PREFERENCE = "gpu_driver"
        const val MALI_GRAPHICS_OPTIONS = "resourceType=ahb,bcnEmulationType=software,bcnEmulation=none,bcnEmulationCache=0"
        const val MALI_DXVK_OPTIONS = "async=0,asyncCache=0"
        const val MALI_COMPILER_OVERRIDE = "d3dcompiler_47=b"
        private const val ADRENO_DEFAULT = SYSTEM_VULKAN_DRIVER
        private const val ADRENO_8XX = ADRENO_8XX_DRIVER

        val PANVK_VERSIONS = listOf(
            PanvkVersion(PANVK_DRIVER, "Zenith 26.3.1", "panvk-mali.zip", "26.3.0-devel", "2026-10-31"),
            PanvkVersion(PANVK_ZENITH_2700_DRIVER, "Zenith 27.0.0", "panvk-mali-27.0.0.zip", "27.0.0-devel", "2026-12-26"),
            PanvkVersion(PANVK_BETA_DRIVER, "Zenith beta.17", "panvk-mali-beta17.zip", "26.3.0-devel", "2026-10-07"),
            PanvkVersion(PANVK_JIMVULKAN_DRIVER, "JimVulkan 1.7.0 (r11)", "panvk-mali-jimvulkan-1.7.0.zip", "27.0.0-devel", "2026-12-16"),
        )

        val MALI_DRIVER_OPTIONS = PANVK_VERSIONS.sortedByDescending { it.releaseDate }.map { GpuDriverOption(it.driver, it.label, it) } +
            GpuDriverOption(SYSTEM_VULKAN_DRIVER, "System Vulkan", null)
        val ADRENO_DRIVER_OPTIONS = listOf(
            GpuDriverOption(SYSTEM_VULKAN_DRIVER, "System Vulkan", null),
            GpuDriverOption(ADRENO_TEST_DRIVER, "Turnip · WoW scheduler (test)", null),
            GpuDriverOption(ADRENO_8XX_DRIVER, "Turnip · V32 RP6sched", null),
            GpuDriverOption("Turnip-v27.0.0", "Turnip v27.0.0 · Standard", null),
            GpuDriverOption("Turnip-v27.0.0-A8xx", "Turnip v27.0.0 · A8xx", null),
        )

        private fun currentDriverId(driver: String): String = when (driver) {
            "PanVK-Mali-JimVulkan-1.5.0", "PanVK-Mali-JimVulkan-1.6.0" -> PANVK_JIMVULKAN_DRIVER
            else -> driver
        }

        fun panvkVersion(driver: String): PanvkVersion {
            val currentDriver = currentDriverId(driver)
            return PANVK_VERSIONS.firstOrNull { it.driver == currentDriver } ?: PANVK_VERSIONS.first()
        }

        fun isAdreno(renderer: String): Boolean = renderer.contains("Adreno", ignoreCase = true)

        private val adrenoModelPattern = Regex("\\bAdreno(?:\\s*\\(TM\\))?\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
        private val incompatibleAdrenoModels = setOf(710, 720, 722, 732)

        private fun adrenoModel(renderer: String): Int? =
            adrenoModelPattern.find(renderer)?.groupValues?.get(1)?.toIntOrNull()

        fun hasAdrenoSchedulerWarning(renderer: String): Boolean = adrenoModel(renderer) in incompatibleAdrenoModels

        fun recommendedDriver(model: String, renderer: String): String {
            if (model.startsWith("Pixel", ignoreCase = true) || renderer.contains("PowerVR", ignoreCase = true)) return SYSTEM_VULKAN_DRIVER
            if (isAdreno(renderer)) {
                val number = adrenoModel(renderer)
                return when {
                    number != null && (number in incompatibleAdrenoModels || number in 850..899) -> SYSTEM_VULKAN_DRIVER
                    number != null && number in 800..899 -> ADRENO_8XX_DRIVER
                    else -> ADRENO_DEFAULT
                }
            }
            if (BuildConfig.VANILLA_CLIENT && model.equals("SM-G998B", ignoreCase = true)) return PANVK_JIMVULKAN_DRIVER
            return PANVK_ZENITH_2700_DRIVER
        }

        fun recommendedDriver(context: Context): String = recommendedDriver(Build.MODEL, GPUInformation.getRenderer(context))

        fun savedGpuDriver(context: Context, preferenceName: String = "vanilla"): String {
            val prefs = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
            val renderer = GPUInformation.getRenderer(context)
            val adreno = isAdreno(renderer)
            return resolveSavedDriver(
                prefs.getString(GPU_DRIVER_PREFERENCE, null),
                if (adreno) null else prefs.getString("panvk_driver", null),
                recommendedDriver(Build.MODEL, renderer),
                adreno,
            )
        }

        fun normalizedGpuDriverSelection(saved: String?, legacy: String?, adreno: Boolean): String? {
            val stored = saved ?: legacy?.takeUnless { adreno } ?: return null
            val normalized = if (adreno) stored else currentDriverId(stored)
            val options = if (adreno) ADRENO_DRIVER_OPTIONS else MALI_DRIVER_OPTIONS
            return options.firstOrNull { it.driver == normalized }?.driver
        }

        fun resolveSavedDriver(saved: String?, legacy: String?, recommended: String, adreno: Boolean): String {
            return normalizedGpuDriverSelection(saved, legacy, adreno) ?: recommended
        }

        fun saveGpuDriver(context: Context, driver: String?, preferenceName: String = "vanilla") {
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().apply {
                if (driver == null || driver == "auto") remove(GPU_DRIVER_PREFERENCE).remove("panvk_driver")
                else putString(GPU_DRIVER_PREFERENCE, driver).remove("panvk_driver")
            }.apply()
        }

        fun gpuDriverOptions(adreno: Boolean): List<GpuDriverOption> =
            (if (adreno) ADRENO_DRIVER_OPTIONS else MALI_DRIVER_OPTIONS).let { options ->
                listOf(GpuDriverOption("auto", "Automatic", null, automatic = true)) + options
            }

        fun savedMaliDriver(context: android.content.Context, preferenceName: String, defaultDriver: String): MaliDriverOption {
            val savedDriver = context.getSharedPreferences(preferenceName, android.content.Context.MODE_PRIVATE)
                .getString("panvk_driver", null)
            val selectedDriver = when {
                savedDriver == null -> defaultDriver
                savedDriver == SYSTEM_VULKAN_DRIVER -> SYSTEM_VULKAN_DRIVER
                else -> panvkVersion(savedDriver).driver
            }
            return MALI_DRIVER_OPTIONS.first { it.driver == selectedDriver }
        }

        fun detect(renderer: String, adreno8xx: Boolean): WowGraphicsProfile {
            if (renderer.contains("Mali", ignoreCase = true)) {
                return WowGraphicsProfile(PANVK_ZENITH_2700_DRIVER, "", "1280x720", "Mali", "Mali / PanVK", mali = true)
            }
            return if (adreno8xx) {
                WowGraphicsProfile(ADRENO_8XX, "noconform,sysmem", "1280x720", "Adreno 8xx", "Snapdragon 8 Elite / Adreno 8xx")
            } else {
                WowGraphicsProfile(ADRENO_DEFAULT, "noconform", "1920x1080", "Adreno 740", "Snapdragon 8 Series / Adreno 740")
            }
        }

        fun isAdrenoRenderer(renderer: String): Boolean =
            isAdreno(renderer)

        fun isAdrenoDevice(context: Context): Boolean =
            isAdrenoRenderer(GPUInformation.getRenderer(context))

        fun detect(context: Context): WowGraphicsProfile {
            val renderer = GPUInformation.getRenderer(context)
            val adreno8xx = GPUInformation.isAdreno8Elite(context) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    listOf("SM8735", "SM8750", "SM8845", "SM8850").any { Build.SOC_MODEL.contains(it, ignoreCase = true) }) ||
                Build.HARDWARE.contains("sun", ignoreCase = true)
            return detect(renderer, adreno8xx)
        }

        @JvmStatic
        fun maliLibraryPath(noOpenGLDirectory: String, runtimeLibraryPath: String): String =
            if (runtimeLibraryPath.isEmpty()) noOpenGLDirectory else "$noOpenGLDirectory:$runtimeLibraryPath"
    }
}

internal data class GpuDriverOption(val driver: String, val label: String, val panvkVersion: PanvkVersion?, val automatic: Boolean = false)

internal typealias MaliDriverOption = GpuDriverOption

internal data class PanvkVersion(val driver: String, val label: String, val asset: String, val mesaVersion: String, val releaseDate: String)
