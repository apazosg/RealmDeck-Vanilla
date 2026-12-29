package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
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
        const val PANVK_BETA_DRIVER = "PanVK-Mali-beta17"
        const val PANVK_JIMVULKAN_DRIVER = "PanVK-Mali-JimVulkan-1.6.0"
        const val SYSTEM_VULKAN_DRIVER = "System"
        const val MALI_GRAPHICS_OPTIONS = "resourceType=ahb,bcnEmulationType=software,bcnEmulation=none,bcnEmulationCache=0"
        const val MALI_DXVK_OPTIONS = "async=0,asyncCache=0"
        const val MALI_COMPILER_OVERRIDE = "d3dcompiler_47=b"
        private const val ADRENO_DEFAULT = "Turnip-WoW-scheduler-test"
        private const val ADRENO_8XX = "Turnip-V32-RP6sched"

        val PANVK_VERSIONS = listOf(
            PanvkVersion(PANVK_DRIVER, "Zenith 26.3.1", "panvk-mali.zip", "26.3.0-devel", "2026-10-31"),
            PanvkVersion(PANVK_BETA_DRIVER, "Zenith beta.17", "panvk-mali-beta17.zip", "26.3.0-devel", "2026-10-07"),
            PanvkVersion(PANVK_JIMVULKAN_DRIVER, "JimVulkan 1.6.0 (r10)", "panvk-mali-jimvulkan-1.6.0.zip", "27.0.0-devel", "2026-11-04"),
        )

        val MALI_DRIVER_OPTIONS = PANVK_VERSIONS.sortedByDescending { it.releaseDate }.map { MaliDriverOption(it.driver, it.label, it) } +
            MaliDriverOption(SYSTEM_VULKAN_DRIVER, "System Vulkan", null)

        fun panvkVersion(driver: String): PanvkVersion {
            val currentDriver = if (driver == "PanVK-Mali-JimVulkan-1.5.0") PANVK_JIMVULKAN_DRIVER else driver
            return PANVK_VERSIONS.firstOrNull { it.driver == currentDriver } ?: PANVK_VERSIONS.first()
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
                return WowGraphicsProfile(PANVK_DRIVER, "", "1280x720", "Mali", "Mali / PanVK", mali = true)
            }
            return if (adreno8xx) {
                WowGraphicsProfile(ADRENO_8XX, "noconform,sysmem", "1280x720", "Adreno 8xx", "Snapdragon 8 Elite / Adreno 8xx")
            } else {
                WowGraphicsProfile(ADRENO_DEFAULT, "noconform", "1920x1080", "Adreno 740", "Snapdragon 8 Series / Adreno 740")
            }
        }

        fun isAdrenoRenderer(renderer: String): Boolean =
            renderer.contains("Adreno", ignoreCase = true)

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

internal data class MaliDriverOption(val driver: String, val label: String, val panvkVersion: PanvkVersion?)

internal data class PanvkVersion(val driver: String, val label: String, val asset: String, val mesaVersion: String, val releaseDate: String)
