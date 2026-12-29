package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WowGraphicsProfileTest {
    @Test
    fun maliDetectionIsCaseInsensitiveAndTakesPriorityOverAdrenoHardware() {
        val profile = WowGraphicsProfile.detect("mali-G610", adreno8xx = true)
        assertEquals(WowGraphicsProfile.PANVK_DRIVER, profile.driver)
        assertTrue(profile.mali)
        assertEquals("1280x720", profile.screenSize)
    }

    @Test
    fun adrenoProfilesRemainUnchanged() {
        val adreno = WowGraphicsProfile.detect("Adreno (TM) 740", adreno8xx = false)
        val elite = WowGraphicsProfile.detect("Adreno 830", adreno8xx = true)
        assertEquals("Turnip-WoW-scheduler-test", adreno.driver)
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
        assertEquals("Turnip-WoW-scheduler-test", WowGraphicsProfile.detect("", false).driver)
    }

    @Test
    fun adrenoRendererSelectsTurnipPathWhileMaliAndOtherRenderersDoNot() {
        assertTrue(WowGraphicsProfile.isAdrenoRenderer("Adreno (TM) 710"))
        assertTrue(WowGraphicsProfile.isAdrenoRenderer("adreno 830"))
        assertFalse(WowGraphicsProfile.isAdrenoRenderer("Mali-G710"))
        assertFalse(WowGraphicsProfile.isAdrenoRenderer("PowerVR DXT-48-1536"))
    }
}
