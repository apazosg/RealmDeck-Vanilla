package app.gamenative.ui.screen.xserver

import app.realmdeck.core.xserver.MobileHudDecodeFailure
import app.realmdeck.core.xserver.MobileHudDecoder
import kotlin.math.roundToInt

/** Reads each Vanilla HUD cell from a small center window instead of trusting one raster pixel. */
internal fun sampleVanillaHud(
    pixels: IntArray, width: Int, height: Int, grid: MobileHudGrid,
): MobileHudPixelResult {
    if (width <= 0 || height <= 0 || pixels.size < width * height || grid.stepX <= 0f || grid.stepY <= 0f) {
        return MobileHudPixelResult(null, MobileHudDecodeFailure.signature, null)
    }

    val samples = IntArray(9)
    fun median(col: Int, row: Int): Int {
        val cx = grid.x + col * grid.stepX
        val cy = grid.y + row * grid.stepY
        var count = 0
        for (oy in -1..1) for (ox in -1..1) {
            val x = (cx + ox * grid.stepX * 0.22f).roundToInt()
            val y = (cy + oy * grid.stepY * 0.22f).roundToInt()
            if (x in 0 until width && y in 0 until height) {
                val color = pixels[y * width + x]
                samples[count++] = (color and 255) + (color shr 8 and 255) + (color shr 16 and 255)
            }
        }
        if (count < 5) return -1
        samples.sort(0, count)
        return samples[count / 2]
    }

    // The marker is fixed, so it provides a fast absent-signature path and contrast anchors.
    var dark = 0
    var light = 0
    for (col in 0..7) {
        val value = median(col, 0)
        if (value < 0) return MobileHudPixelResult(null, MobileHudDecodeFailure.signature, null)
        if (0xD3 and (1 shl col) != 0) light += value else dark += value
    }
    val low = dark / 3f
    val adaptiveContrast = light / 5f - low
    if (adaptiveContrast < 90f) return MobileHudPixelResult(null, MobileHudDecodeFailure.signature, null)

    var bestFailure = MobileHudDecodeFailure.signature
    var signatureFound = false
    for (fraction in floatArrayOf(0.5f, 0.42f, 0.58f)) {
        val threshold = low + adaptiveContrast * fraction
        val result = MobileHudDecoder.decodeDetailed { col, row ->
            if (row == 0 && col == 8) signatureFound = true // Decoder already accepted D3.
            val value = median(col, row)
            if (value < 0) 0x808080 else if (value >= threshold) 0xFFFFFF else 0
        }
        if (result.decoded?.profile == 4) return MobileHudPixelResult(result.decoded, MobileHudDecodeFailure.none, grid)
        if (result.decoded != null) bestFailure = MobileHudDecodeFailure.profile
        if (result.failure.ordinal > bestFailure.ordinal) bestFailure = result.failure
    }
    return MobileHudPixelResult(null, bestFailure, null, signatureFound = signatureFound)
}
