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
internal const val HUD_EXPIRY_MS = 250L

private class MobileReader {
    private val width = HUD_WIDTH
    private val height = HUD_HEIGHT
    val buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(width * height)
    private var lastCalibration: MobileHudGrid? = null
    private var captureKey: MobileHudCaptureKey? = null
    var lastDecodeFailure = MobileHudDecodeFailure.none
        private set
    var pixelCopyResult: Int? = null
    var projection: HudCaptureRegion? = null

    fun resetCapture() {
        lastDecodeFailure = MobileHudDecodeFailure.none
        pixelCopyResult = null
        projection = null
    }

    fun invalidateCalibration() { lastCalibration = null }

    fun read(vanilla: Boolean, sw: Int, sh: Int, projection: HudCaptureRegion, newCaptureKey: MobileHudCaptureKey): MobileContext? {
        buffer.getPixels(pixels, 0, width, 0, 0, width, height)
        if (captureKey != newCaptureKey) {
            lastCalibration = null
            captureKey = newCaptureKey
        }
        val result = decodeMobileHudPixels(pixels, width, height, vanilla, sw, sh, projection, lastCalibration)
        lastDecodeFailure = result.failure
        lastCalibration = result.grid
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
)

/** Android-free pixel reader used by PixelCopy and focused JVM coverage. */
internal fun decodeMobileHudPixels(
    pixels: IntArray, width: Int, height: Int, vanilla: Boolean, sw: Int, sh: Int,
    projection: HudCaptureRegion,
    previous: MobileHudGrid? = null,
): MobileHudPixelResult {
    var failure = MobileHudDecodeFailure.none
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
        if (!signature(centerX, centerY, stepX, stepY)) {
            if (failure == MobileHudDecodeFailure.none) failure = MobileHudDecodeFailure.signature
            return null
        }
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
    val projectedY = ((projection.top + projection.scaleY - projection.regionTop) * bufferScaleY).toFloat()
    fun tryProjectedGrid(horizontalScale: Float): MobileHudPixelResult? {
        val pitchX = stepX * horizontalScale
        val projectedX = ((projection.edge - 66 * projection.scaleX * horizontalScale - projection.left) * bufferScaleX).toFloat()
        sample(projectedX, projectedY, pitchX, stepY)?.let { return it }
        for (dy in -2..2) for (dx in -2..2) {
            sample(projectedX + dx, projectedY + dy, pitchX, stepY)?.let { return it }
        }
        return null
    }
    val squeeze = if (vanilla && sh > 0) minOf(1f, 0.75f * sw / sh) else 1f
    if (squeeze < 1f) {
        for (centerY in 0..4) for (centerX in 0..4) {
            sample(centerX.toFloat(), centerY.toFloat(), stepX * squeeze, stepY)?.let { return it }
        }
        tryProjectedGrid(squeeze)?.let { return it }
    }
    if (vanilla || (HUD_WIDTH * projection.scaleX).roundToInt() > regionWidth ||
        (HUD_HEIGHT * projection.scaleY).roundToInt() > regionHeight) {
        tryProjectedGrid(1f)?.let { return it }
    }

    // Keep the original ordered square-pitch fallback, but search its complete valid area.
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

@Composable
internal fun rememberMobileContext(server: XServer?, diagnostics: VanillaTouchDiagnostics? = null): MobileContext? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var context by remember(server) { mutableStateOf<MobileContext?>(null) }
    LaunchedEffect(server, lifecycle, diagnostics) {
        if (server == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val reader = MobileReader()
            val handler = Handler(Looper.getMainLooper())
            var seen = 0L
            try {
                while (true) {
                    val view = PluviaApp.xServerView?.takeIf { it.getxServer() === server } as? SurfaceView
                    reader.resetCapture()
                    val surface = view?.captureSize()
                    val sample = if (view != null && surface != null) view.readMobile(server, reader, handler, surface, BuildConfig.VANILLA_CLIENT) else null
                    val now = SystemClock.uptimeMillis()
                    diagnostics?.observe(VanillaTouchDiagnostics.Sample(surface, server.screenInfo.width.toInt(),
                        server.screenInfo.height.toInt(), reader.projection, reader.pixelCopyResult,
                        if (sample != null) MobileHudDecodeFailure.none else reader.lastDecodeFailure), sample, context, now)
                    if (sample != null) {
                        AssistantWorldState.observeMobileHud(server)
                        seen = now
                        context = sample.copy(pointerSampleTimeMs = now)
                    } else if (now - seen > HUD_EXPIRY_MS) {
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

private suspend fun SurfaceView.readMobile(
    server: XServer, reader: MobileReader, handler: Handler, size: VanillaTouchDiagnostics.SurfaceSize, vanilla: Boolean,
): MobileContext? {
    val useFrame = vanilla && size.frameW > 0 && size.frameH > 0
    val w = if (useFrame) size.frameW else size.viewW
    val h = if (useFrame) size.frameH else size.viewH
    val sw = server.screenInfo.width.toInt()
    val sh = server.screenInfo.height.toInt()
    val projection = hudProjection(sw, sh, w, h, vanilla) ?: return null
    reader.projection = projection
    if (!isAttachedToWindow || !holder.surface.isValid) {
        reader.invalidateCalibration()
        return null
    }
    val surface = holder.surface
    val region = Rect(projection.left, projection.regionTop, projection.right, projection.bottom)
    val copied = suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(this, region, reader.buffer, { result ->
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
    if (!copied) {
        reader.invalidateCalibration()
        return null
    }
    val key = MobileHudCaptureKey(this, surface, size, sw, sh, projection)
    val decoded = withContext(Dispatchers.Default) { reader.read(vanilla, sw, sh, projection, key) }
    val currentSize = captureSize()
    val currentProjection = hudProjection(server.screenInfo.width.toInt(), server.screenInfo.height.toInt(),
        if (vanilla && currentSize.frameW > 0 && currentSize.frameH > 0) currentSize.frameW else currentSize.viewW,
        if (vanilla && currentSize.frameW > 0 && currentSize.frameH > 0) currentSize.frameH else currentSize.viewH, vanilla)
    if (currentSize != size || holder.surface !== surface || !holder.surface.isValid ||
        PluviaApp.xServerView !== this || PluviaApp.xServerView?.getxServer() !== server ||
        server.screenInfo.width.toInt() != sw || server.screenInfo.height.toInt() != sh || currentProjection != projection) {
        reader.invalidateCalibration()
        return null
    }
    return decoded
}
