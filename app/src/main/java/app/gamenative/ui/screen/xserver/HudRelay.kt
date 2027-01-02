package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.DecodedMobileHud
import app.realmdeck.core.xserver.MobileHudDecoder
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reader for the Vanilla v2 RGB relay. */
internal object HudRelay {
    data class Result(val decoded: DecodedMobileHud?, val rect: Box?, val sequence: Int?, val failure: String?)
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    const val COLUMNS = 10
    const val ROWS = 8
    private val topMarker = intArrayOf(5, 6, 3, 1, 4, 2, 7, 5, 6, 3)
    private val bottomMarker = intArrayOf(3, 1, 4, 2, 7, 0, 5, 6, 3, 1)

    fun locked(pixels: IntArray, width: Int, height: Int): Result {
        if (!validBuffer(pixels, width, height)) return failed("invalid buffer")
        val sx = width / COLUMNS.toDouble(); val sy = height / ROWS.toDouble()
        return decodeAt(pixels, width, height, sx, sy, (sx - 1) / 2, (sy - 1) / 2, Box(0, 0, width, height))
    }

    fun search(pixels: IntArray, width: Int, height: Int): Result {
        if (!validBuffer(pixels, width, height)) return failed("invalid buffer")
        var bestFailure = "relay not found"
        // The cyan→yellow transitions in marker columns 1→2 and 8→9 determine horizontal pitch.
        for (scanY in 0 until height) {
            var prior = color(pixels[scanY * width]); var lastEdge = -1
            for (x in 1 until width) {
                val current = color(pixels[scanY * width + x])
                if (current != prior) {
                    if (prior == 6 && current == 3) {
                        val edge = lastEdge
                        lastEdge = x
                        if (edge >= 0) {
                            val sx = (x - edge) / 7.0
                            val left = edge - 2 * sx
                            val firstCenter = left + (sx - 1) / 2
                            if (sx in 3.0..20.0 && markerRow(pixels, width, height, firstCenter, scanY.toDouble(), sx, true)) {
                                val top = markerCenterNear(pixels, width, height, firstCenter, sx, true,
                                    (scanY - 20).coerceAtLeast(0), (scanY + 20).coerceAtMost(height - 1))
                                if (top != null) {
                                    val bottom = markerCenterNear(pixels, width, height, firstCenter, sx, false,
                                        (top + 20).roundToInt().coerceAtLeast(0), (top + 160).roundToInt().coerceAtMost(height - 1))
                                    if (bottom != null) {
                                        val sy = (bottom - top) / 7.0
                                        val upper = top + 0.5 - sy / 2.0
                                        val right = left + COLUMNS * sx; val lower = upper + ROWS * sy
                                        if (sy in 3.0..20.0 && left >= 0 && upper >= 0 && right <= width && lower <= height) {
                                            val rect = Box(left.roundToInt(), upper.roundToInt(), right.roundToInt(), lower.roundToInt())
                                            val result = decodeAt(pixels, width, height, sx, sy, firstCenter, top, rect)
                                            if (result.decoded != null) return result
                                            result.failure?.let { bestFailure = it }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    prior = current
                }
            }
        }
        return failed(bestFailure)
    }

    private fun decodeAt(pixels: IntArray, width: Int, height: Int, sx: Double, sy: Double,
        centerX: Double, centerY: Double, rect: Box): Result {
        if (!markerRow(pixels, width, height, centerX, centerY, sx, true) ||
            !markerRow(pixels, width, height, centerX, centerY + 7 * sy, sx, false)) return failed("marker mismatch")
        val bytes = ByteArray(21)
        var bit = 0
        for (row in 1..6) for (col in 0 until COLUMNS) {
            val symbol = sample(pixels, width, height, (centerX + col * sx).roundToInt(), (centerY + row * sy).roundToInt())
            if (bit < 168) for (channel in 0..2) {
                if (symbol and (1 shl channel) != 0) bytes[bit / 8] = (bytes[bit / 8].toInt() or (1 shl (bit % 8))).toByte()
                bit++
            }
        }
        val trailing = intArrayOf(5, 1, 6, 4)
        for (i in trailing.indices) if (sample(pixels, width, height,
                (centerX + (i + 6) * sx).roundToInt(), (centerY + 6 * sy).roundToInt()) != trailing[i]) return failed("padding mismatch")
        if ((bytes[0].toInt() and 255) != 0xD2) return failed("header mismatch")
        val flags = bytes[1].toInt() and 255
        if (flags and 0x0F != 14) return failed("length mismatch")
        var a = 0; var b = 0
        for (i in 0 until 19) { a = (a + (bytes[i].toInt() and 255)) % 255; b = (b + a) % 255 }
        if ((bytes[19].toInt() and 255) != a || (bytes[20].toInt() and 255) != b) return failed("checksum mismatch")
        val sequence = bytes[2].toInt() and 63
        val decoded = decodeLegacy(bytes, sequence) ?: return failed("legacy payload rejected")
        return Result(decoded, rect, sequence, null)
    }

    /** Re-encodes v2 values into the legacy decoder's bit layout to retain its validation/math. */
    private fun decodeLegacy(bytes: ByteArray, sequence: Int): DecodedMobileHud? {
        val flags = bytes[1].toInt() and 0xF0
        val f = IntArray(bytes.size) { bytes[it].toInt() and 255 }
        val grid = BooleanArray(169)
        fun put(at: Int, value: Int, count: Int) { for (i in 0 until count) grid[at + i] = value and (1 shl i) != 0 }
        put(0, 0xD3, 8)
        grid[8] = true // enabled
        if (f[3] != 0) grid[9] = true
        if (f[7] < 255) grid[10] = true
        if (bytes[2].toInt() and 64 != 0) grid[11] = true
        grid[12] = true // interact
        grid[13] = flags and 16 != 0; grid[14] = bytes[2].toInt() and 128 != 0
        put(16, f[3], 8); put(24, f[4], 8); put(32, f[5], 8)
        put(40, f[6], 8); put(48, f[7], 8); put(56, 4, 6)
        grid[62] = flags and 32 != 0; grid[63] = flags and 128 != 0
        grid[64] = (0 until 64).count { grid[it] } % 2 == 1
        fun control(x: Int, y: Int, size: Int) = x or (y shl 8) or (size shl 16) or (1 shl 24)
        fun putControl(row: Int, value: Int) {
            var record = value
            if (record.countOneBits() % 2 != 0) record = record or (1 shl 25)
            put(row * 13, record, 26)
        }
        putControl(5, control(f[8], f[9], f[10])); putControl(7, control(f[11], f[12], f[13]))
        putControl(9, control(f[14], f[15], f[16]))
        val pointer = (1 shl 23) or ((flags ushr 6) and 1) or (f[17] shl 1) or (f[18] shl 9) or (sequence shl 17)
        put(143, pointer, 24)
        grid[167] = Integer.bitCount(pointer) % 2 == 1
        return MobileHudDecoder.decodeDetailed { x, y -> if (grid[y * 13 + x]) 0xFFFFFF else 0 }.decoded
    }

    private fun sample(pixels: IntArray, width: Int, height: Int, x: Int, y: Int): Int {
        var c0 = 0; var c1 = 0; var c2 = 0; var c3 = 0; var c4 = 0; var c5 = 0; var c6 = 0; var c7 = 0
        for (dy in -1..1) for (dx in -1..1) when (color(pixels[(y + dy).coerceIn(0, height - 1) * width + (x + dx).coerceIn(0, width - 1)])) {
            0 -> c0++; 1 -> c1++; 2 -> c2++; 3 -> c3++; 4 -> c4++; 5 -> c5++; 6 -> c6++; else -> c7++
        }
        var best = 0; var count = c0
        if (c1 > count) { best = 1; count = c1 }; if (c2 > count) { best = 2; count = c2 }
        if (c3 > count) { best = 3; count = c3 }; if (c4 > count) { best = 4; count = c4 }
        if (c5 > count) { best = 5; count = c5 }; if (c6 > count) { best = 6; count = c6 }
        if (c7 > count) best = 7
        return best
    }
    private fun markerRow(pixels: IntArray, width: Int, height: Int, cx: Double, cy: Double, sx: Double, top: Boolean): Boolean {
        if (cy < 0 || cy >= height) return false
        val marker = if (top) topMarker else bottomMarker
        for (col in 0 until COLUMNS) if (sample(pixels, width, height, (cx + col * sx).roundToInt(), cy.roundToInt()) != marker[col]) return false
        return true
    }
    private fun markerCenterNear(pixels: IntArray, width: Int, height: Int, cx: Double, sx: Double,
        top: Boolean, from: Int, until: Int): Double? {
        if (from > until) return null
        val target = (from + until) / 2; var best = -1; var distance = Int.MAX_VALUE
        for (y in from..until) if (markerRow(pixels, width, height, cx, y.toDouble(), sx, top)) {
            val d = abs(y - target); if (d < distance) { best = y; distance = d }
        }
        if (best < 0) return null
        var first = best; var last = best
        while (first > from && markerRow(pixels, width, height, cx, (first - 1).toDouble(), sx, top)) first--
        while (last < until && markerRow(pixels, width, height, cx, (last + 1).toDouble(), sx, top)) last++
        return (first + last) / 2.0
    }
    private fun color(pixel: Int): Int {
        val r = pixel ushr 16 and 255; val g = pixel ushr 8 and 255; val b = pixel and 255
        val mask = (if (r >= 128) 1 else 0) or (if (g >= 128) 2 else 0) or (if (b >= 128) 4 else 0)
        return if (r < 128 && g < 128 && b < 128) 0 else mask
    }
    private fun validBuffer(pixels: IntArray, width: Int, height: Int) = width > 0 && height > 0 && pixels.size == width * height
    private fun failed(reason: String) = Result(null, null, null, reason)
}
