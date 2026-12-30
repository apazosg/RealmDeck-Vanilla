package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.MobileHudDecodeFailure
import app.realmdeck.core.xserver.MobileHudDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt

class MobileHudDecoderTest {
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
