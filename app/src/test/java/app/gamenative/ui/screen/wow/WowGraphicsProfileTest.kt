package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import android.content.Context
import app.gamenative.BuildConfig

@RunWith(RobolectricTestRunner::class)
class WowGraphicsProfileTest {
    @Test
    fun automaticSelectionIsDistinctFromExplicitRecommendedDriver() {
        for (adreno in listOf(false, true)) {
            val options = WowGraphicsProfile.gpuDriverOptions(adreno)
            val recommended = WowGraphicsProfile.recommendedDriver("Other", if (adreno) "Adreno 740" else "Mali-G610")
            val automatic = options.single { it.automatic }
            assertEquals(automatic, options.first())
            assertFalse(options.single { it.driver == recommended }.automatic)
            assertEquals(recommended, WowGraphicsProfile.normalizedGpuDriverSelection(recommended, null, adreno))
            assertEquals(null, WowGraphicsProfile.normalizedGpuDriverSelection(null, null, adreno))
        }
    }

    @Test
    fun maliDetectionIsCaseInsensitiveAndTakesPriorityOverAdrenoHardware() {
        val profile = WowGraphicsProfile.detect("mali-G610", adreno8xx = true)
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, profile.driver)
        assertTrue(profile.mali)
        assertEquals("1280x720", profile.screenSize)
    }

    @Test
    fun adrenoProfilesDefaultToSystemVulkan() {
        val adreno = WowGraphicsProfile.detect("Adreno (TM) 740", adreno8xx = false)
        val elite = WowGraphicsProfile.detect("Adreno 830", adreno8xx = true)
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, adreno.driver)
        assertEquals("1920x1080", adreno.screenSize)
        assertEquals("Turnip-V32-RP6sched", elite.driver)
        assertFalse(adreno.mali)
    }

    @Test
    fun maliLibraryPathKeepsActualRuntimeLibraryDirectoriesAfterNoOpenGLShim() {
        assertEquals(
            "/private/no-opengl:/imagefs/usr/lib:/system/lib64:/opt/proton/lib",
            WowGraphicsProfile.maliLibraryPath("/private/no-opengl", "/imagefs/usr/lib:/system/lib64:/opt/proton/lib"),
        )
        assertEquals("d3dcompiler_47=b", WowGraphicsProfile.MALI_COMPILER_OVERRIDE)
        assertTrue(WowGraphicsProfile.MALI_GRAPHICS_OPTIONS.contains("bcnEmulation=none"))
        assertTrue(WowGraphicsProfile.MALI_GRAPHICS_OPTIONS.contains("bcnEmulationType=software"))
        assertTrue(WowGraphicsProfile.MALI_GRAPHICS_OPTIONS.contains("bcnEmulationCache=0"))
        assertTrue(WowGraphicsProfile.MALI_DXVK_OPTIONS.contains("async=0"))
        assertTrue(WowGraphicsProfile.MALI_DXVK_OPTIONS.contains("asyncCache=0"))
    }

    @Test
    fun unknownRendererRetainsExistingAdrenoFallback() {
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, WowGraphicsProfile.detect("", false).driver)
    }

    @Test
    fun adrenoRendererSelectsTurnipPathWhileMaliAndOtherRenderersDoNot() {
        assertTrue(WowGraphicsProfile.isAdrenoRenderer("Adreno (TM) 710"))
        assertTrue(WowGraphicsProfile.isAdrenoRenderer("adreno 830"))
        assertFalse(WowGraphicsProfile.isAdrenoRenderer("Mali-G710"))
        assertFalse(WowGraphicsProfile.isAdrenoRenderer("PowerVR DXT-48-1536"))
    }

    @Test
    fun recommendsDriverByModelAndRenderer() {
        val recommend: (String, String) -> String = { model, renderer -> WowGraphicsProfile.recommendedDriver(model, renderer) }
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, recommend("Pixel 10a", "Adreno 740"))
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, recommend("Other", "PowerVR DXT"))
        listOf(710, 720, 722, 732, 850, 899).forEach { number ->
            assertEquals("Adreno $number", WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, recommend("Other", "Adreno $number"))
        }
        listOf(830, 840).forEach { number ->
            assertEquals("Adreno $number", WowGraphicsProfile.ADRENO_8XX_DRIVER, recommend("Other", "Adreno $number"))
        }
        listOf(740, 750).forEach { number ->
            assertEquals("Adreno $number", WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, recommend("Other", "Adreno $number"))
        }
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, recommend("Other", "Mali-G610"))
    }

    @Test
    fun recommendsJimVulkanOnlyForTheVanillaGalaxyS21UltraMaliModel() {
        val automatic = WowGraphicsProfile.recommendedDriver("sm-g998b", "Mali-G78")
        assertEquals(
            if (BuildConfig.VANILLA_CLIENT) WowGraphicsProfile.PANVK_JIMVULKAN_DRIVER else WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER,
            automatic,
        )
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, WowGraphicsProfile.recommendedDriver("SM-G998B", "PowerVR DXT"))
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, WowGraphicsProfile.recommendedDriver("SM-G998B", "Adreno 660"))
        assertEquals(WowGraphicsProfile.ADRENO_8XX_DRIVER, WowGraphicsProfile.recommendedDriver("SM-G998B", "Adreno 830"))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.recommendedDriver("SM-G998U", "Mali-G78"))
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, WowGraphicsProfile.recommendedDriver("Pixel 6", "Mali-G78"))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.resolveSavedDriver(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, null, automatic, false))
    }

    @Test
    fun maliOptionsContainOnlySystemAndTheTwoBundledDrivers() {
        assertEquals(
            listOf("System Vulkan", "Zenith 27.0.0", "JimVulkan 1.7.0 (r11)"),
            WowGraphicsProfile.MALI_DRIVER_OPTIONS.map { it.label },
        )
    }

    @Test
    fun bothZenithPreferenceKeysResolveRetiredVersionsTo2700() {
        val current = "PanVK-Mali-27.0.0"
        for (id in listOf("PanVK-Mali-26.3.1", "PanVK-Mali-beta17")) {
            assertEquals(current, WowGraphicsProfile.normalizedGpuDriverSelection(id, null, false))
            assertEquals(current, WowGraphicsProfile.normalizedGpuDriverSelection(null, id, false))
            assertEquals(current, WowGraphicsProfile.panvkVersion(id).driver)
        }
    }

    @Test
    fun bothJimVulkanPreferenceKeysResolveOldVersionsToR11() {
        val current = "PanVK-Mali-JimVulkan-1.7.0"
        for (id in listOf("PanVK-Mali-JimVulkan-1.5.0", "PanVK-Mali-JimVulkan-1.6.0")) {
            assertEquals(current, WowGraphicsProfile.normalizedGpuDriverSelection(id, null, false))
            assertEquals(current, WowGraphicsProfile.normalizedGpuDriverSelection(null, id, false))
            assertEquals(current, WowGraphicsProfile.panvkVersion(id).driver)
        }
    }

    @Test
    fun adrenoOffersOnlySystemV32AndAio() {
        assertEquals(
            listOf("System" to "System Vulkan", "Turnip-V32-RP6sched" to "Turnip · V32 RP6sched", "Turnip-v27.0.0-r2" to "Turnip v27.0.0"),
            WowGraphicsProfile.ADRENO_DRIVER_OPTIONS.map { it.driver to it.label },
        )
    }

    @Test
    fun retiredTurnipSelectionsMigrateToAioOnlyOnAdreno() {
        for (id in listOf("Turnip-v27.0.0", "Turnip-v27.0.0-A8xx", "Turnip-WoW-scheduler-test")) {
            assertEquals("Turnip-v27.0.0-r2", WowGraphicsProfile.normalizedGpuDriverSelection(id, null, true))
            assertEquals(null, WowGraphicsProfile.normalizedGpuDriverSelection(id, null, false))
        }
    }

    @Test
    fun savedDriverResolutionSupportsAutoLegacyAndInvalidValues() {
        assertEquals(WowGraphicsProfile.SYSTEM_VULKAN_DRIVER, WowGraphicsProfile.resolveSavedDriver(null, "System", WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, false))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.resolveSavedDriver(null, "unknown", WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, false))
        assertEquals(null, WowGraphicsProfile.normalizedGpuDriverSelection(null, "unknown", false))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.normalizedGpuDriverSelection(null, WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, false))
        assertEquals(WowGraphicsProfile.ADRENO_8XX_DRIVER, WowGraphicsProfile.resolveSavedDriver("auto", null, WowGraphicsProfile.ADRENO_8XX_DRIVER, true))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.resolveSavedDriver("bogus", null, WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, false))
        assertEquals(WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.resolveSavedDriver(null, WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER, true))
        assertEquals(null, WowGraphicsProfile.normalizedGpuDriverSelection(null, "System", true))
    }

    @Test
    fun selectingAutomaticClearsCurrentAndLegacyPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
        prefs.edit().putString("gpu_driver", "System").putString("panvk_driver", WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER).commit()
        WowGraphicsProfile.saveGpuDriver(context, null)
        assertFalse(prefs.contains("gpu_driver"))
        assertFalse(prefs.contains("panvk_driver"))
    }
}
