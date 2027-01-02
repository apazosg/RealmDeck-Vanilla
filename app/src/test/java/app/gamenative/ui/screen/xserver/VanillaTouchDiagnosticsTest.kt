package app.gamenative.ui.screen.xserver

import android.view.PixelCopy
import app.realmdeck.core.xserver.MobileHudDecodeFailure
import org.junit.Assert.*
import org.junit.Test

class VanillaTouchDiagnosticsTest {
    @Test fun fallbackRequiresPersistentDecodeMissesAndYieldsToAnyValidFrame() {
        val fallback = VanillaTouchDiagnostics.HudFallback()
        assertNull(fallback.update(0, decoded = false, decodeExecuted = false))
        assertNull(fallback.update(12_000, false, true))
        assertNull(fallback.update(21_999, false, true))
        assertFalse(fallback.active)
        assertEquals(VanillaTouchDiagnostics.Type.FALLBACK, fallback.update(22_000, false, true))
        assertNull(fallback.update(22_300, false, false))
        assertTrue(fallback.active)
        assertEquals(VanillaTouchDiagnostics.Type.RECOVERED, fallback.update(22_600, true, true))
        assertNull(fallback.update(22_900, false, true))
        assertFalse(fallback.active)
    }

    @Test fun projectsFoldSurfaceForBothGuestSizes() {
        val wide = checkNotNull(projectHudCapture(2004, 1034, 2208, 1840))
        assertEquals(1.1018, wide.scaleX, 0.0001)
        assertEquals(350.37, wide.top, 0.01)
        assertEquals(2036, wide.left)
        assertEquals(329, wide.regionTop)
        assertEquals(2208, wide.right)
        val tall = checkNotNull(projectHudCapture(1578, 1314, 2208, 1840))
        assertEquals(1.3992, tall.scaleX, 0.0001)
    }

    @Test fun usesRendererViewportWhenAvailable() {
        val region = checkNotNull(projectHudCapture(2004, 1034, 2208, 1840,
            StickGeometry.Viewport(100f, 200f, 2004f, 1034f)))
        assertEquals(1.0, region.scaleX, 0.0)
        assertEquals(2104.0, region.edge, 0.0)
        assertEquals(181, region.regionTop)
        assertTrue(region.rendererViewport)
    }

    @Test fun snapshotsSamplingAndLastHudWithoutAnActiveStick() {
        val display = VanillaTouchDiagnostics.Display(2004, 1034, 2208, 1840, 2)
        val surface = VanillaTouchDiagnostics.SurfaceSize(2004, 1034, 2208, 1840)
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1840))
        val sample = VanillaTouchDiagnostics.Sample(surface, 2004, 1034,
            projection, PixelCopy.SUCCESS, MobileHudDecodeFailure.missingControl)
        val hud = MobileContext.classic.copy(profile = 4, panel = true, panelRight = 0.2f, stickX = 0.05f)
        val fields = VanillaTouchDiagnostics.snapshot(display, sample, 9, 251L, hud, true)
        assertEquals(mapOf(
            "windowW" to 2004, "windowH" to 1034, "deviceScreenW" to 2208, "deviceScreenH" to 1840, "orientation" to 2,
            "surfaceViewW" to 2004, "surfaceViewH" to 1034, "surfaceFrameW" to 2208, "surfaceFrameH" to 1840,
            "xServerW" to 2004, "xServerH" to 1034, "consecutiveMisses" to 9, "lastSampleAgeMs" to 251L,
            "pixelCopyResult" to PixelCopy.SUCCESS, "decodeFailure" to "missingControl",
            "pixelCopyMs" to 0L, "decodeMs" to 0L, "calibrateMs" to 0L, "sampleIntervalMs" to 0L,
            "pixelCopyExecuted" to false, "decodeExecuted" to false, "calibrationExecuted" to false,
            "scale" to projection.scaleX, "scaleY" to projection.scaleY, "viewportTop" to projection.top, "edge" to projection.edge,
            "viewportSource" to "centered_surface", "regionL" to 2036, "regionT" to 329,
            "regionR" to 2208, "regionB" to 743, "mobileTouchActive" to true,
            "enabled" to true, "profile" to 4, "editing" to false, "panel" to true, "panelRight" to 0.2f,
            "stickX" to 0.05f, "stickY" to hud.stickY, "stickSize" to hud.stickSize,
            "visibleRadius" to 0.05f * 2004f, "panelCovers" to true, "drawStick" to false,
        ), fields)
    }

    @Test fun rateLimitsPerTypeAndDisablesForever() {
        val lost = VanillaTouchDiagnostics.Type.HUD_LOST
        val acquired = VanillaTouchDiagnostics.Type.HUD_ACQUIRED
        val vanilla = VanillaTouchDiagnostics.RateLimiter(true)
        assertTrue(vanilla.allow(lost, 0))
        assertTrue(vanilla.allow(acquired, 1))
        assertFalse(vanilla.allow(lost, 9_999))
        assertTrue(vanilla.allow(lost, 10_000))
        val forever = VanillaTouchDiagnostics.RateLimiter(false)
        for (type in VanillaTouchDiagnostics.Type.entries) assertFalse(forever.allow(type, 10_000))
    }

    @Test fun acquireUsesThirtySecondQuotaWhileOtherEventsUseTenSeconds() {
        val limiter = VanillaTouchDiagnostics.RateLimiter(true)
        val acquired = VanillaTouchDiagnostics.Type.HUD_ACQUIRED
        val lost = VanillaTouchDiagnostics.Type.HUD_LOST
        assertTrue(limiter.allow(acquired, 0, "launch-a"))
        assertTrue(limiter.allow(lost, 1_000, "launch-a"))
        assertTrue(limiter.allow(acquired, 1_001, "launch-a"))
        assertFalse(limiter.allow(lost, 7_000, "launch-a"))
        assertFalse(limiter.allow(acquired, 7_001, "launch-a"))
        assertFalse(limiter.allow(acquired, 31_001, "launch-a"))
        assertTrue(limiter.allow(acquired, 31_002, "launch-a"))
        assertTrue(limiter.allow(acquired, 31_003, "launch-b"))
    }

    @Test fun hudGraceSurvivesTwoSlowMissesAndUsesTheLatestSuccessfulCapture() {
        assertTrue(vanillaHudExpired(null, 100L))
        assertFalse(vanillaHudExpired(100L, 350L))
        assertFalse(vanillaHudExpired(100L, 600L))
        assertFalse(vanillaHudExpired(100L, 650L))
        assertTrue(vanillaHudExpired(100L, 651L))
        assertFalse(vanillaHudExpired(640L, 651L))
    }
}
