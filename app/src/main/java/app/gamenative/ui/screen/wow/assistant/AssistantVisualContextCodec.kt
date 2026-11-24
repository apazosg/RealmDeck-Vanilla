package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Decoder for the WoW addon's RDC pixel frame. */
internal object AssistantVisualContextCodec {
    const val GRID_WIDTH = 72
    const val GRID_HEIGHT = 24
    private const val INTERIOR_WIDTH = GRID_WIDTH - 2
    private const val INTERIOR_HEIGHT = GRID_HEIGHT - 2
    private const val MAX_JSON_BYTES = 563
    private val positionFields = setOf("mapId", "x", "y")
    private val allowedFields = setOf("name", "class", "race", "specialization", "level", "zone", "subzone") + positionFields

    data class Frame(val session: Long, val heartbeat: Int, val snapshot: JSONObject)

    fun decode(bitmap: Bitmap): Frame? {
        if (bitmap.width < GRID_WIDTH || bitmap.height < GRID_HEIGHT) return null
        val bits = BooleanArray(INTERIOR_WIDTH * INTERIOR_HEIGHT * 3)
        var bitIndex = 0
        for (y in 0 until GRID_HEIGHT) {
            for (x in 0 until GRID_WIDTH) {
                val rgb = sample(bitmap, x, y) ?: return null
                if (x in 1 until GRID_WIDTH - 1 && y in 1 until GRID_HEIGHT - 1) {
                    for (shift in 2 downTo 0) bits[bitIndex++] = rgb and (1 shl shift) != 0
                }
            }
        }

        val bytes = ByteArray(bits.size / 8)
        for (index in 0 until bytes.size * 8) {
            if (bits[index]) bytes[index / 8] = (bytes[index / 8].toInt() or (1 shl (7 - index % 8))).toByte()
        }
        if (bytes.size < 14 || bytes[0] != 'R'.code.toByte() || bytes[1] != 'D'.code.toByte() ||
            bytes[2] != 'C'.code.toByte() || (bytes[3].toInt() and 0xff) != 1
        ) return null

        val session = readUnsigned(bytes, 4, 4)
        val heartbeat = readUnsigned(bytes, 8, 2).toInt()
        val jsonLength = readUnsigned(bytes, 10, 2).toInt()
        val frameLength = 12 + jsonLength + 2
        if (session == 0L || jsonLength !in 1..MAX_JSON_BYTES || frameLength > bytes.size) return null
        // Unused grid bits are black padding, including unused bytes after the frame.
        for (index in frameLength * 8 until bits.size) if (bits[index]) return null

        var sum1 = 0
        var sum2 = 0
        for (index in 0 until frameLength - 2) {
            sum1 = (sum1 + (bytes[index].toInt() and 0xff)) % 255
            sum2 = (sum2 + sum1) % 255
        }
        if ((bytes[frameLength - 2].toInt() and 0xff) != sum2 ||
            (bytes[frameLength - 1].toInt() and 0xff) != sum1
        ) return null

        val snapshot = run {
            val payload = bytes.copyOfRange(12, 12 + jsonLength)
            val jsonText = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(payload)).toString()
            } catch (_: Exception) {
                return null
            }
            try {
                JSONObject(jsonText)
            } catch (_: JSONException) {
                return null
            }
        }
        if (!validSnapshot(snapshot)) return null
        return Frame(session, heartbeat, snapshot)
    }

    private fun sample(bitmap: Bitmap, cellX: Int, cellY: Int): Int? {
        val x = ((cellX + 0.5) * bitmap.width / GRID_WIDTH).toInt().coerceIn(0, bitmap.width - 1)
        val y = ((cellY + 0.5) * bitmap.height / GRID_HEIGHT).toInt().coerceIn(0, bitmap.height - 1)
        val color = bitmap.getPixel(x, y)
        val red = color ushr 16 and 0xff
        val green = color ushr 8 and 0xff
        val blue = color and 0xff
        if (!highContrast(red) || !highContrast(green) || !highContrast(blue)) return null
        val value = (if (red >= 128) 4 else 0) or (if (green >= 128) 2 else 0) or (if (blue >= 128) 1 else 0)
        if (cellX == 0 || cellX == GRID_WIDTH - 1 || cellY == 0 || cellY == GRID_HEIGHT - 1) {
            val expected = when {
                cellX == 0 && cellY == 0 -> 1
                cellX == GRID_WIDTH - 1 && cellY == 0 -> 2
                cellX == 0 && cellY == GRID_HEIGHT - 1 -> 4
                cellX == GRID_WIDTH - 1 && cellY == GRID_HEIGHT - 1 -> 6
                else -> 7
            }
            if (value != expected) return null
        }
        return value
    }

    private fun highContrast(channel: Int): Boolean = channel <= 79 || channel >= 176

    private fun validSnapshot(json: JSONObject): Boolean {
        if ((json.opt("name") as? String).isNullOrBlank()) return false
        if (positionFields.any(json::has) && !positionFields.all(json::has)) return false
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowedFields || json.isNull(key)) return false
            val value = json.opt(key)
            val valid = when (key) {
                "level" -> value is Number && value.toDouble() % 1.0 == 0.0 && value.toInt() >= 0
                "mapId" -> value is Number && value.toDouble() in 1.0..Int.MAX_VALUE.toDouble() && value.toDouble() % 1.0 == 0.0
                "x", "y" -> value is Number && value.toDouble() in 0.0..100.0
                else -> value is String
            }
            if (!valid) return false
        }
        return true
    }

    private fun readUnsigned(bytes: ByteArray, offset: Int, count: Int): Long {
        var value = 0L
        for (index in offset until offset + count) value = (value shl 8) or (bytes[index].toLong() and 0xff)
        return value
    }
}
