package app.gamenative.ui.screen.xserver

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.VanillaLaunchDiagnostics
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
import app.realmdeck.core.xserver.MobileHudDecoder
import app.realmdeck.core.xserver.DecodedMobileHud
import app.realmdeck.core.xserver.MobileHudDecodeFailure
import com.winlator.xserver.XServer
import com.winlator.widget.XServerViewGL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class MobileContext(
    val enabled: Boolean, val panel: Boolean, val bags: Boolean, val typing: Boolean,
    val interact: Boolean, val editing: Boolean, val dragging: Boolean, val pad: Boolean,
    val panelRight: Float, val stickX: Float, val stickY: Float, val stickSize: Float,
    val opacity: Float, val profile: Int, val reload: Boolean,
    val jumpX: Float, val jumpY: Float, val jumpSize: Float,
    val rightClickInteract: Boolean = false,
    val bagLeft: Float = 1f,
    val autoLoot: Boolean = false,
    val wheelBounds: androidx.compose.ui.geometry.Rect? = null,
    val settingsBounds: androidx.compose.ui.geometry.Rect? = null,
    val pointerWorld: Boolean = false,
    val pointerX: Float = 0f,
    val pointerY: Float = 0f,
    val pointerSequence: Int = -1,
    val pointerSampleTimeMs: Long = 0L,
) {
    companion object {
        val classic = MobileContext(
            enabled = true, panel = false, bags = false, typing = false,
            interact = false, editing = false, dragging = false, pad = false,
            panelRight = 0f, stickX = 0.16f, stickY = 0.78f, stickSize = 0.27f,
            opacity = 0.82f, profile = 1, reload = false,
            jumpX = 0.86f, jumpY = 0.78f, jumpSize = 0.16f, rightClickInteract = true,
        )
    }
}

private fun DecodedMobileHud.toMobileContext(): MobileContext = let { decoded ->
        MobileContext(
            enabled = decoded.enabled, panel = decoded.panel, bags = decoded.bags, typing = decoded.typing,
            interact = decoded.interact, editing = decoded.editing, dragging = decoded.dragging, pad = decoded.pad,
            panelRight = decoded.panelRight, stickX = decoded.stickX, stickY = decoded.stickY,
            stickSize = decoded.stickSize, opacity = decoded.opacity, profile = decoded.profile,
            reload = decoded.reload, jumpX = decoded.jumpX, jumpY = decoded.jumpY, jumpSize = decoded.jumpSize,
            autoLoot = decoded.autoLoot,
            wheelBounds = decoded.wheelBounds?.let { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) },
            settingsBounds = decoded.settingsBounds?.let { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) },
            pointerWorld = decoded.pointerWorld, pointerX = decoded.pointerX,
            pointerY = decoded.pointerY, pointerSequence = decoded.pointerSequence,
        )
    }

private const val HUD_WIDTH = 156
private const val HUD_HEIGHT = 376
internal const val HUD_EXPIRY_MS = 550L
internal fun vanillaHudExpired(lastValidAt: Long?, now: Long): Boolean =
    lastValidAt == null || now - lastValidAt > HUD_EXPIRY_MS

// Match the four saturated blocks below TouchHUD's data rows anywhere in the crop.
internal fun hasVanillaWorldMarker(pixels: IntArray, width: Int): Boolean {
    fun color(i: Int): Int {
        val p = pixels[i]
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        return when {
            r > 180 && g < 80 && b > 180 -> 1
            r < 80 && g > 180 && b > 180 -> 2
            r > 180 && g > 180 && b < 80 -> 3
            else -> 0
        }
    }
    for (i in pixels.indices) {
        if (color(i) != 1) continue
        for (pitch in 3..10) {
            if (i % width + 3 * pitch >= width) break
            if (color(i + pitch) == 2 && color(i + 2 * pitch) == 3 && color(i + 3 * pitch) == 1) return true
        }
    }
    return false
}

private class HudBuffer(val width: Int, val height: Int) {
    val buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(width * height)
}

private class MobileReader {
    val relay = RelayCapture()
    val normal = HudBuffer(HUD_WIDTH, HUD_HEIGHT)
    val band by lazy { HudBuffer(BAND_WIDTH, BAND_HEIGHT) }
    var preferBand = false
    var evidence: String? = null
    private var lastCalibration: MobileHudGrid? = null
    private var lastSource: HudCaptureRegion? = null
    private var captureKey: MobileHudCaptureKey? = null
    var lastDecodeFailure = MobileHudDecodeFailure.none
        private set
    var pixelCopyResult: Int? = null
    var projection: HudCaptureRegion? = null
    var pixelCopyMs = 0L
    var decodeMs = 0L
    var calibrateMs = 0L
    var pixelCopyExecuted = false
    var decodeExecuted = false
    var calibrationExecuted = false
    var worldMarker = false
    var projectedSignature = false

    fun resetCapture() {
        evidence = null
        pixelCopyMs = 0
        decodeMs = 0
        calibrateMs = 0
        lastDecodeFailure = MobileHudDecodeFailure.none
        pixelCopyResult = null
        projection = null
        pixelCopyExecuted = false
        decodeExecuted = false
        calibrationExecuted = false
        worldMarker = false
        projectedSignature = false
    }

    fun invalidateCalibration() { lastCalibration = null }

    fun read(source: HudBuffer, vanilla: Boolean, sw: Int, sh: Int, candidates: List<HudCaptureRegion>, newCaptureKey: MobileHudCaptureKey): MobileContext? = with(source) {
        buffer.getPixels(pixels, 0, width, 0, 0, width, height)
        if (captureKey != newCaptureKey) {
            lastCalibration = null
            captureKey = newCaptureKey
        }
        if (vanilla && lastCalibration != null && lastSource != null) {
            val cached = sampleVanillaHud(pixels, width, height, lastCalibration!!)
            if (cached.decoded != null) {
                projection = lastSource
                return accept(cached)
            }
        }
        var best: MobileHudPixelResult? = null
        var bestScore = Int.MIN_VALUE
        for (candidate in candidates) {
            val result = decodeMobileHudPixels(pixels, width, height, vanilla, sw, sh, candidate, lastCalibration.takeUnless { vanilla },
                allowCalibration = false)
            projectedSignature = projectedSignature || result.signatureFound
            if (result.decoded != null) {
                if (candidates.size == 1) return accept(result)
                val score = signatureContrast(pixels, width, result.grid!!)
                if (score > bestScore) {
                    best = result
                    bestScore = score
                    projection = candidate
                }
            }
            lastDecodeFailure = maxOf(lastDecodeFailure, result.failure)
        }
        best?.let { accept(it) }
    }

    fun calibrate(source: HudBuffer, candidates: List<HudCaptureRegion>): MobileContext? = with(source) {
        val result = accept(calibrateVanillaHud(pixels, width, height, lastDecodeFailure))
        if (result == null) {
            worldMarker = worldMarker || hasVanillaWorldMarker(pixels, width)
            evidence = evidence.orEmpty() + candidates.joinToString("", prefix = "$width:") { hudEvidence(pixels, width, height, it) }
        } else if (source !== normal) {
            projection = candidates.first().copy(viewportSource = "wide_band")
            lastSource = projection
        }
        result
    }

    private fun accept(result: MobileHudPixelResult): MobileContext? {
        lastDecodeFailure = result.failure
        lastCalibration = result.grid
        lastSource = projection
        return result.decoded?.toMobileContext()
    }
}

internal data class MobileHudGrid(val x: Float, val y: Float, val stepX: Float, val stepY: Float)
private data class MobileHudCaptureKey(
    val view: SurfaceView, val surface: Surface, val size: VanillaTouchDiagnostics.SurfaceSize,
    val screenW: Int, val screenH: Int, val projection: HudCaptureRegion,
)
internal data class MobileHudPixelResult(
    val decoded: DecodedMobileHud?, val failure: MobileHudDecodeFailure, val grid: MobileHudGrid?,
    val signatureFound: Boolean = decoded != null,
)

/** Android-free pixel reader used by PixelCopy and focused JVM coverage. */
internal fun decodeMobileHudPixels(
    pixels: IntArray, width: Int, height: Int, vanilla: Boolean, sw: Int, sh: Int,
    projection: HudCaptureRegion,
    previous: MobileHudGrid? = null,
    allowCalibration: Boolean = true,
): MobileHudPixelResult {
    var failure = MobileHudDecodeFailure.none
    var signatureFound = false
    fun signature(centerX: Float, centerY: Float, stepX: Float, stepY: Float): Boolean {
        var bits = 0
        for (i in 0..7) {
            val x = (centerX + (i % 13) * stepX).roundToInt()
            val y = (centerY + (i / 13) * stepY).roundToInt()
            if (x !in 0 until width || y !in 0 until height) return false
            val color = pixels[y * width + x]
            val sum = (color and 255) + (color shr 8 and 255) + (color shr 16 and 255)
            if (sum in 180..585) return false
            if (sum > 585) bits = bits or (1 shl i)
        }
        return bits == 0xD3
    }
    fun sample(centerX: Float, centerY: Float, stepX: Float, stepY: Float): MobileHudPixelResult? {
        if (vanilla) {
            val result = sampleVanillaHud(pixels, width, height, MobileHudGrid(centerX, centerY, stepX, stepY))
            // A damaged strip may retain D3 only at the centers. Report it, never accept it alone.
            signatureFound = signatureFound || result.signatureFound || signature(centerX, centerY, stepX, stepY)
            failure = maxOf(failure, result.failure)
            return result.takeIf { it.decoded != null }
        }
        if (!signature(centerX, centerY, stepX, stepY)) {
            if (failure == MobileHudDecodeFailure.none) failure = MobileHudDecodeFailure.signature
            return null
        }
        signatureFound = true
        val result = MobileHudDecoder.decodeDetailed { cx, cy ->
            val x = (centerX + cx * stepX).roundToInt()
            val y = (centerY + cy * stepY).roundToInt()
            if (x in 0 until width && y in 0 until height) pixels[y * width + x] else 0
        }
        if (result.failure.ordinal > failure.ordinal) failure = result.failure
        return result.decoded?.let {
            MobileHudPixelResult(it, MobileHudDecodeFailure.none, MobileHudGrid(centerX, centerY, stepX, stepY))
        }
    }
    sample(2f, 2f, 4f, 4f)?.let { return it }
    previous?.let { sample(it.x, it.y, it.stepX, it.stepY)?.let { found -> return found } }

    val regionWidth = (projection.right - projection.left).coerceAtLeast(1)
    val regionHeight = (projection.bottom - projection.regionTop).coerceAtLeast(1)
    // PixelCopy always scales the actual source rectangle to the fixed destination bitmap.
    val bufferScaleX = width.toDouble() / regionWidth
    val bufferScaleY = height.toDouble() / regionHeight
    val stepX = (4 * projection.scaleX * bufferScaleX).toFloat()
    val stepY = (4 * projection.scaleY * bufferScaleY).toFloat()
    fun tryProjectedGrid(sx: Double, sy: Double, edge: Double = projection.edge): MobileHudPixelResult? {
        val pitchX = (4 * sx * bufferScaleX).toFloat()
        val pitchY = (4 * sy * bufferScaleY).toFloat()
        // TouchHUD: 16px right margin + 52px grid - 2px to the first cell center.
        val projectedX = ((edge - 66 * sx - projection.left) * bufferScaleX).toFloat()
        val projectedY = ((projection.top + sy - projection.regionTop) * bufferScaleY).toFloat() +
            if (vanilla) pitchY / 2 else 0f
        sample(projectedX, projectedY, pitchX, pitchY)?.let { return it }
        for (dy in -2..2) for (dx in -2..2) {
            sample(projectedX + dx, projectedY + dy, pitchX, pitchY)?.let { return it }
        }
        return null
    }
    val squeeze = if (vanilla && sh > 0) minOf(1f, 0.75f * sw / sh) else 1f
    if (squeeze < 1f) {
        for (centerY in 0..4) for (centerX in 0..4) {
            sample(centerX.toFloat(), centerY.toFloat(), stepX * squeeze, stepY)?.let { return it }
        }
        tryProjectedGrid(projection.scaleX * squeeze, projection.scaleY)?.let { return it }
    }
    if (vanilla || (HUD_WIDTH * projection.scaleX).roundToInt() > regionWidth ||
        (HUD_HEIGHT * projection.scaleY).roundToInt() > regionHeight) {
        tryProjectedGrid(projection.scaleX, projection.scaleY)?.let { return it }
    }

    if (vanilla) {
        // The addon can render in surface pixels even when the guest is scaled (S21).
        // Keep the actual PixelCopy crop and resize; only the HUD units change.
        if (projection.scaleX != 1.0 || projection.scaleY != 1.0) {
            tryProjectedGrid(1.0, 1.0, projection.edge.roundToInt().toDouble())?.let { return it }
        }
        return if (allowCalibration) calibrateVanillaHud(pixels, width, height, failure)
        else MobileHudPixelResult(null, failure, null, signatureFound)
    }

    // Preserve the original ordered square-pitch fallback for non-Vanilla captures.
    val steps = intArrayOf(8, 7, 9, 6, 10, 5, 11, 4, 12)
    for (stepHalf in steps) {
        val squareStep = stepHalf / 2f
        val maxX = width - (2 + 12 * squareStep).roundToInt() - 1
        val maxY = height - (2 + 10 * squareStep).roundToInt() - 1
        for (y in 0..maxY) for (x in 0..maxX) {
            sample(x + 2f, y + 2f, squareStep, squareStep)?.let { return it }
        }
    }
    return MobileHudPixelResult(null, failure, null)
}

private fun calibrateVanillaHud(
    pixels: IntArray, width: Int, height: Int, failure: MobileHudDecodeFailure,
): MobileHudPixelResult {
        // Classify once, then seed X from the known row-0 transition geometry.
        val on = BooleanArray(pixels.size)
        val invalid = BooleanArray(pixels.size)
        for (i in pixels.indices) {
            val color = pixels[i]
            val sum = (color and 255) + (color shr 8 and 255) + (color shr 16 and 255)
            invalid[i] = sum in 180..585
            on[i] = sum > 585
        }
        // TouchHUD.lua writes panel, bags and typing into columns 9..11. Only parity constrains them.
        val marker = booleanArrayOf(true, true, false, false, true, false, true, true, true, false, false, false, true)
        val sat = IntArray((width + 1) * (height + 1))
        val validSat = IntArray(sat.size)
        for (y in 0 until height) {
            var rowWhite = 0
            var rowValid = 0
            for (x in 0 until width) {
                if (on[y * width + x]) rowWhite++
                if (!invalid[y * width + x]) rowValid++
                val index = y * (width + 1) + x + 1
                sat[index + width + 1] = sat[index] + rowWhite
                validSat[index + width + 1] = validSat[index] + rowValid
            }
        }
        fun whiteArea(left: Int, top: Int, right: Int, bottom: Int, table: IntArray = sat): Int {
            val stride = width + 1
            return table[bottom * stride + right] - table[top * stride + right] - table[bottom * stride + left] + table[top * stride + left]
        }
        fun rasterError(x: Float, y: Float, pitchX: Float, pitchY: Float, limit: Float): Float {
            var error = 0f
            for (row in 0..10) {
                val top = ceil(y + (row - 0.5f) * pitchY).toInt().coerceIn(0, height - 1)
                val bottom = ceil(y + (row + 0.5f) * pitchY).toInt().coerceIn(top + 1, height)
                for (col in 0..12) {
                    val left = ceil(x + (col - 0.5f) * pitchX).toInt().coerceIn(0, width - 1)
                    val right = ceil(x + (col + 0.5f) * pitchX).toInt().coerceIn(left + 1, width)
                    val area = (right - left) * (bottom - top)
                    val white = whiteArea(left, top, right, bottom)
                    error += minOf(white, area - white).toFloat() / area
                    if (error >= limit) return error
                }
            }
            return error
        }
        data class CoarseCandidate(val score: Float, val grid: MobileHudGrid)
        data class CoarseKey(val top: Int, val firstEdge: Float, val pitchX: Int, val pitchY: Int, val originStep: Int)
        // Distinct pitch bins and subpixel origins need their own refinement windows.
        val coarseCandidates = linkedMapOf<CoarseKey, CoarseCandidate>()
        for (rowY in 0 until height) {
            val transitions = ArrayList<Pair<Float, Boolean>>()
            var previousX = -1
            for (x in 0 until width) {
                val index = rowY * width + x
                if (invalid[index]) continue
                if (previousX >= 0 && x - previousX <= 3 && on[index - x + previousX] != on[index]) {
                    transitions.add((previousX + x + 1) * 0.5f to !on[index])
                }
                previousX = x
            }
            // Pair transitions at columns 1->2 and 3->4 to estimate pitch; validate the
            // remaining known transitions and marker samples before considering a row band.
            for (first in transitions.indices) {
                val (firstX, firstPolarity) = transitions[first]
                if (!firstPolarity) continue
                for (second in first + 1 until transitions.size) {
                    val (secondX, secondPolarity) = transitions[second]
                    if (secondX - firstX > 15f) break
                    if (secondPolarity) continue
                    val seedPitch = (secondX - firstX) / 2f
                    if (seedPitch !in 1f..7.5f) continue
                    for (pitchTenths in 20..65) {
                        val pitchX = pitchTenths / 10f
                        if (kotlin.math.abs(pitchX - seedPitch) > 0.8f) continue
                        val centerX = firstX - 1.5f * pitchX
                        for (originStep in -2..2) {
                            val originAdjust = originStep * 0.25f
                            val candidateX = centerX + originAdjust
                            if (candidateX.roundToInt() < 0 || (candidateX + 12 * pitchX).roundToInt() >= width) continue
                            var rowMatches = true
                            for (col in 0..12) {
                                val index = rowY * width + (candidateX + col * pitchX).roundToInt()
                                if (invalid[index] || (col !in 9..11 && on[index] != marker[col])) { rowMatches = false; break }
                            }
                            if (!rowMatches) continue
                            var bandTop = rowY
                            while (bandTop > 0 && (0..12).all { col ->
                                val index = (bandTop - 1) * width + (candidateX + col * pitchX).roundToInt()
                                !invalid[index] && (col in 9..11 || on[index] == marker[col])
                            }) bandTop--
                            var bandBottom = rowY
                            while (bandBottom + 1 < height && (0..12).all { col ->
                                val index = (bandBottom + 1) * width + (candidateX + col * pitchX).roundToInt()
                                !invalid[index] && (col in 9..11 || on[index] == marker[col])
                            }) bandBottom++
                            if (rowY != bandTop) continue
                            // Search Y independently: a blurred, clipped, or repeated marker row
                            // does not necessarily occupy exactly one cell's worth of pixels.
                            for (pitchTenthsY in 20..65) {
                                val pitchY = pitchTenthsY / 10f
                                val bandCenterY = minOf((bandTop + bandBottom) / 2f, bandTop + (pitchY - 1) / 2)
                                if ((bandCenterY + 10 * pitchY).roundToInt() < height) {
                                    val markerX = (candidateX + 6 * pitchX).roundToInt()
                                    val markerY = (bandCenterY + 4 * pitchY).roundToInt()
                                    if (whiteArea(markerX - 1, markerY - 1, markerX + 2, markerY + 2) == 0) continue
                                    val key = CoarseKey(bandTop, firstX, pitchTenths, pitchTenthsY, originStep)
                                    val previous = coarseCandidates[key]
                                    val limit = previous?.score ?: Float.POSITIVE_INFINITY
                                    val score = rasterError(candidateX, bandCenterY, pitchX, pitchY, limit)
                                    if (score < limit) {
                                        coarseCandidates[key] = CoarseCandidate(score, MobileHudGrid(candidateX, bandCenterY, pitchX, pitchY))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        var bestFailure = failure
        val pitchRadius = 5
        val xRadius = 3
        val yRadius = 5
        val pitchStep = 0.01f
        val originStep = 0.1f
        val left = IntArray(13)
        val right = IntArray(13)
        val xCount = 2 * xRadius + 1
        val yCount = 2 * yRadius + 1
        val sampleX = IntArray((2 * pitchRadius + 1) * xCount * 13)
        val sampleY = IntArray((2 * pitchRadius + 1) * yCount * 11)
        seeds@ for ((_, seed) in coarseCandidates.values.sortedBy { it.score }) {
            val (bestX, bestY, bestPitchX, bestPitchY) = seed
            // Reject only windows whose rounded sample bounds cannot supply a required bit.
            for (col in 0..12) {
                left[col] = (bestX - xRadius * originStep + col * (bestPitchX - pitchRadius * pitchStep))
                    .roundToInt().coerceIn(0, width - 1)
                right[col] = (bestX + xRadius * originStep + col * (bestPitchX + pitchRadius * pitchStep))
                    .roundToInt().coerceIn(0, width - 1) + 1
            }
            for (row in 0..10) {
                if (row > 4 && (bestFailure < MobileHudDecodeFailure.missingControl || row % 2 != 0)) continue
                val top = (bestY - yRadius * originStep + row * (bestPitchY - pitchRadius * pitchStep))
                    .roundToInt().coerceIn(0, height - 1)
                val bottom = (bestY + yRadius * originStep + row * (bestPitchY + pitchRadius * pitchStep))
                    .roundToInt().coerceIn(0, height - 1) + 1
                if (row > 4) {
                    if (whiteArea(left[11], top, right[11], bottom) == 0) continue@seeds
                } else for (col in 0..12) {
                    val white = whiteArea(left[col], top, right[col], bottom)
                    val valid = whiteArea(left[col], top, right[col], bottom, validSat)
                    if (valid == 0 || (row == 4 && col == 6 && white == 0) ||
                        (row == 0 && col !in 9..11 && if (marker[col]) white == 0 else valid == white)) continue@seeds
                }
            }
            // Each axis is reused across every combination on the other axis.
            for (step in -pitchRadius..pitchRadius) {
                val pitchX = bestPitchX + step * pitchStep
                val pitchY = bestPitchY + step * pitchStep
                for (offset in -xRadius..xRadius) {
                    val start = ((step + pitchRadius) * xCount + offset + xRadius) * 13
                    val x = bestX + offset * originStep
                    for (col in 0..12) sampleX[start + col] = (x + col * pitchX).roundToInt()
                }
                for (offset in -yRadius..yRadius) {
                    val start = ((step + pitchRadius) * yCount + offset + yRadius) * 11
                    val y = bestY + offset * originStep
                    for (row in 0..10) sampleY[start + row] = (y + row * pitchY).roundToInt() * width
                }
            }
            var bestValid: MobileHudPixelResult? = null
            var refinedScore = Float.POSITIVE_INFINITY
            refine@ for (ix in -pitchRadius..pitchRadius) {
                val pitchX = bestPitchX + ix * pitchStep
                if (pitchX !in 2f..6.5f) continue
                for (iy in -pitchRadius..pitchRadius) {
                    val pitchY = bestPitchY + iy * pitchStep
                    if (pitchY !in 2f..6.5f) continue
                    for (dxStep in -xRadius..xRadius) for (dyStep in -yRadius..yRadius) {
                        val xStart = ((ix + pitchRadius) * xCount + dxStep + xRadius) * 13
                        val yStart = ((iy + pitchRadius) * yCount + dyStep + yRadius) * 11
                        if (sampleX[xStart] < 0 || sampleY[yStart] < 0 ||
                            sampleX[xStart + 12] >= width || sampleY[yStart + 10] >= width * height) continue
                        fun index(col: Int, row: Int): Int =
                            sampleY[yStart + row] + sampleX[xStart + col]
                        if (!on[index(6, 4)]) continue // Fixed bit 58.
                        val hasControls = on[index(11, 6)] && on[index(11, 8)] && on[index(11, 10)]
                        if (!hasControls && bestFailure >= MobileHudDecodeFailure.missingControl) continue
                        var bits = 0L
                        var headerValid = true
                        for (i in 0..64) {
                            val pixel = index(i % 13, i / 13)
                            val bit = on[pixel]
                            if (invalid[pixel] || (i < 13 && i !in 9..11 && bit != marker[i]) ||
                                (i == 64 && bit != (bits.countOneBits() % 2 == 1))) {
                                headerValid = false
                                break
                            }
                            if (i < 64 && bit) bits = bits or (1L shl i)
                        }
                        if (!headerValid) continue
                        val profile = (bits ushr 56 and 63L).toInt()
                        if (profile != 4) {
                            if (profile !in 1..2) bestFailure = maxOf(bestFailure, MobileHudDecodeFailure.profile)
                            continue
                        }
                        // Presence bits of jump, stick and settings (bit 24 in each control).
                        if (!hasControls) {
                            bestFailure = maxOf(bestFailure, MobileHudDecodeFailure.missingControl)
                            continue
                        }
                        // Only valid grids tighten the score cutoff. A lower-error grid with
                        // bad controls must not prune a higher-error but decodable grid.
                        val cx0 = bestX + dxStep * originStep
                        val cy0 = bestY + dyStep * originStep
                        val score = rasterError(cx0, cy0, pitchX, pitchY, refinedScore)
                        if (score >= refinedScore) continue
                        val result = sampleVanillaHud(pixels, width, height, MobileHudGrid(cx0, cy0, pitchX, pitchY))
                        if (result.decoded != null) {
                            refinedScore = score
                            bestValid = MobileHudPixelResult(result.decoded, result.failure, MobileHudGrid(cx0, cy0, pitchX, pitchY))
                            if (score == 0f) break@refine
                        } else {
                            bestFailure = maxOf(bestFailure, result.failure)
                        }
                    }
                }
            }
            bestValid?.let { return it }
        }
    return MobileHudPixelResult(null, bestFailure, null)
}

@Composable
internal fun rememberMobileContext(server: XServer?, diagnostics: VanillaTouchDiagnostics? = null): MobileContext? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var context by remember(server) { mutableStateOf<MobileContext?>(null) }
    LaunchedEffect(server, lifecycle, diagnostics) {
        if (server == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val reader = MobileReader()
            val handler = Handler(Looper.getMainLooper())
            var previousHud: MobileContext? = null
            var previousSampleAt: Long? = null
            var lastValidAt: Long? = null
            var lastPointerTime = 0L
            var lastPointerSequence: Int? = null
            try {
                while (true) {
                    val view = PluviaApp.xServerView?.takeIf { it.getxServer() === server } as? SurfaceView
                    reader.resetCapture()
                    val surface = view?.captureSize()
                    val sample = if (view != null && surface != null) {
                        view.readMobile(server, reader, handler, surface, BuildConfig.VANILLA_CLIENT)
                    } else null
                    val now = SystemClock.uptimeMillis()
                    val advanced = sample != null && sample.pointerSequence >= 0 && sample.pointerSequence != lastPointerSequence
                    if (BuildConfig.VANILLA_CLIENT && sample != null) {
                        VanillaLaunchDiagnostics.noteValidHudSample(advanced)
                        if (advanced) {
                            lastPointerSequence = sample.pointerSequence
                            lastPointerTime = now
                        }
                    }
                    diagnostics?.observe(VanillaTouchDiagnostics.Sample(surface, server.screenInfo.width.toInt(),
                        server.screenInfo.height.toInt(), reader.projection, reader.pixelCopyResult,
                        if (sample != null) MobileHudDecodeFailure.none else reader.lastDecodeFailure,
                        reader.pixelCopyMs, reader.decodeMs, reader.calibrateMs,
                        previousSampleAt?.let { now - it },
                        if (sample != null) null else when {
                            view == null || surface == null -> "surface_missing"
                            reader.projection == null -> "projection_unavailable"
                            !view.isAttachedToWindow || !view.holder.surface.isValid -> "surface_invalid"
                            reader.pixelCopyResult != PixelCopy.SUCCESS -> "pixel_copy_failed"
                            reader.projection?.viewportSource == "relay_lock" -> reader.relay.stats?.failure ?: "relay_lost"
                            reader.lastDecodeFailure != MobileHudDecodeFailure.none -> "decode_${reader.lastDecodeFailure.name}"
                            else -> "decode_unclassified"
                        }, reader.pixelCopyExecuted, reader.decodeExecuted, reader.calibrationExecuted,
                        reader.worldMarker, reader.projectedSignature, reader.evidence.takeIf { sample == null },
                        reader.relay.stats), sample, previousHud, now)
                    previousSampleAt = now
                    if (sample != null) {
                        AssistantWorldState.observeMobileHud(server)
                        lastValidAt = now
                        previousHud = sample.copy(pointerSampleTimeMs = if (BuildConfig.VANILLA_CLIENT) lastPointerTime else now)
                        context = previousHud
                    } else if (if (BuildConfig.VANILLA_CLIENT) vanillaHudExpired(lastValidAt, now)
                        else now - (previousHud?.pointerSampleTimeMs ?: 0L) > 250L) {
                        if (previousHud != null && BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.noteHudFreed()
                        previousHud = null
                        context = null
                    }
                    val vanillaActive = sample != null && sample.profile == 4 && sample.enabled &&
                        !sample.editing && !sample.dragging
                    delay(when {
                        context == null -> 300L
                        vanillaActive -> 20L
                        else -> 40L
                    })
                }
            } finally {
                if (context != null && BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.noteHudFreed()
                context = null
            }
        }
    }
    return context
}

private fun SurfaceView.captureSize(): VanillaTouchDiagnostics.SurfaceSize {
    val frame = holder.surfaceFrame
    return VanillaTouchDiagnostics.SurfaceSize(width, height, frame.width(), frame.height())
}

private fun SurfaceView.hudProjection(sw: Int, sh: Int, w: Int, h: Int, vanilla: Boolean): HudCaptureRegion? {
    val viewport = if (vanilla) (this as? XServerViewGL)?.renderer?.getHudCaptureViewport(w, h)?.let {
        StickGeometry.Viewport(it.left, it.top, it.width(), it.height())
    } else null
    return projectHudCapture(sw, sh, w, h, viewport) ?: projectHudCapture(sw, sh, w, h)
}

internal data class HudCaptureRegion(
    val scaleX: Double, val scaleY: Double, val top: Double, val edge: Double,
    val left: Int, val regionTop: Int, val right: Int, val bottom: Int, val rendererViewport: Boolean,
    val viewportSource: String = if (rendererViewport) "renderer_gl" else "centered_surface",
)

internal fun projectHudCapture(
    sw: Int, sh: Int, w: Int, h: Int, viewport: StickGeometry.Viewport? = null,
): HudCaptureRegion? {
    if (sw < 68 || sh < 29 || w <= 0 || h <= 0) return null
    val scale = minOf(w.toDouble() / sw, h.toDouble() / sh)
    val sx = viewport?.let { it.width.toDouble() / sw } ?: scale
    val sy = viewport?.let { it.height.toDouble() / sh } ?: scale
    val edge = viewport?.let { it.left.toDouble() + it.width } ?: (w + sw * scale) / 2
    val top = viewport?.top?.toDouble() ?: (h - sh * scale) / 2
    val regionWidth = (HUD_WIDTH * sx).roundToInt().coerceIn(1, w)
    val regionHeight = (HUD_HEIGHT * sy).roundToInt().coerceIn(1, h)
    val left = ((edge - 120 * sx).roundToInt()).coerceIn(0, w - regionWidth)
    val regionTop = ((top - 19 * sy).roundToInt()).coerceIn(0, h - regionHeight)
    return HudCaptureRegion(sx, sy, top, edge, left, regionTop, left + regionWidth, regionTop + regionHeight, viewport != null)
}

// Cover three crop widths without shrinking the cells or copying the entire screen.
internal const val BAND_WIDTH = 468
internal const val BAND_HEIGHT = 128

internal fun hudBandCandidates(primary: HudCaptureRegion, w: Int, h: Int, contentRight: Int, contentTop: Int, contentWidth: Int = contentRight): List<HudCaptureRegion> {
    val left = (w - BAND_WIDTH * primary.scaleX).roundToInt().coerceIn(0, w - 1)
    val bottom = (BAND_HEIGHT * primary.scaleY).roundToInt().coerceIn(1, h)
    val band = primary.copy(left = left, regionTop = 0, right = w, bottom = bottom)
    fun corner(edge: Int, name: String, top: Int = contentTop) = band.copy(edge = edge.toDouble(),
        top = top.toDouble(), rendererViewport = false, viewportSource = name)
    return listOf(band, corner(w, "surface_right", 0), corner(contentRight, "window_insets"),
        corner(contentWidth, "window_left"), corner((w + contentWidth) / 2, "window_center"),
        corner(w, "window_right")).distinctBy { it.edge to it.top }
}

@Suppress("DEPRECATION") // API 29 system insets, including the cutout even in immersive mode.
private fun SurfaceView.bandCandidates(primary: HudCaptureRegion, w: Int, h: Int): List<HudCaptureRegion> {
    val location = IntArray(2)
    getLocationInWindow(location)
    val insets = rootWindowInsets
    val right = maxOf(insets?.systemWindowInsetRight ?: 0, insets?.displayCutout?.safeInsetRight ?: 0)
    val top = maxOf(insets?.systemWindowInsetTop ?: 0, insets?.displayCutout?.safeInsetTop ?: 0)
    val edge = (rootView.width - right - location[0]).coerceIn(0, width)
    val left = (maxOf(insets?.systemWindowInsetLeft ?: 0, insets?.displayCutout?.safeInsetLeft ?: 0) - location[0]).coerceIn(0, edge)
    val contentWidth = minOf(edge - left, resources.displayMetrics.widthPixels)
    return hudBandCandidates(primary, w, h, (edge * w.toDouble() / width).roundToInt(),
        ((top - location[1]).coerceIn(0, height) * h.toDouble() / height).roundToInt(),
        (contentWidth * w.toDouble() / width).roundToInt())
}

private fun signatureContrast(pixels: IntArray, width: Int, grid: MobileHudGrid): Int = (0..7).sumOf { col ->
    val c = pixels[grid.y.roundToInt() * width + (grid.x + grid.stepX * col).roundToInt()]
    val value = (c and 255) + (c shr 8 and 255) + (c shr 16 and 255)
    if (0xD3 and (1 shl col) != 0) value else -value
}

// D3 is sent least significant bit first. Preserve luminance, not just thresholded bits.
internal fun hudEvidence(pixels: IntArray, width: Int, height: Int, p: HudCaptureRegion): String {
    val values = IntArray(8) { col ->
        val x = ((p.edge - (66 - col * 4) * p.scaleX - p.left) * width / (p.right - p.left)).roundToInt()
        val y = ((p.top + 3 * p.scaleY - p.regionTop) * height / (p.bottom - p.regionTop)).roundToInt()
        if (x !in 0 until width || y !in 0 until height) return "${p.viewportSource}=outside;"
        val c = pixels[y * width + x]
        ((c and 255) + (c shr 8 and 255) + (c shr 16 and 255)) / 3
    }
    return "${p.viewportSource}@${p.edge.roundToInt()},${p.top.roundToInt()},11001011=${values.joinToString(",")},contrast=${values.max() - values.min()};"
}

private class RelayCapture {
    var key: MobileHudCaptureKey? = null
    val crop by lazy { HudBuffer(HudRelay.COLUMNS * 5, HudRelay.ROWS * 5) }
    var wide: HudBuffer? = null
    var stats: VanillaTouchDiagnostics.RelayStats? = null
    var misses = 0
    var nextSearch = 0L
}

private suspend fun SurfaceView.readRelay(
    reader: MobileReader, handler: Handler, server: XServer, key: MobileHudCaptureKey, w: Int, h: Int,
): MobileContext? = with(reader.relay) {
    if (this.key != key) {
        this.key = key
        stats = null
        misses = 0
        nextSearch = 0L
    }
    val start = SystemClock.uptimeMillis()
    val lock = stats?.rect
    if (lock == null && start < nextSearch) return null
    val region = lock?.let { Rect(it.left, it.top, it.right, it.bottom) } ?: Rect(0, 0, w, h)
    val source = if (lock != null) crop else {
        val scale = minOf(1.0, 1920.0 / maxOf(w, h))
        val bw = (w * scale).roundToInt().coerceAtLeast(1)
        val bh = (h * scale).roundToInt().coerceAtLeast(1)
        wide?.takeIf { it.width == bw && it.height == bh } ?: HudBuffer(bw, bh).also { wide = it }
    }
    reader.projection = key.projection.copy(left = region.left, regionTop = region.top,
        right = region.right, bottom = region.bottom, viewportSource = if (lock == null) "relay_search" else "relay_lock")
    val copied = copyHud(reader, handler, key.size, server, key.surface, source, region, true)
    val result = if (copied) {
        val before = SystemClock.uptimeMillis()
        reader.decodeExecuted = true
        withContext(Dispatchers.Default) {
            with(source) {
                buffer.getPixels(pixels, 0, width, 0, 0, width, height)
                if (lock == null) HudRelay.search(pixels, width, height) else HudRelay.locked(pixels, width, height)
            }
        }.also { reader.decodeMs += SystemClock.uptimeMillis() - before }
    } else null
    val failure = if (!copied) "pixel_copy_${reader.pixelCopyResult}" else result?.failure
    if (lock == null) {
        val rect = result?.rect?.let {
            val sx = w.toDouble() / source.width
            val sy = h.toDouble() / source.height
            HudRelay.Box((it.left * sx).roundToInt(), (it.top * sy).roundToInt(),
                (it.right * sx).roundToInt(), (it.bottom * sy).roundToInt())
        }
        val now = SystemClock.uptimeMillis()
        stats = VanillaTouchDiagnostics.RelayStats(rect, (stats?.attempts ?: 0) + 1, now - start, failure)
        if (rect != null) wide = null else nextSearch = now + 800L
    } else {
        misses = if (result?.decoded != null) 0 else misses + 1
        if (misses >= 2) {
            stats = stats?.copy(rect = null, failure = failure)
            nextSearch = 0L
            misses = 0
        } else if (stats?.failure != failure) stats = stats?.copy(failure = failure)
    }
    result?.decoded?.toMobileContext()
}

private suspend fun SurfaceView.readMobile(
    server: XServer, reader: MobileReader, handler: Handler, size: VanillaTouchDiagnostics.SurfaceSize, vanilla: Boolean,
): MobileContext? {
    val useFrame = vanilla && size.frameW > 0 && size.frameH > 0
    val w = if (useFrame) size.frameW else size.viewW
    val h = if (useFrame) size.frameH else size.viewH
    val sw = server.screenInfo.width.toInt()
    val sh = server.screenInfo.height.toInt()
    val primary = hudProjection(sw, sh, w, h, vanilla) ?: return null
    reader.projection = primary
    if (!isAttachedToWindow || !holder.surface.isValid || width <= 0 || height <= 0) {
        reader.invalidateCalibration()
        reader.relay.key = null
        return null
    }
    val surface = holder.surface
    fun stillCurrent() = captureSize() == size && holder.surface === surface && surface.isValid &&
        PluviaApp.xServerView === this &&
        PluviaApp.xServerView?.getxServer() === server && server.screenInfo.width.toInt() == sw &&
        server.screenInfo.height.toInt() == sh && hudProjection(sw, sh, w, h, vanilla) == primary
    if (vanilla) {
        val key = MobileHudCaptureKey(this, surface, size, sw, sh, primary)
        val locked = reader.relay.key == key && reader.relay.stats?.rect != null
        val decoded = readRelay(reader, handler, server, key, w, h)
        if (!stillCurrent()) return null
        // A transient miss must not trigger expensive legacy calibration while locked.
        if (decoded != null || locked) return decoded
    }
    val firstBand = vanilla && reader.preferBand
    for (pass in 0..(if (vanilla) 1 else 0)) {
        val useBand = if (pass == 0) firstBand else !firstBand
        val candidates = if (useBand) bandCandidates(primary, w, h) else listOf(primary)
        val source = if (useBand) reader.band else reader.normal
        reader.projection = candidates.first()
        val decoded = copyAndRead(reader, handler, size, server, surface, source, candidates, vanilla, sw, sh)
        if (!stillCurrent()) {
            reader.invalidateCalibration()
            return null
        }
        if (reader.pixelCopyResult != PixelCopy.SUCCESS) return null
        reader.preferBand = useBand && decoded != null
        if (decoded != null) {
            if (vanilla) reader.relay.nextSearch = SystemClock.uptimeMillis() + 800L
            return decoded
        }
    }
    return null
}

private suspend fun SurfaceView.copyHud(
    reader: MobileReader, handler: Handler, size: VanillaTouchDiagnostics.SurfaceSize, server: XServer,
    surface: Surface, source: HudBuffer, region: Rect, vanilla: Boolean,
): Boolean {
    val copyStartedAt = SystemClock.uptimeMillis()
    reader.pixelCopyExecuted = true
    suspend fun copy() = suspendCancellableCoroutine<Boolean> { continuation ->
        try {
            PixelCopy.request(this, region, source.buffer, { result ->
                if (!continuation.isActive) return@request
                reader.pixelCopyResult = result
                continuation.resume(result == PixelCopy.SUCCESS && size.viewW == width && size.viewH == height &&
                    size == captureSize() && holder.surface === surface && surface.isValid &&
                    PluviaApp.xServerView === this && PluviaApp.xServerView?.getxServer() === server
                )
            }, handler)
        } catch (_: IllegalArgumentException) {
            reader.pixelCopyResult = PixelCopy.ERROR_SOURCE_INVALID
            continuation.resume(false)
        }
    }
    var copied = copy()
    if (vanilla && reader.pixelCopyResult == PixelCopy.ERROR_SOURCE_NO_DATA) {
        reader.evidence = reader.evidence.orEmpty() + "retry=3;"
        delay(16L)
        if (isAttachedToWindow && holder.surface === surface && surface.isValid && captureSize() == size) copied = copy()
    }
    reader.pixelCopyMs += SystemClock.uptimeMillis() - copyStartedAt
    if (!copied) reader.invalidateCalibration()
    return copied
}

private suspend fun SurfaceView.copyAndRead(
    reader: MobileReader, handler: Handler, size: VanillaTouchDiagnostics.SurfaceSize, server: XServer,
    surface: Surface, source: HudBuffer, candidates: List<HudCaptureRegion>, vanilla: Boolean, sw: Int, sh: Int,
): MobileContext? {
    val projection = candidates.first()
    val region = Rect(projection.left, projection.regionTop, projection.right, projection.bottom)
    if (!copyHud(reader, handler, size, server, surface, source, region, vanilla)) return null
    val key = MobileHudCaptureKey(this, surface, size, sw, sh, projection)
    val decodeStartedAt = SystemClock.uptimeMillis()
    reader.decodeExecuted = true
    var decoded = withContext(Dispatchers.Default) { reader.read(source, vanilla, sw, sh, candidates, key) }
    reader.decodeMs += SystemClock.uptimeMillis() - decodeStartedAt
    if (decoded == null && vanilla) {
        // Keep the last HUD visible while this capture is calibrated.
        // The worker is awaited before any further PixelCopy can reuse the reader's pixels.
        reader.calibrationExecuted = true
        val calibrationStartedAt = SystemClock.uptimeMillis()
        decoded = withContext(Dispatchers.Default) { reader.calibrate(source, candidates) }
        reader.calibrateMs += SystemClock.uptimeMillis() - calibrationStartedAt
    }
    return decoded
}
