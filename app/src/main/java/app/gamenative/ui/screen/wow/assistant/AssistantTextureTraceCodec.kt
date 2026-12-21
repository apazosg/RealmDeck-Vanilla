package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap

/** Wire format shared with the RealmDeckBridge Lua texture marker. */
internal object AssistantTextureTraceCodec {
    const val CELL_COUNT = 56
    const val MARKER_WIDTH_FRACTION = 0.42f
    const val MARKER_HEIGHT_FRACTION = 0.025f

    data class Marker(val noncePrefix: Long, val stages: Int)

    fun encode(noncePrefix: Long, stages: Int): BooleanArray {
        val bytes = byteArrayOf(
            0xD3.toByte(),
            (noncePrefix ushr 24).toByte(), (noncePrefix ushr 16).toByte(),
            (noncePrefix ushr 8).toByte(), noncePrefix.toByte(),
            stages.toByte(),
        )
        var checksum = 0x5A
        bytes.forEach { checksum = checksum xor (it.toInt() and 0xff) }
        val all = bytes + checksum.toByte()
        return BooleanArray(CELL_COUNT) { index ->
            (all[index / 8].toInt() and (1 shl (7 - index % 8))) != 0
        }
    }

    fun decode(bitmap: Bitmap): Marker? {
        if (bitmap.width < CELL_COUNT || bitmap.height < 1) return null
        val row = bitmap.height / 2
        val colors = IntArray(bitmap.width)
        bitmap.getPixels(colors, 0, bitmap.width, 0, row, bitmap.width, 1)
        val bits = BooleanArray(CELL_COUNT) { index ->
            val x = ((index + 0.5) * bitmap.width / CELL_COUNT).toInt().coerceIn(0, bitmap.width - 1)
            val color = colors[x]
            val r = (color ushr 16) and 0xff
            val g = (color ushr 8) and 0xff
            val b = color and 0xff
            r + g + b > 3 * 127
        }
        val bytes = ByteArray(7)
        bits.forEachIndexed { index, set -> if (set) bytes[index / 8] = (bytes[index / 8].toInt() or (1 shl (7 - index % 8))).toByte() }
        if ((bytes[0].toInt() and 0xff) != 0xD3) return null
        var checksum = 0x5A
        for (index in 0..5) checksum = checksum xor (bytes[index].toInt() and 0xff)
        if ((bytes[6].toInt() and 0xff) != checksum) return null
        val nonce = ((bytes[1].toLong() and 0xff) shl 24) or
            ((bytes[2].toLong() and 0xff) shl 16) or
            ((bytes[3].toLong() and 0xff) shl 8) or (bytes[4].toLong() and 0xff)
        return Marker(nonce, bytes[5].toInt() and 0xff)
    }
}
