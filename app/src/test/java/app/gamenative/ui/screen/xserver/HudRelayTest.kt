package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HudRelayTest {
    @Test fun findsShiftedAnisotropicRelayAndDecodesLegacyState() {
        val image = render(210, 135, 19, 17, 7, 9)
        val result = HudRelay.search(image, 210, 135)
        assertNotNull(result.decoded)
        assertEquals(173, result.sequence)
        assertEquals(HudRelay.Box(19, 17, 131, 80), result.rect)
        assertEquals(4, result.decoded?.profile)
        assertNull(result.failure)
    }

    @Test fun lockedRejectsChecksumCorruption() {
        val image = render(128, 56, 0, 0, 8, 8)
        for (y in 16 until 24) for (x in 16 until 24) image[y * 128 + x] = 0xff000000.toInt()
        val result = HudRelay.locked(image, 128, 56)
        assertNull(result.decoded)
        assertNull(result.rect)
        assertEquals("checksum mismatch", result.failure)
    }

    @Test fun lockedRejectsWholeCellMagicCorruption() {
        val image = render(128, 56, 0, 0, 8, 8)
        for (y in 8 until 16) for (x in 0 until 8) image[y * 128 + x] = 0xff000000.toInt()
        val result = HudRelay.locked(image, 128, 56)
        assertNull(result.decoded)
        assertEquals("header mismatch", result.failure)
    }

    @Test fun searchSkipsCorruptCandidateAndFindsFractionalGridOverMagentaBackground() {
        val width = 300; val height = 150
        val image = IntArray(width * height) { 0xffff00ff.toInt() }
        drawRelay(image, width, 9.5, 12.5, 6.25, 8.5, corrupt = true)
        drawRelay(image, width, 173.5, 20.5, 6.25, 8.5, corrupt = false)
        image[36 * width + 210] = 0xff000000.toInt() // isolated pixel noise is outvoted by 3x3 sampling
        val result = HudRelay.search(image, width, height)
        assertNotNull(result.decoded)
        assertEquals(173, result.sequence)
        val rect = result.rect!!
        assertEquals(173.0, rect.left.toDouble(), 1.0)
        assertEquals(20.0, rect.top.toDouble(), 1.0)
        assertEquals(273.0, rect.right.toDouble(), 1.0)
        assertEquals(80.0, rect.bottom.toDouble(), 1.0)
    }

    private fun render(width: Int, height: Int, left: Int, top: Int, sx: Int, sy: Int): IntArray =
        IntArray(width * height) { 0xff777777.toInt() }.also { drawRelay(it, width, left.toDouble(), top.toDouble(), sx.toDouble(), sy.toDouble(), false) }

    private fun drawRelay(pixels: IntArray, width: Int, left: Double, top: Double, sx: Double, sy: Double, corrupt: Boolean) {
        val cells = IntArray(112)
        val upper = intArrayOf(5, 6, 3, 1, 4, 2, 7, 0, 5, 6, 3, 1, 4, 2, 7, 6)
        val lower = intArrayOf(3, 1, 4, 2, 7, 0, 5, 6, 3, 1, 4, 2, 7, 0, 5, 1)
        for (x in 0 until 16) { cells[x] = upper[x]; cells[96 + x] = lower[x] }
        val bytes = ByteArray(30)
        byteArrayOf(82, 68, 84, 2, 173.toByte(), 22).copyInto(bytes)
        // Legacy payload: valid signature, profile 4 and valid nonzero control records.
        fun set(bit: Int) { bytes[6 + bit / 8] = (bytes[6 + bit / 8].toInt() or (1 shl (bit % 8))).toByte() }
        for (bit in listOf(0, 1, 4, 6, 7)) set(bit) // 0xD3 signature
        for (bit in 56..63) if ((4 and (1 shl (bit - 56))) != 0) set(bit)
        for (row in listOf(5, 7, 9)) {
            set(row * 13 + 7)
            set(row * 13 + 24)
        }
        var a = 0; var b = 0
        for (i in 0 until 28) { a = (a + (bytes[i].toInt() and 255)) % 255; b = (b + a) % 255 }
        bytes[28] = a.toByte(); bytes[29] = b.toByte()
        var bit = 0
        for (row in 1..5) for (col in 0 until 16) {
            var symbol = 0
            repeat(3) { channel -> if (bytes[bit / 8].toInt() and (1 shl (bit % 8)) != 0) symbol = symbol or (1 shl channel); bit++ }
            cells[row * 16 + col] = symbol
        }
        val colors = intArrayOf(0xff000000.toInt(), 0xffff0000.toInt(), 0xff00ff00.toInt(), 0xffffff00.toInt(),
            0xff0000ff.toInt(), 0xffff00ff.toInt(), 0xff00ffff.toInt(), 0xffffffff.toInt())
        if (corrupt) cells[16 + 2] = 0
        for (y in 0 until 7) for (x in 0 until 16) {
            val x0 = (left + x * sx).toInt(); val x1 = (left + (x + 1) * sx).toInt()
            val y0 = (top + y * sy).toInt(); val y1 = (top + (y + 1) * sy).toInt()
            for (py in y0 until y1) for (px in x0 until x1) if (px in 0 until width && py in 0 until pixels.size / width)
                pixels[py * width + px] = colors[cells[y * 16 + x]]
        }
    }
}
