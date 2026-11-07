package app.gamenative.ui.screen.wow

internal data class WowGraphicsProfile(
    val driver: String,
    val tuDebug: String,
    val screenSize: String,
    val label: String,
    val edition: String,
    val mali: Boolean = false,
) {
    companion object {
        const val PANVK_DRIVER = "PanVK-Mali-beta17"
        const val MALI_GRAPHICS_OPTIONS = "resourceType=ahb,bcnEmulationType=software,bcnEmulation=none,bcnEmulationCache=0"
        const val MALI_DXVK_OPTIONS = "async=0,asyncCache=0"
        const val MALI_COMPILER_OVERRIDE = "d3dcompiler_47=b"
        private const val ADRENO_DEFAULT = "Turnip-WoW-scheduler-test"
        private const val ADRENO_8XX = "Turnip-V32-RP6sched"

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

        @JvmStatic
        fun maliLibraryPath(noOpenGLDirectory: String, runtimeLibraryPath: String): String =
            if (runtimeLibraryPath.isEmpty()) noOpenGLDirectory else "$noOpenGLDirectory:$runtimeLibraryPath"
    }
}
