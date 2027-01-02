package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HudRelayTest {
    @Test fun findsFractionalAntialiasedRelayWithNoiseNearBottomLeft() {
        val w = 260; val h = 210
        val image = render(w, h, 7.5, 147.5, 5.25, 5.25, antialias = true)
        image[150 * w + 20] = 0xff123456.toInt()
        image[160 * w + 44] = 0xffffffff.toInt()
        val result = HudRelay.search(image, w, h)
        assertNotNull(result.decoded)
        assertEquals(37, result.sequence)
        assertEquals(4, result.decoded?.profile)
        assertNotNull(result.rect)
    }

    @Test fun lockedReadsExactFiftyByFortyGrid() {
        val result = HudRelay.locked(render(50, 40, 0.0, 0.0, 5.0, 5.0), 50, 40)
        assertNotNull(result.decoded)
        assertEquals(37, result.sequence)
    }

    @Test fun rejectsChecksumAndMagicCorruption() {
        val checksum = render(50, 40, 0.0, 0.0, 5.0, 5.0)
        for (y in 10 until 15) for (x in 10 until 15) checksum[y * 50 + x] = 0xff000000.toInt()
        assertEquals("checksum mismatch", HudRelay.locked(checksum, 50, 40).failure)
        val magic = render(50, 40, 0.0, 0.0, 5.0, 5.0)
        for (y in 5 until 10) for (x in 0 until 5) magic[y * 50 + x] = 0xff000000.toInt()
        assertEquals("header mismatch", HudRelay.locked(magic, 50, 40).failure)
    }

    @Test fun searchSupportsIndependentFractionalCellScales() {
        val image = render(220, 180, 13.5, 65.5, 6.25, 8.5)
        val result = HudRelay.search(image, 220, 180)
        assertNotNull(result.decoded)
        assertEquals(37, result.sequence)
        assertNotNull(result.rect)
    }

    @Test fun skipsCorruptCandidateOnMagentaBackground() {
        val image = render(220, 180, 12.0, 10.0, 5.0, 5.0, length = 13)
        val valid = render(220, 180, 90.0, 100.0, 4.0, 4.0)
        for (i in image.indices) if (image[i] == 0xff777777.toInt()) {
            image[i] = if (valid[i] == 0xff777777.toInt()) 0xffff00ff.toInt() else valid[i]
        }
        val result = HudRelay.search(image, 220, 180)
        assertEquals(HudRelay.Box(90, 100, 130, 132), result.rect)
        assertEquals(37, result.decoded?.pointerSequence)
    }

    @Test fun rejectsIncorrectGeometryLength() {
        val result = HudRelay.locked(render(50, 40, 0.0, 0.0, 5.0, 5.0, length = 13), 50, 40)
        assertNull(result.decoded)
        assertEquals("length mismatch", result.failure)
    }

    private fun render(w: Int, h: Int, left: Double, top: Double, sx: Double, sy: Double, antialias: Boolean = false, length: Int = 14): IntArray {
        val pixels = IntArray(w * h) { 0xff777777.toInt() }
        val bytes = ByteArray(21)
        bytes[0] = 0xD2.toByte(); bytes[1] = length.toByte(); bytes[2] = 37
        for (i in 3..18) bytes[i] = (i * 11).toByte()
        bytes[8] = 120; bytes[11] = 90; bytes[14] = 80; bytes[17] = 30
        var a = 0; var b = 0
        for (i in 0 until 19) { a = (a + (bytes[i].toInt() and 255)) % 255; b = (b + a) % 255 }
        bytes[19] = a.toByte(); bytes[20] = b.toByte()
        val cells = IntArray(80)
        val upper = intArrayOf(5, 6, 3, 1, 4, 2, 7, 5, 6, 3)
        val lower = intArrayOf(3, 1, 4, 2, 7, 0, 5, 6, 3, 1)
        for (x in 0 until 10) { cells[x] = upper[x]; cells[70 + x] = lower[x] }
        var bit = 0
        for (row in 1..6) for (col in 0 until 10) {
            var value = 0
            if (bit < 168) repeat(3) { channel -> if (bytes[bit / 8].toInt() and (1 shl (bit % 8)) != 0) value = value or (1 shl channel); bit++ }
            cells[row * 10 + col] = value
        }
        intArrayOf(5, 1, 6, 4).forEachIndexed { index, value -> cells[66 + index] = value }
        val palette = intArrayOf(0xff000000.toInt(), 0xffff0000.toInt(), 0xff00ff00.toInt(), 0xffffff00.toInt(),
            0xff0000ff.toInt(), 0xffff00ff.toInt(), 0xff00ffff.toInt(), 0xffffffff.toInt())
        for (row in 0 until 8) for (col in 0 until 10) {
            val x0 = (left + col * sx).toInt(); val x1 = (left + (col + 1) * sx).toInt()
            val y0 = (top + row * sy).toInt(); val y1 = (top + (row + 1) * sy).toInt()
            for (y in y0 until y1) for (x in x0 until x1) if (x in 0 until w && y in 0 until h) pixels[y * w + x] = palette[cells[row * 10 + col]]
        }
        if (antialias) {
            // Bilinear sampling at a fractional pixel offset, including the perimeter.
            fun blend(a: Int, b: Int) = a - ((a and 0xfcfcfc) ushr 2) + ((b and 0xfcfcfc) ushr 2)
            for (y in h - 1 downTo 1) for (x in w - 1 downTo 1) {
                val i = y * w + x
                pixels[i] = blend(blend(pixels[i], pixels[i - 1]), blend(pixels[i - w], pixels[i - w - 1]))
            }
        }
        return pixels
    }
}
