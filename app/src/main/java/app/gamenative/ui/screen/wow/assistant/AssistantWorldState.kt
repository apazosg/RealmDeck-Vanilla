package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gamenative.PluviaApp
import app.gamenative.Diagnostics
import com.winlator.xserver.XServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import java.util.UUID

@Composable
internal fun rememberAssistantWorldState(xServer: XServer?): Boolean {
    val inWorld by AssistantWorldState.values.collectAsState()
    return xServer != null && inWorld
}

@Composable
internal fun rememberAssistantWorldMarker(xServer: XServer): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    val markedServer by AssistantWorldState.markedServer.collectAsState()
    LaunchedEffect(xServer, lifecycle) {
        val owner = UUID.randomUUID().toString()
        try {
            while (true) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    val token = Diagnostics.worldProbeToken()
                    val found = AssistantWorldState.sample(xServer, includeChannel = false) { true } ?: false
                    AssistantWorldState.updateMarker(xServer, found)
                    if (token != null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        PluviaApp.xServerView?.getxServer() === xServer) {
                        Diagnostics.onWorldMarkerObserved(context, token, owner, found)
                    }
                }
                delay(5_000L)
            }
        } finally {
            AssistantWorldState.updateMarker(xServer, false)
            Diagnostics.closeWorldProbe(owner)
        }
    }
    return markedServer === xServer
}

internal suspend fun assistantGeneralChannel(xServer: XServer): Int? = AssistantWorldState.sample(xServer, true) { pixel ->
    val high = rgbSymbol(pixel(-1, 0)) ?: return@sample null
    val low = rgbSymbol(pixel(-1, 1)) ?: return@sample null
    (8 * high + low).takeIf { it > 0 }
}

internal fun resetAssistantWorldState() = AssistantWorldState.reset()
internal fun updateAssistantWorldState(inWorld: Boolean) = AssistantWorldState.update(inWorld)

internal object AssistantWorldState {
    private val mutableValues = MutableStateFlow(false)
    val values = mutableValues.asStateFlow()
    private val mutableMarkedServer = MutableStateFlow<XServer?>(null)
    val markedServer = mutableMarkedServer.asStateFlow()

    fun updateMarker(xServer: XServer, found: Boolean) {
        if (found) mutableMarkedServer.value = xServer
        else mutableMarkedServer.compareAndSet(xServer, null)
    }

    private var hudServer: XServer? = null
    private var hudSeenMs = 0L

    @Synchronized
    fun observeMobileHud(server: XServer) {
        hudServer = server
        hudSeenMs = SystemClock.elapsedRealtime()
    }

    @Synchronized
    fun isInWorld(): Boolean {
        if (values.value) return true
        val server = PluviaApp.xServerView?.getxServer() ?: return false
        return markedServer.value === server ||
            (hudServer === server && SystemClock.elapsedRealtime() - hudSeenMs < 5_000L)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastUpdateMs = 0L
    private val expireWorldState = Runnable {
        synchronized(this) {
            if (SystemClock.elapsedRealtime() - lastUpdateMs >= WORLD_STATE_TIMEOUT_MS) {
                mutableValues.value = false
            }
        }
    }

    @Synchronized
    fun reset() {
        handler.removeCallbacks(expireWorldState)
        hudServer = null
        mutableValues.value = false
    }

    @Synchronized
    fun update(value: Boolean) {
        handler.removeCallbacks(expireWorldState)
        mutableValues.value = value
        if (value) {
            lastUpdateMs = SystemClock.elapsedRealtime()
            handler.postDelayed(expireWorldState, WORLD_STATE_TIMEOUT_MS)
        }
    }

    private const val WORLD_STATE_TIMEOUT_MS = 15_000L

    private const val MARKER_SIZE = 9
    private val expected = intArrayOf(
        0xFF0000, 0x00FF00, 0x0000FF,
        0xFFFF00, 0x00FFFF, 0xFF00FF,
        0xFFFFFF, 0x000000, 0xFF8000,
    )

    suspend fun <T> sample(xServer: XServer?, includeChannel: Boolean, read: ((Int, Int) -> Int) -> T): T? {
        val surface = PluviaApp.xServerView as? SurfaceView ?: return null
        if (PluviaApp.xServerView?.getxServer() !== xServer || !usable(surface)) return null
        val width = surface.width
        val height = surface.height
        val screenInfo = xServer?.screenInfo ?: return null
        val screenWidth = screenInfo.width.toInt()
        val screenHeight = screenInfo.height.toInt()
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val sourceLeft = screenWidth - 1 - MARKER_SIZE
        val sourceTop = 1
        val scale = minOf(width.toDouble() / screenWidth, height.toDouble() / screenHeight)
        val viewportLeft = (width - screenWidth * scale) * 0.5
        val viewportTop = (height - screenHeight * scale) * 0.5
        val left = floor(viewportLeft + (sourceLeft - if (includeChannel) 3 else 0) * scale).toInt()
        val top = floor(viewportTop + sourceTop * scale).toInt()
        val right = ceil(viewportLeft + (sourceLeft + MARKER_SIZE) * scale).toInt()
        val bottom = ceil(viewportTop + (sourceTop + MARKER_SIZE) * scale).toInt()
        val rect = Rect(left, top, right, bottom)
        if (rect.width() < 3 || rect.height() < 3) return null
        val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        return suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(surface, rect, bitmap, { status ->
                    if (!continuation.isActive) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        return@request
                    }
                    val result = try {
                        if (status != PixelCopy.SUCCESS || !usable(surface) || surface.width != width || surface.height != height ||
                            PluviaApp.xServerView?.getxServer() !== xServer
                        ) null else {
                            val pixel = { column: Int, row: Int ->
                                val x = floor(viewportLeft + (sourceLeft + (column + 0.5) * 3) * scale - left).toInt()
                                val y = floor(viewportTop + (sourceTop + (row + 0.5) * 3) * scale - top).toInt()
                                bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), y.coerceIn(0, bitmap.height - 1))
                            }
                            if (expected.indices.all { matchesColor(pixel(it % 3, it / 3), expected[it]) }) read(pixel) else null
                        }
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    if (continuation.isActive) continuation.resume(result)
                }, Handler(Looper.getMainLooper()))
            } catch (_: Exception) {
                if (!bitmap.isRecycled) bitmap.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private fun matchesColor(actual: Int, expected: Int): Boolean {
        for (shift in intArrayOf(16, 8, 0)) {
            val a = actual shr shift and 0xFF
            val e = expected shr shift and 0xFF
            if (kotlin.math.abs(a - e) > 40) return false
        }
        return true
    }

    private fun usable(surface: SurfaceView): Boolean =
        PluviaApp.xServerView === surface && surface.isAttachedToWindow && surface.holder.surface.isValid &&
            surface.width > 0 && surface.height > 0
}
