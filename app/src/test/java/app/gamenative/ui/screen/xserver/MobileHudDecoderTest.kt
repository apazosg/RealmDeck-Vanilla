package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.MobileHudDecodeFailure
import app.realmdeck.core.xserver.MobileHudDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt

class MobileHudDecoderTest {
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

    private companion object {
        const val BLACK = 0
        const val WHITE = 0xFFFFFF
    }
}
