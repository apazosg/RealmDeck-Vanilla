package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.DecodedMobileHud
import app.realmdeck.core.xserver.MobileHudDecoder
import kotlin.math.roundToInt

/** Reader for the fixed 16 by 7 RGB relay rendered by the mobile touch HUD. */
internal object HudRelay {
    data class Result(val decoded: DecodedMobileHud?, val rect: Box?, val sequence: Int?, val failure: String?)
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private const val COLUMNS = 16
    private const val ROWS = 7
    private val topMarker = intArrayOf(5, 6, 3, 1, 4, 2, 7, 0, 5, 6, 3, 1, 4, 2, 7, 6)
    private val bottomMarker = intArrayOf(3, 1, 4, 2, 7, 0, 5, 6, 3, 1, 4, 2, 7, 0, 5, 1)

    fun locked(pixels: IntArray, width: Int, height: Int): Result {
        if (!validBuffer(pixels, width, height)) return failed("invalid buffer")
        return decodeAt(pixels, width, height, width / 16.0, height / 7.0,
            width / 32.0, height / 14.0, Box(0, 0, width, height))
    }

    fun search(pixels: IntArray, width: Int, height: Int): Result {
        if (!validBuffer(pixels, width, height)) return failed("invalid buffer")
        var bestFailure = "relay not found"
        // Walk scanlines at 2px intervals. Cyan-to-yellow transitions at columns 1 and 9
        // provide the horizontal pitch independently of the background color.
        for (scanY in 0 until height step 2) {
            var prior = color(pixels[scanY * width])
            var runStart = 0
            var firstCyan = -1.0
            for (x in 1 until width) {
                val current = color(pixels[scanY * width + x])
                if (current != prior) {
                    val center = (runStart + x) / 2.0
                    if (prior == 6 && current == 3) {
                        if (firstCyan < 0) firstCyan = center
                        else {
                            val sx = (center - firstCyan) / 8.0
                            val firstCellCenter = firstCyan - sx
                            if (sx in 3.0..20.0 && markerRow(pixels, width, height, firstCellCenter, scanY.toDouble(), sx, true)) {
                                val topCenter = markerCenterNear(pixels, width, height, firstCellCenter, sx, true,
                                    (scanY - 20).coerceAtLeast(0), (scanY + 20).coerceAtMost(height - 1))
                                if (topCenter != null) {
                                    val bottomCenter = markerCenterNear(pixels, width, height, firstCellCenter, sx, false,
                                        (topCenter + 15).roundToInt().coerceAtLeast(0),
                                        (topCenter + 130).roundToInt().coerceAtMost(height - 1))
                                    if (bottomCenter != null) {
                                        val sy = (bottomCenter - topCenter) / 6.0
                                        val left = firstCellCenter - sx / 2.0
                                        val top = topCenter + 0.5 - sy / 2.0
                                        val right = left + 16 * sx
                                        val bottom = top + 7 * sy
                                        if (sy in 3.0..20.0 && left >= 0 && top >= 0 && right <= width && bottom <= height) {
                                            val rect = Box(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
                                            val result = decodeAt(pixels, width, height, sx, sy, firstCellCenter, topCenter, rect)
                                            if (result.decoded != null) return result
                                            result.failure?.let { bestFailure = it }
                                        }
                                    }
                                }
                            }
                            firstCyan = center
                        }
                    }
                    prior = current
                    runStart = x
                }
            }
        }
        return failed(bestFailure)
    }

    private fun decodeAt(pixels: IntArray, width: Int, height: Int, sx: Double, sy: Double,
        centerX: Double, centerY: Double, rect: Box): Result {
        if (!markerRow(pixels, width, height, centerX, centerY, sx, true) ||
            !markerRow(pixels, width, height, centerX, centerY + 6 * sy, sx, false)) {
            return Result(null, null, null, "marker mismatch")
        }
        val bytes = ByteArray(30)
        var bit = 0
        for (row in 1..5) for (col in 0 until COLUMNS) {
            val symbol = sample(pixels, width, height,
                (centerX + col * sx).roundToInt(), (centerY + row * sy).roundToInt())
            for (channel in 0..2) {
                if (symbol and (1 shl channel) != 0) bytes[bit / 8] = (bytes[bit / 8].toInt() or (1 shl (bit % 8))).toByte()
                bit++
            }
        }
        val header = byteArrayOf('R'.code.toByte(), 'D'.code.toByte(), 'T'.code.toByte(), 2)
        if (!bytes.copyOfRange(0, 4).contentEquals(header) || (bytes[5].toInt() and 255) != 22)
            return Result(null, null, null, "header mismatch")
        val sequence = bytes[4].toInt() and 255
        // Payload is 22 bytes; its final seven bits are reserved zero padding.
        for (i in 169..175) if (bytes[6 + i / 8].toInt() and (1 shl (i % 8)) != 0)
            return Result(null, null, null, "padding mismatch")
        var a = 0
        var b = 0
        for (i in 0 until 28) {
            a = (a + (bytes[i].toInt() and 255)) % 255
            b = (b + a) % 255
        }
        if ((bytes[28].toInt() and 255) != a || (bytes[29].toInt() and 255) != b)
            return Result(null, null, null, "checksum mismatch")
        val decoded = MobileHudDecoder.decodeDetailed { col, row ->
            val payloadBit = row * 13 + col
            if (payloadBit >= 169) 0 else if (bytes[6 + payloadBit / 8].toInt() and (1 shl (payloadBit % 8)) != 0) 0xFFFFFF else 0
        }.decoded ?: return Result(null, null, null, "legacy payload rejected")
        return Result(decoded, rect, sequence, null)
    }

    private fun sample(pixels: IntArray, width: Int, height: Int, x: Int, y: Int): Int {
        var c0 = 0; var c1 = 0; var c2 = 0; var c3 = 0
        var c4 = 0; var c5 = 0; var c6 = 0; var c7 = 0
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

    private fun markerRow(pixels: IntArray, width: Int, height: Int, centerX: Double, centerY: Double,
        sx: Double, top: Boolean): Boolean {
        if (centerY < 0 || centerY >= height) return false
        val expected = if (top) topMarker else bottomMarker
        for (col in 0 until COLUMNS) if (sample(pixels, width, height,
                (centerX + col * sx).roundToInt(), centerY.roundToInt()) != expected[col]) return false
        return true
    }

    private fun markerCenterNear(pixels: IntArray, width: Int, height: Int, centerX: Double, sx: Double,
        top: Boolean, from: Int, until: Int): Double? {
        if (from > until) return null
        var best = -1
        var distance = Int.MAX_VALUE
        val target = (from + until) / 2
        for (y in from..until) if (markerRow(pixels, width, height, centerX, y.toDouble(), sx, top)) {
            val d = kotlin.math.abs(y - target)
            if (d < distance) { best = y; distance = d }
        }
        if (best < 0) return null
        var first = best
        var last = best
        while (first > from && markerRow(pixels, width, height, centerX, (first - 1).toDouble(), sx, top)) first--
        while (last < until && markerRow(pixels, width, height, centerX, (last + 1).toDouble(), sx, top)) last++
        return (first + last) / 2.0
    }

    private fun color(pixel: Int): Int {
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        val mask = (if (r >= 128) 1 else 0) or (if (g >= 128) 2 else 0) or (if (b >= 128) 4 else 0)
        return if (r < 128 && g < 128 && b < 128) 0 else mask
    }

    private fun validBuffer(pixels: IntArray, width: Int, height: Int) = width > 0 && height > 0 && pixels.size == width * height
    private fun failed(reason: String) = Result(null, null, null, reason)
}
