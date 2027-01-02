package app.gamenative.ui.screen.xserver

import android.view.PixelCopy
import app.realmdeck.core.xserver.MobileHudDecodeFailure
import org.junit.Assert.*
import org.junit.Test

class VanillaTouchDiagnosticsTest {
    @Test fun reportsRelayLockAndSearchFailuresEvenWhenLastHudIsRetained() {
        val display = VanillaTouchDiagnostics.Display(2400, 1080, 2400, 1080, 2)
        val sample = VanillaTouchDiagnostics.Sample(null, 2146, 966, null, PixelCopy.SUCCESS,
            MobileHudDecodeFailure.none, relay = VanillaTouchDiagnostics.RelayStats(
                HudRelay.Box(10, 1022, 60, 1070), 2, 14L, null))
        fun snapshot(s: VanillaTouchDiagnostics.Sample) = VanillaTouchDiagnostics.snapshot(
            display, s, 0, 0L, MobileContext.classic, true)
        val fields = snapshot(sample)
        assertEquals("v2", fields["hudProtocol"])
        assertEquals("10,1022,60,1070", fields["relayRect"])
        assertEquals("10x8", fields["relayGrid"])
        assertEquals(5.0, fields["relayCellX"])
        assertEquals(6.0, fields["relayCellY"])
        assertEquals(2, fields["relaySearchAttempts"])
        assertEquals(14L, fields["relaySearchMs"])
        val lost = snapshot(sample.copy(failureReason = "decode_signature",
            relay = sample.relay!!.copy(rect = null, failure = "checksum")))
        assertEquals("v2", lost["hudProtocol"])
        assertEquals("checksum", lost["relayFailure"])
        assertEquals(false, lost["relayAcquiredBySearch"])
    }

    @Test fun distinguishesMissingStripFromAnUnreadableFrameWithD3() {
        val projection = checkNotNull(projectHudCapture(2146, 966, 2400, 1080))
        val pixels = IntArray(156 * 376) { 0x777777 }
        fun read() = decodeMobileHudPixels(pixels, 156, 376, true, 2146, 966, projection, allowCalibration = false)
        assertFalse(read().signatureFound)
        for (i in 0..7) pixels[3 * 156 + 90 + 4 * i] = if (0xD3 and (1 shl i) != 0) -1 else 0
        val result = read()
        assertTrue(result.signatureFound)
        assertEquals(MobileHudDecodeFailure.signature, result.failure)
        assertNull(result.decoded)
    }

    @Test fun prolongedLoginOrCharacterSelectionNeverArmsBasicControls() {
        val fallback = VanillaTouchDiagnostics.HudFallback()
        repeat(74) { assertNull(fallback.update(false)) }
        assertFalse(fallback.active)
    }

    @Test fun fallbackRequiresManualToggleAndYieldsToAnyValidFrame() {
        val fallback = VanillaTouchDiagnostics.HudFallback()
        assertNull(fallback.update(false))
        assertFalse(fallback.active)
        fallback.toggleManual()
        assertTrue(fallback.active)
        assertNull(fallback.update(false))
        assertEquals(VanillaTouchDiagnostics.Type.RECOVERED, fallback.update(true))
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
            projection, PixelCopy.SUCCESS, MobileHudDecodeFailure.missingControl, hudEvidence = "tested candidates")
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
        assertFalse(fields.containsKey("hudEvidence"))
        assertEquals("tested candidates", VanillaTouchDiagnostics.snapshot(display, sample, 9, 251L, hud, true,
            includeHudEvidence = true)["hudEvidence"])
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

    @Test fun repeatedManualTogglesOnlySendEvidenceOnceUntilRecovery() {
        val limiter = VanillaTouchDiagnostics.RateLimiter(true)
        val fallback = VanillaTouchDiagnostics.Type.FALLBACK
        assertTrue(limiter.allow(fallback, 0))
        assertFalse(limiter.allow(fallback, 30_000))
        assertTrue(limiter.allow(VanillaTouchDiagnostics.Type.HUD_ACQUIRED, 31_000))
        assertTrue(limiter.allow(fallback, 32_000))
    }

    @Test fun wideBandReportsExpectedSignatureValuesAndFindsAnUnprojectedGrid() {
        val primary = checkNotNull(projectHudCapture(2146, 966, 2400, 1080))
        val band = hudBandCandidates(primary, 2400, 1080, 2190, 0).first()
        val pixels = IntArray(BAND_WIDTH * BAND_HEIGHT) { 0x777777 }
        assertTrue(hudEvidence(pixels, BAND_WIDTH, BAND_HEIGHT, band).endsWith("contrast=0;"))
        val rows = listOf(
            "1100101110001", "0000000000001", "0101111111100", "1001001101111",
            "1111001000000", "0110101100100", "1110100010010", "1101100001010",
            "0110010001011", "1001111110100", "0100001100010", "0000000001111", "1111100000101",
        )
        for (y in 0 until 52) for (x in 0 until 52) {
            pixels[(y + 23) * BAND_WIDTH + x + 156] = if (rows[y / 4][x / 4] == '1') 0xffffff else 0
        }
        val result = decodeMobileHudPixels(pixels, BAND_WIDTH, BAND_HEIGHT, true, 2146, 966, band)
        assertEquals(4, result.decoded?.profile)
        assertTrue(result.grid!!.x in 156f..160f)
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
