package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.MobileHudDecodeFailure
import app.realmdeck.core.xserver.MobileHudDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class MobileHudDecoderTest {
    @Test fun vanillaLua503FirstFrameDecodesOnS21Surface() {
        // Actual TouchHUD.lua texture indices with a centered world pointer, panel 20% and AutoLoot.
        val oldSymbols = "5631427056314276221240522000045032711641257711137732403612673444032352647140630700200306104717563142705631427051"
        val symbols = "56314275632237620036056774445775170177144032352073014700040063555551643142705631"
        val palette = intArrayOf(0, 0xff0000, 0x00ff00, 0xffff00, 0x0000ff, 0xff00ff, 0x00ffff, 0xffffff)
        val pixels = IntArray(2400 * 1080) { 0xeeeeee }
        fun draw(data: String, columns: Int, cell: Int, left: Int, top: Int) {
            for (y in 0 until data.length / columns * cell) for (x in 0 until columns * cell) {
                pixels[(y + top) * 2400 + left + x] = palette[data[y / cell * columns + x / cell].digitToInt()]
            }
        }
        draw(oldSymbols, 16, 8, 2256, 1)
        assertNull(HudRelay.search(pixels, 2400, 1080).rect)
        draw(symbols, 10, 5, 10, 1030)
        val result = HudRelay.search(pixels, 2400, 1080)
        assertEquals(HudRelay.Box(10, 1030, 60, 1070), result.rect)
        assertEquals(1, result.sequence)
        val hud = checkNotNull(result.decoded)
        assertEquals(4, hud.profile)
        assertTrue(hud.autoLoot && hud.panel && hud.pointerWorld)
        assertEquals(1, hud.pointerSequence)
        assertEquals(128 / 255f, hud.pointerX, 0f)
        assertEquals(230 / 255f, hud.jumpX, 0f)
        assertEquals(18 / 255f, hud.stickX, 0f)
        assertEquals(51 / 255f, hud.panelRight, 0f)
    }

    @Test fun s21SurfacePixelHudSurvivesBothPixelCopyResizes() {
        // Rows sampled from the 2400x1080 beta.6 screenshot, least significant column first.
        val rows = intArrayOf(0x11d3, 0x800, 0x143a, 0x1eb5, 0x144f, 0x7da, 0x917,
            0x92f, 0x1add, 0xcda, 0x8c0, 0x1761, 0x1eb7)
        val cells = Array(13) { y -> BooleanArray(13) { x -> rows[y] and (1 shl x) != 0 } }
        val primary = checkNotNull(projectHudCapture(2146, 966, 2400, 1080))
        val band = hudBandCandidates(primary, 2400, 1080, 2190, 0).first()
        for ((crop, w, h) in listOf(Triple(primary, 156, 376), Triple(band, BAND_WIDTH, BAND_HEIGHT))) {
            val sx = w.toFloat() / (crop.right - crop.left)
            val sy = h.toFloat() / (crop.bottom - crop.regionTop)
            // 52x52 surface pixels, 16px from the right and 1px from the top.
            val pixels = filledFixture(cells, w, h, (2334 - crop.left) * sx, 3 * sy, 4 * sx, 4 * sy)
            val result = decodeMobileHudPixels(pixels, w, h, true, 2146, 966, crop, allowCalibration = false)
            assertEquals("width=$w failure=${result.failure}", 4, result.decoded?.profile)
            assertEquals(4 * sx, checkNotNull(result.grid).stepX, 0.001f)
            pixels.fill(0)
            assertNull(decodeMobileHudPixels(pixels, w, h, true, 2146, 966, crop).decoded)
        }
    }

    @Test fun vanillaSamplingSurvivesScaledBicubicBlurAndGlitchBands() {
        val cells = vanillaCells(profile = 4, withControls = true)
        val primary = checkNotNull(projectHudCapture(2146, 966, 2400, 1080))
        val candidates = hudBandCandidates(primary, 2400, 1080, 2190, 0)
        val band = candidates.single { it.edge == 2190.0 }
        assertTrue(candidates.any { it.edge == 2295.0 } && candidates.any { it.edge == 2400.0 })
        val grid = MobileHudGrid(2190 - 66 * 1.118f, 3 * 1.118f, 4f * 1.118f, 4f * 1.118f)
        assertTrue(grid.x + 13 * grid.stepX < primary.left)
        val sourceWidth = 1432
        val sourceHeight = 644
        val source = IntArray(sourceWidth * sourceHeight) { 0x777777 }
        val sourceGrid = MobileHudGrid(grid.x * sourceWidth / 2400f, grid.y * sourceHeight / 1080f,
            grid.stepX * sourceWidth / 2400f, grid.stepY * sourceHeight / 1080f)
        for (row in 0..12) for (col in 0..12) {
            val color = if (cells[row][col]) WHITE else BLACK
            val left = (sourceGrid.x + col * sourceGrid.stepX - sourceGrid.stepX / 2).toInt()
            val top = (sourceGrid.y + row * sourceGrid.stepY - sourceGrid.stepY / 2).toInt()
            for (y in top until (top + sourceGrid.stepY.toInt() + 1).coerceAtMost(sourceHeight))
                for (x in left until (left + sourceGrid.stepX.toInt() + 1).coerceAtMost(sourceWidth)) {
                    if (x in 0 until sourceWidth && y in 0 until sourceHeight) source[y * sourceWidth + x] = color
                }
        }
        val pixels = bicubicCrop(source, sourceWidth, sourceHeight, band)
        // Add deterministic isolated noise and horizontal/vertical renderer glitch bands.
        for (i in 0 until 900) {
            val x = (i * 7919) % BAND_WIDTH
            val y = (i * 1543) % BAND_HEIGHT
            pixels[y * BAND_WIDTH + x] = if (i % 2 == 0) WHITE else BLACK
        }
        for (x in 210..270) pixels[3 * BAND_WIDTH + x] = 0xff808080.toInt()
        for (y in 5..60) pixels[y * BAND_WIDTH + 230] = 0xff808080.toInt()
        val result = decodeMobileHudPixels(pixels, BAND_WIDTH, BAND_HEIGHT, true, 2146, 966, band)
        assertEquals(MobileHudDecodeFailure.none, result.failure)
        assertEquals(4, checkNotNull(result.decoded).profile)
        assertTrue(hudEvidence(pixels, BAND_WIDTH, BAND_HEIGHT, band).contains("contrast="))
        pixels.fill(0x777777)
        assertNull(decodeMobileHudPixels(pixels, BAND_WIDTH, BAND_HEIGHT, true, 2146, 966, band).decoded)
    }

    @Test fun readerCalibratesAnisotropicAndSubpixelCaptureGrids() {
        val cases = listOf(
            (1578 to 1314) to (2208 to 1840),
            (2004 to 1034) to (2092 to 1080),
            (1894 to 1576) to (2208 to 1840),
            (2208 to 994) to (2208 to 1840),
            (348 to 290) to (2208 to 1840),
        )
        for ((screen, surface) in cases) {
            val projection = checkNotNull(projectHudCapture(screen.first, screen.second, surface.first, surface.second))
            val squeeze = when (screen) {
                1578 to 1314 -> 0.900685f
                348 to 290 -> 0.9f
                else -> 1f
            }
            val pixels = projectedFixture(projection, squeeze)
            val result = decodeMobileHudPixels(pixels, 156, 376, true, screen.first, screen.second, projection)
            assertEquals("screen $screen surface $surface", MobileHudDecodeFailure.none, result.failure)
            assertEquals("screen $screen surface $surface", 4, checkNotNull(result.decoded).profile)
            val grid = checkNotNull(result.grid)
            if (screen == (1578 to 1314)) {
                assertEquals(3.603f, grid.stepX, 0.015f)
                assertEquals(4f, grid.stepY, 0.01f)
            }
            if (screen == (348 to 290)) {
                assertEquals(surface.second, projection.bottom - projection.regionTop)
                assertEquals(5.186f, grid.stepY, 0.01f)
            }
            if (screen == (1894 to 1576)) assertEquals(4.007f, grid.stepX, 0.015f)
        }
    }

    @Test fun decodesScaledPixelCopyRegionsForReportedDisplaySizes() {
        val sw = 2146
        val sh = 966
        val defaultRows = listOf(
            "1100101110001", "0000000000001", "0101111111100", "1001001101111",
            "1111001000000", "0110101100100", "1110100010010", "1101100001010",
            "0110010001011", "1001111110100", "0100001100010", "0000000001111",
            "1111100000101",
        )
        val sizes = listOf(2400 to 1080, 2712 to 1220, 1432 to 644)
        for ((w, h) in sizes) for (ratio in if (w == 2400) listOf(1.0, 1 / .64) else listOf(1.0)) {
            val transform = com.winlator.renderer.ViewTransformation().apply { update(w, h, sw, sh) }
            val projection = checkNotNull(projectHudCapture(sw, sh, w, h))
            if (w == 2400) {
                assertEquals(1.1180124223602483, projection.scaleY, 1e-9)
                assertEquals(listOf(2226, 0, 2400, 420), listOf(projection.left, projection.regionTop,
                    projection.right, projection.bottom))
            }
            val surface = IntArray(w * h) { 0x777777 }
            val scaleX = transform.sceneScaleX * w.toDouble() / sw
            val scaleY = transform.sceneScaleY * h.toDouble() / sh
            for (y in 0 until h) for (x in 0 until w) {
                val guestX = kotlin.math.floor((x + .5 - transform.viewOffsetX) / scaleX).toInt()
                val guestY = kotlin.math.floor((y + .5 - transform.viewOffsetY) / scaleY).toInt()
                val localX = (guestX + .5 - sw) / ratio + 68
                val localY = (guestY + .5) / ratio - 1
                val col = kotlin.math.floor(localX / 4).toInt()
                val row = kotlin.math.floor(localY / 4).toInt()
                if (col in 0..12 && row in 0..12) surface[y * w + x] =
                    if (defaultRows[row][col] == '1') WHITE else BLACK
                if (localX >= 0 && localX < 24 && localY >= 54 && localY < 60) {
                    val marker = intArrayOf(0xFF00FF, 0x00FFFF, 0xFFFF00, 0xFF00FF)
                    surface[y * w + x] = marker[(localX / 6).toInt()]
                }
            }
            val pixels = IntArray(156 * 376) { i ->
                val x = projection.left + (i % 156 + .5) * (projection.right - projection.left) / 156
                val y = projection.regionTop + (i / 156 + .5) * (projection.bottom - projection.regionTop) / 376
                surface[y.toInt().coerceIn(0, h - 1) * w + x.toInt().coerceIn(0, w - 1)]
            }
            val result = decodeMobileHudPixels(pixels, 156, 376, true, sw, sh, projection)
            assertEquals("$w x $h", MobileHudDecodeFailure.none, result.failure)
            assertTrue(checkNotNull(result.decoded).enabled)
            assertEquals(false, result.decoded.typing)
            if (w == 2400) {
                val projected = decodeMobileHudPixels(pixels, 156, 376, true, sw, sh, projection, allowCalibration = false)
                assertEquals(ratio == 1.0, projected.decoded != null)
                assertEquals(4 * ratio, checkNotNull(result.grid).stepX.toDouble(), .1)
                // Cover the 13 data rows but leave the independent world marker visible.
                pixels.fill(0x777777, 0, (54 * ratio).roundToInt() * 156)
                assertTrue(hasVanillaWorldMarker(pixels, 156))
                val masked = decodeMobileHudPixels(pixels, 156, 376, true, sw, sh, projection)
                assertEquals(MobileHudDecodeFailure.signature, masked.failure)
                assertNull(masked.decoded)
            }
        }
    }

    @Test fun squareFallbackFindsOffsetsOutsideLocalSearchAndRejectsStaleFrameCache() {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        val cells = vanillaCells(profile = 4, withControls = true)
        val pixels = filledFixture(cells, 156, 376, 35.25f, 48.5f, 5.5f, 5.5f)
        val found = decodeMobileHudPixels(pixels, 156, 376, false, 2004, 1034, projection)
        assertEquals(MobileHudDecodeFailure.none, found.failure)
        assertEquals(4, checkNotNull(found.decoded).profile)
        assertEquals(5.5f, checkNotNull(found.grid).stepX, 0f)
        val staleFrame = decodeMobileHudPixels(IntArray(156 * 376), 156, 376, false, 2004, 1034, projection, found.grid)
        assertNull(staleFrame.decoded)
    }

    @Test fun calibrationContinuesPastBetterScoringBandWithoutControls() {
        assertCalibrationSkipsInvalidCandidate(23.65f, 190.7f)
    }

    @Test fun calibrationTriesOtherHorizontalOriginsInTheSameBand() {
        // Both marker bands start on row 34, but at different horizontal origins.
        assertCalibrationSkipsInvalidCandidate(99.65f, 35.7f)
    }

    @Test fun calibrationTriesDifferentPitchesAtTheSameMarkerEdge() {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        val cells = vanillaCells(profile = 4, withControls = true)
        cells[0][8] = true
        cells[0][12] = true
        // These pixels also form the fixed profile bit and header parity at half pitch Y.
        cells[2][6] = true
        cells[2][12] = true
        val pixels = filledFixture(cells, 156, 376, 24f, 36f, 4f, 4f)
        fun atPitch(y: Int, pitchY: Int) = MobileHudDecoder.decodeDetailed { col, row ->
            pixels[(y + row * pitchY) * 156 + 24 + col * 4]
        }
        assertEquals(MobileHudDecodeFailure.missingControl, atPitch(35, 2).failure)
        val expected = checkNotNull(atPitch(36, 4).decoded)
        val start = System.nanoTime()
        val result = decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(expected, result.decoded)
        assertEquals(4f, checkNotNull(result.grid).stepY, 0.1f)
        assertTrue("calibration took ${elapsedMs}ms", elapsedMs < 200)
    }

    @Test fun calibrationTriesSubpixelOriginsAtTheSameMarkerEdgeAndPitch() {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        val cells = vanillaCells(profile = 4, withControls = true)
        cells[0][8] = true
        cells[0][12] = true
        cells[2][0] = true
        cells[2][12] = true
        val pixels = filledFixture(cells, 156, 376, 24f, 36f, 4f, 4f)
        // The marker is unchanged, but only the right edge of three later cells is legible.
        for ((col, row) in listOf(0 to 2, 12 to 2, 11 to 6)) {
            for (dy in -2..1) for (dx in -2..0) {
                pixels[(36 + row * 4 + dy) * 156 + 24 + col * 4 + dx] = 0xff808080.toInt()
            }
        }
        fun atOrigin(x: Float) = MobileHudDecoder.decodeDetailed { col, row ->
            pixels[(36 + row * 4) * 156 + (x + col * 4).roundToInt()]
        }
        assertEquals(MobileHudDecodeFailure.signature, atOrigin(24f).failure)
        val expected = checkNotNull(atOrigin(24.5f).decoded)
        assertNull(decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection,
            allowCalibration = false).decoded)
        val start = System.nanoTime()
        val result = decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(expected, result.decoded)
        assertTrue("calibration took ${elapsedMs}ms", elapsedMs < 200)
    }

    private fun assertCalibrationSkipsInvalidCandidate(validX: Float, validY: Float) {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        fun markedCells(withControls: Boolean) = vanillaCells(profile = 4, withControls = withControls).also { cells ->
            cells[0][8] = true
            cells[0][12] = true
        }
        val invalid = filledFixture(markedCells(false), 156, 376, 24f, 36f, 4f, 4f)
        assertEquals(MobileHudDecodeFailure.missingControl,
            decodeMobileHudPixels(invalid, 156, 376, true, 2004, 1034, projection).failure)

        val cells = markedCells(true)
        setControl(cells, 7, 27, 202, 68)
        val valid = filledFixture(cells, 156, 376, validX, validY, 3.16f, 3.54f)
        // A stray bright pixel at the corner of a dark cell lowers the valid band's raster score.
        valid[(validY.toInt() + 6) * 156 + validX.toInt() + 37] = WHITE
        val expected = checkNotNull(decodeMobileHudPixels(valid, 156, 376, true, 2004, 1034, projection).decoded)
        val combined = IntArray(valid.size) { i -> if (invalid[i] != BLACK) invalid[i] else valid[i] }
        val started = System.nanoTime()
        val result = decodeMobileHudPixels(combined, 156, 376, true, 2004, 1034, projection)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(MobileHudDecodeFailure.none, result.failure)
        assertEquals(expected, result.decoded)
        assertEquals(27f / 255, checkNotNull(result.decoded).stickX, 0f)
        val grid = checkNotNull(result.grid)
        assertEquals(validX, grid.x, 1f)
        assertEquals(validY, grid.y, 1f)
        assertTrue("calibration took ${elapsedMs}ms", elapsedMs < 200)
    }

    @Test fun genericFallbackFindsIndependentPitchesAndLivePanelFlags() {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        for ((index, grid) in listOf(
            MobileHudGrid(23.35f, 38f, 3.59f, 3.59f),
            MobileHudGrid(23.65f, 37.7f, 3.16f, 3.54f),
            MobileHudGrid(23.4f, 37.95f, 4f, 4f),
            MobileHudGrid(105.75f, 1.8f, 4.007f, 4.007f),
            MobileHudGrid(130.8f, 307.75f, 2f, 6.5f),
            MobileHudGrid(3.15f, 354.8f, 6.5f, 2f),
        ).withIndex()) {
            val (x, y, pitchX, pitchY) = grid
            val cells = vanillaCells(profile = 4, withControls = true)
            setControl(cells, 5, 91, 173, 54)
            setControl(cells, 7, 27, 202, 68)
            setControl(cells, 9, 143, 82, 36)
            for (col in 0..12) cells[0][col] = col in listOf(0, 1, 4, 6, 7, 8, 12)
            val panelsOpen = index % 2 == 1
            cells[0][9] = panelsOpen
            cells[0][10] = panelsOpen
            cells[4][12] = (0..63).count { cells[it / 13][it % 13] } % 2 == 1
            val pixels = filledFixture(cells, 156, 376, x, y, pitchX, pitchY)
            val started = System.nanoTime()
            val result = decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertEquals("pitch $pitchX x $pitchY", MobileHudDecodeFailure.none, result.failure)
            val hud = checkNotNull(result.decoded)
            assertEquals(4, hud.profile)
            assertEquals(panelsOpen, hud.panel)
            assertEquals(panelsOpen, hud.bags)
            assertEquals(27f / 255, hud.stickX, 0f)
            assertEquals(202f / 255, hud.stickY, 0f)
            assertEquals(68f / 255, hud.stickSize, 0f)
            assertEquals(91f / 255, hud.jumpX, 0f)
            assertEquals(173f / 255, hud.jumpY, 0f)
            assertEquals(54f / 255, hud.jumpSize, 0f)
            val settings = checkNotNull(hud.settingsBounds)
            assertEquals(143f / 255, (settings.left + settings.right) / 2, 0.001f)
            assertEquals(82f / 255, (settings.top + settings.bottom) / 2, 0.001f)
            assertTrue("calibration took ${elapsedMs}ms", elapsedMs < 200)
            val cached = decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection, result.grid)
            assertEquals(hud, cached.decoded)
            val stale = decodeMobileHudPixels(IntArray(156 * 376), 156, 376, true, 2004, 1034, projection, result.grid)
            assertNull(stale.decoded)
            if (index == 0) {
                cells[4][12] = !cells[4][12]
                val badParity = filledFixture(cells, 156, 376, x, y, pitchX, pitchY)
                assertNull(decodeMobileHudPixels(badParity, 156, 376, true, 2004, 1034, projection).decoded)
            }
        }
    }

    @Test fun rejectsMarkerWhoseLastRoundedSampleFallsOutsideTheBuffer() {
        val projection = checkNotNull(projectHudCapture(2004, 1034, 2208, 1138))
        val cells = vanillaCells(profile = 4, withControls = false)
        for (col in 0..12) cells[0][col] = (0x11D3 and (1 shl col)) != 0
        val pixels = filledFixture(cells, 156, 376, 129f, 375.6f, 2.2f, 2f)
        assertNull(decodeMobileHudPixels(pixels, 156, 376, true, 2004, 1034, projection).decoded)
    }

    @Test fun decodesShiftedGridsAtReaderSearchScales() {
        val cells = vanillaCells(profile = 4, withControls = true)
        for (step in listOf(2f, 3.5f, 4f, 5.5f, 6f)) {
            val image = Array(376) { IntArray(156) }
            val left = 9
            val top = 13
            for (y in 0 until 13) for (x in 0 until 13) {
                image[(top + y * step).roundToInt()][(left + x * step).roundToInt()] = if (cells[y][x]) WHITE else BLACK
            }
            val pixel = { x: Int, y: Int -> image[(top + y * step).roundToInt()][(left + x * step).roundToInt()] }
            val result = MobileHudDecoder.decodeDetailed(pixel)
            assertEquals("step $step", MobileHudDecodeFailure.none, result.failure)
            val hud = checkNotNull(result.decoded)
            assertEquals(4, hud.profile)
            assertEquals(128f / 255, hud.stickX, 0f)
            assertEquals(64f / 255, hud.stickY, 0f)
            assertEquals(32f / 255, hud.stickSize, 0f)
            assertEquals(hud, MobileHudDecoder.decode(pixel))
        }
    }

    @Test fun reportsSignatureProfileAndMissingControlRejections() {
        assertEquals(MobileHudDecodeFailure.signature, MobileHudDecoder.decodeDetailed { _, _ -> BLACK }.failure)
        val wrongProfile = vanillaCells(profile = 3, withControls = true)
        assertEquals(MobileHudDecodeFailure.profile, MobileHudDecoder.decodeDetailed { x, y -> if (wrongProfile[y][x]) WHITE else BLACK }.failure)
        val noControls = vanillaCells(profile = 4, withControls = false)
        assertEquals(MobileHudDecodeFailure.missingControl, MobileHudDecoder.decodeDetailed { x, y -> if (noControls[y][x]) WHITE else BLACK }.failure)
        assertNull(MobileHudDecoder.decode { _, _ -> BLACK })
    }

    private fun vanillaCells(profile: Int, withControls: Boolean): Array<BooleanArray> {
        val cells = Array(13) { BooleanArray(13) }
        var bits = 0L
        bits = bits or 0xD3L
        bits = bits or (profile.toLong() shl 56)
        for (i in 0..63) if (bits and (1L shl i) != 0L) cells[i / 13][i % 13] = true
        cells[64 / 13][64 % 13] = bits.countOneBits() % 2 == 1
        if (withControls) for (row in listOf(5, 7, 9)) {
            for (bit in listOf(7, 14, 21, 24)) cells[row + bit / 13][bit % 13] = true
        }
        return cells
    }

    private fun setControl(cells: Array<BooleanArray>, row: Int, x: Int, y: Int, size: Int) {
        var value = x or (y shl 8) or (size shl 16) or (1 shl 24)
        if (value.countOneBits() % 2 != 0) value = value or (1 shl 25)
        for (bit in 0..25) cells[row + bit / 13][bit % 13] = value and (1 shl bit) != 0
    }

    private fun projectedFixture(projection: HudCaptureRegion, squeeze: Float): IntArray {
        val sx = projection.scaleX * squeeze
        val sy = projection.scaleY
        val centerX = (projection.edge - 66 * sx - projection.left) * 156 / (projection.right - projection.left)
        val centerY = (projection.top + sy - projection.regionTop) * 376 / (projection.bottom - projection.regionTop)
        val stepX = 4 * sx * 156 / (projection.right - projection.left)
        val stepY = 4 * sy * 376 / (projection.bottom - projection.regionTop)
        return filledFixture(vanillaCells(4, true), 156, 376,
            centerX.toFloat() + 0.7f, centerY.toFloat() - 0.35f, stepX.toFloat(), stepY.toFloat())
    }

    private fun bicubicCrop(source: IntArray, sourceWidth: Int, sourceHeight: Int, band: HudCaptureRegion): IntArray {
        fun weight(distance: Double): Double {
            val x = kotlin.math.abs(distance)
            return when {
                x < 1.0 -> 1.5 * x * x * x - 2.5 * x * x + 1.0
                x < 2.0 -> -0.5 * x * x * x + 2.5 * x * x - 4.0 * x + 2.0
                else -> 0.0
            }
        }
        fun channel(x: Double, y: Double, shift: Int): Int {
            val baseX = kotlin.math.floor(x).toInt()
            val baseY = kotlin.math.floor(y).toInt()
            var value = 0.0
            var total = 0.0
            for (dy in -1..2) for (dx in -1..2) {
                val sx = (baseX + dx).coerceIn(0, sourceWidth - 1)
                val sy = (baseY + dy).coerceIn(0, sourceHeight - 1)
                val w = weight(x - (baseX + dx)) * weight(y - (baseY + dy))
                value += (source[sy * sourceWidth + sx] shr shift and 255) * w
                total += w
            }
            return (value / total).toInt().coerceIn(0, 255)
        }
        return IntArray(BAND_WIDTH * BAND_HEIGHT) { index ->
            val x = band.left + (index % BAND_WIDTH + 0.5) * (band.right - band.left) / BAND_WIDTH
            val y = (index / BAND_WIDTH + 0.5) * band.bottom / BAND_HEIGHT
            val sx = x * sourceWidth / 2400.0 - 0.5
            val sy = y * sourceHeight / 1080.0 - 0.5
            (channel(sx, sy, 16) shl 16) or (channel(sx, sy, 8) shl 8) or channel(sx, sy, 0)
        }
    }

    private fun filledFixture(cells: Array<BooleanArray>, width: Int, height: Int,
        centerX: Float, centerY: Float, stepX: Float, stepY: Float): IntArray {
        val pixels = IntArray(width * height)
        for (row in 0 until 13) for (col in 0 until 13) {
            val left = centerX + (col - .5f) * stepX
            val right = centerX + (col + .5f) * stepX
            val top = centerY + (row - .5f) * stepY
            val bottom = centerY + (row + .5f) * stepY
            for (y in top.toInt().coerceAtLeast(0) until bottom.toInt().plus(1).coerceAtMost(height))
                for (x in left.toInt().coerceAtLeast(0) until right.toInt().plus(1).coerceAtMost(width)) {
                if (x + .5f >= left && x + .5f < right && y + .5f >= top && y + .5f < bottom) {
                    pixels[y * width + x] = if (cells[row][col]) WHITE else BLACK
                }
            }
        }
        return pixels
    }

    private companion object {
        const val BLACK = 0
        const val WHITE = 0xFFFFFF
    }
}
