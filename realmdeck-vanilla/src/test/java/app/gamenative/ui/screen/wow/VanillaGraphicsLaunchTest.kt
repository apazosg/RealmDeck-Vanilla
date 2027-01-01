package app.gamenative.ui.screen.wow

import app.gamenative.ui.screen.xserver.mergeXServerContainerEnvironment
import app.gamenative.utils.TfgVkManager
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = android.app.Application::class)
class VanillaGraphicsLaunchTest {
    private val wowTurnip = "Turnip-WoW-scheduler-test"
    private val v32 = "Turnip-V32-RP6sched"
    private val adreno = WowGraphicsProfile.detect("Adreno 710", false)
    private val mali = WowGraphicsProfile.detect("Mali-G720", false)

    @Test
    fun profileAppliesDriverAndPreservesFamily() {
        for ((driver, flags) in listOf("System" to "", wowTurnip to "noconform", v32 to "noconform,sysmem")) {
            val profile = profileWithDriver(adreno, true, driver)
            assertEquals(driver, profile.driver)
            assertEquals(flags, profile.tuDebug)
            assertFalse(profile.mali)
            assertEquals("Adreno / $driver", profile.edition)
        }
        for (option in WowGraphicsProfile.MALI_DRIVER_OPTIONS) {
            val profile = profileWithDriver(mali, false, option.driver)
            assertEquals(option.driver, profile.driver)
            assertEquals("", profile.tuDebug)
            assertTrue(profile.mali)
            assertEquals("Mali / ${option.driver}", profile.edition)
        }
    }

    @Test
    fun reusedContainerReplacesTurnipConfigAndFlagsWhenSwitchingThroughSystem() {
        val container = Container("test")
        for ((driver, flags) in listOf(wowTurnip to "noconform", "System" to "", v32 to "noconform,sysmem")) {
            container.loadData(configFor(profileWithDriver(adreno, true, driver)))
            assertEquals("Wrapper", container.graphicsDriver)
            assertEquals("vulkan", container.displayRenderer)
            assertEquals(driver, container.graphicsDriverVersion)
            assertEquals(
                "version=$driver,adrenotoolsTurnip=1,resourceType=buffer,bcnEmulation=auto,quality=high,presentMode=mailbox,gpuName=Device",
                container.graphicsDriverConfig,
            )
            val env = EnvVars(container.envVars)
            assertEquals(flags, env.get("TU_DEBUG"))
            if (driver == "System") assertFalse(env.has("TU_DEBUG"))
        }
    }

    @Test
    fun xServerAppliesGmemAfterMergingV32ContainerEnvironmentOnAdreno710() {
        val container = Container("test")
        container.loadData(configFor(profileWithDriver(adreno, true, v32)))
        assertEquals("noconform,sysmem", EnvVars(container.envVars).get("TU_DEBUG"))

        val envVars = EnvVars("TU_DEBUG=nolrz")
        mergeXServerContainerEnvironment(envVars, container, usrGlibc = false) { true }

        assertEquals("noconform,gmem", envVars.get("TU_DEBUG"))
    }

    @Test
    fun maliSystemKeepsMaliWrapperRendererAndGpuTranscoder() {
        val config = configFor(profileWithDriver(mali, false, "System"))
        assertEquals("wrapper-gamenative", config.getString("graphicsDriver"))
        assertEquals("gl", config.getString("displayRendererMode"))
        assertTrue(config.getString("graphicsDriverConfig").contains("transcoder=gpu"))
    }

    @Test
    fun persistedFpsLimitPreferenceIsAppliedToVanillaContainer() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = context.getSharedPreferences("vanilla", android.content.Context.MODE_PRIVATE)
        val container = Container(VANILLA_CONTAINER_ID).apply { loadData(configFor(mali)) }
        assertTrue(TfgVkManager.isTarget(container))

        assertTrue(prefs.getBoolean(VANILLA_FPS_LIMIT_ENABLED, true))
        prefs.edit().putBoolean(VANILLA_FPS_LIMIT_ENABLED, false).commit()
        applyVanillaFpsLimiter(container, prefs.getBoolean(VANILLA_FPS_LIMIT_ENABLED, true))
        assertEquals("false", container.getExtra("fpsLimiterEnabled"))
        assertEquals("60", container.getExtra("fpsLimiterTarget"))

        assertFalse(TfgVkManager.pacingEnabled(container))
        val env = EnvVars().apply { put("VK_INSTANCE_LAYERS", "VK_LAYER_TFG_framegen:other") }
        assertFalse(TfgVkManager.applyLaunchEnv(context, container, env))
        assertEquals("other", env["VK_INSTANCE_LAYERS"])

        prefs.edit().putBoolean(VANILLA_FPS_LIMIT_ENABLED, true).commit()
        applyVanillaFpsLimiter(container, prefs.getBoolean(VANILLA_FPS_LIMIT_ENABLED, true))
        assertTrue(TfgVkManager.pacingEnabled(container))
        assertEquals("true", container.getExtra("fpsLimiterEnabled"))
        assertEquals("60", container.getExtra("fpsLimiterTarget"))
    }

    private fun configFor(profile: WowGraphicsProfile) = vanillaContainerConfig(
        profile, File("/test/game"), File("/test/files"), File("/test/mesa"), File("/test/game/.dxvk-cache"),
    )
}
