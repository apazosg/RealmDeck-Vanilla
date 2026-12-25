package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import app.gamenative.PluviaApp
import com.winlator.xserver.XServer
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine

private const val WIDTH = 72
private const val HEIGHT = 24

private const val CONTACT_TIMEOUT_MS = 30_000L

internal class AssistantChatReadException : Exception()

internal suspend fun assistantChatDirectory(xServer: XServer): AssistantChatDirectory =
    collectAssistantChatDirectory(xServer, "done") {
        AssistantGameInput.requestVisualContext(xServer)
        true
    }

internal suspend fun assistantChatContacts(xServer: XServer): List<AssistantChatContact> =
    assistantChatDirectory(xServer).contacts

internal suspend fun assistantFindChatContacts(
    xServer: XServer,
    start: suspend () -> Boolean,
): List<AssistantChatContact> = collectAssistantChatDirectory(xServer, "who-done", start).contacts

private suspend fun collectAssistantChatDirectory(
    xServer: XServer,
    terminator: String,
    start: suspend () -> Boolean,
): AssistantChatDirectory {
    val initialSequence = readChat(xServer)?.first
    if (!start()) throw AssistantChatReadException()
    val deadline = android.os.SystemClock.elapsedRealtime() + CONTACT_TIMEOUT_MS
    var lastSequence = initialSequence
    var inSnapshot = false
    var firstRead = true
    val contacts = mutableListOf<AssistantChatContact>()
    val channels = linkedMapOf<Int, String>()
    val who = terminator == "who-done"
    val begin = if (who) "\u0001who-begin" else "\u0001begin"
    val allowedSources = if (who) setOf("who") else setOf("friend", "guild", "group", "nearby", "target", "recent")
    while (currentCoroutineContext().isActive && android.os.SystemClock.elapsedRealtime() < deadline) {
        if (!firstRead) delay(80)
        firstRead = false
        val (sequence, message) = readChat(xServer) ?: continue
        if (sequence == lastSequence) continue
        if (inSnapshot && sequence != lastSequence!! % 65535 + 1) throw AssistantChatReadException()
        lastSequence = sequence
        if (message == begin) {
            inSnapshot = true
            contacts.clear()
            channels.clear()
            continue
        }
        if (!inSnapshot || !message.startsWith('\u0001')) continue
        val lines = message.drop(1).split('\n')
        if (lines.any { it == terminator }) {
            return AssistantChatDirectory(channels, mergeAssistantChatContacts(contacts))
        }
        for (line in lines) {
            val fields = line.split('\t', limit = 3)
            if (!who && fields.size == 3 && fields[0] == "channel") {
                val id = fields[1].toIntOrNull()
                if (id == null || id !in 1..10 || fields[2].isBlank()) throw AssistantChatReadException()
                channels[id] = fields[2]
                continue
            }
            if (fields.size != 3 || fields[0] !in allowedSources || fields[1].isBlank()) throw AssistantChatReadException()
            val online = when (fields[2]) { "1" -> true; "0" -> false; "" -> null; else -> throw AssistantChatReadException() }
            contacts += AssistantChatContact(fields[1], fields[0], online)
        }
    }
    throw AssistantChatReadException()
}

private suspend fun readChat(xServer: XServer): Pair<Int, String>? {
    val view = PluviaApp.xServerView ?: return null
    val surface = view as? SurfaceView ?: return null
    if (view.getxServer() !== xServer || !surface.isAttachedToWindow || !surface.holder.surface.isValid) return null
    val width = surface.width
    val height = surface.height
    val gameWidth = xServer.screenInfo.width.toInt()
    val gameHeight = xServer.screenInfo.height.toInt()
    if (width <= 0 || height <= 0 || gameWidth <= 0 || gameHeight <= 0) return null
    val scale = minOf(width.toDouble() / gameWidth, height.toDouble() / gameHeight)
    val viewportWidth = gameWidth * scale
    val viewportHeight = gameHeight * scale
    // Match the original context raster and the anchor in AssistantChatWorld.lua.
    val rasterWidth = viewportWidth * 0.36
    val rasterHeight = viewportHeight * 0.105
    if (rasterWidth < WIDTH || rasterHeight < HEIGHT) return null
    val originX = (width - viewportWidth) / 2 + viewportWidth * 0.32
    val originY = (height - viewportHeight) / 2 + viewportHeight * 0.034
    val rect = Rect(
        floor(originX).toInt(),
        floor(originY).toInt(),
        ceil(originX + rasterWidth).toInt(),
        ceil(originY + rasterHeight).toInt(),
    )
    val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(surface, rect, bitmap, { status ->
                try {
                    if (continuation.isActive) {
                        val packet = if (status == PixelCopy.SUCCESS && view === PluviaApp.xServerView && surface.width == width && surface.height == height) {
                            decodeAssistantChat { col, row ->
                                val x = floor(originX + (col + 0.5) * rasterWidth / WIDTH).toInt() - rect.left
                                val y = floor(originY + (row + 0.5) * rasterHeight / HEIGHT).toInt() - rect.top
                                rgbSymbol(bitmap.getPixel(x, y))
                            }
                        } else null
                        continuation.resume(packet)
                    }
                } finally {
                    bitmap.recycle()
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            if (continuation.isActive) continuation.resume(null)
        }
    }
}

internal fun decodeAssistantChat(symbolAt: (Int, Int) -> Int?): Pair<Int, String>? {
    if (symbolAt(0, 0) != 1 || symbolAt(WIDTH - 1, 0) != 2 ||
        symbolAt(0, HEIGHT - 1) != 4 || symbolAt(WIDTH - 1, HEIGHT - 1) != 6
    ) return null
    val bytes = ByteArray((WIDTH - 2) * (HEIGHT - 2) * 3 / 8)
    var n = 0
    var limit = 8
    fun unsigned(index: Int) = bytes[index].toInt() and 255
    for (y in 1 until HEIGHT - 1) for (x in 1 until WIDTH - 1) {
        val symbol = symbolAt(x, y) ?: return null
        for (shift in 2 downTo 0) {
            bytes[n / 8] = (bytes[n / 8].toInt() or ((symbol shr shift and 1) shl (7 - n % 8))).toByte()
            n++
            if (n == 64) {
                if (unsigned(0) != 'R'.code || unsigned(1) != 'D'.code || unsigned(2) != 'H'.code || unsigned(3) != 1) return null
                limit = 10 + unsigned(6) * 256 + unsigned(7)
                if (limit !in 11..bytes.size) return null
            }
            if (n == limit * 8 && n > 64) {
                var a = 0
                var b = 0
                for (i in 0 until limit - 2) {
                    a = (a + unsigned(i)) % 255
                    b = (b + a) % 255
                }
                if (unsigned(limit - 2) != b || unsigned(limit - 1) != a) return null
                return (unsigned(4) * 256 + unsigned(5)) to bytes.decodeToString(8, limit - 2)
            }
        }
    }
    return null
}

internal fun rgbSymbol(color: Int): Int? {
    var value = 0
    for (shift in 16 downTo 0 step 8) {
        val component = color shr shift and 255
        if (component in 80..175) return null
        value = (value shl 1) or (if (component >= 176) 1 else 0)
    }
    return value
}
