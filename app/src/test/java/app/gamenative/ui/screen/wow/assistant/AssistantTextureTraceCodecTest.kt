package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AssistantTextureTraceCodecTest {
    @Test
    fun decodesLuaMarkerAcrossRepeatedFramesAndRejectsBadChecksum() {
        val nonce = 0x1234abcdL
        val encoded = AssistantTextureTraceCodec.encode(nonce, 0xaf)
        // Two identical rendered frames model the Lua marker remaining visible as stages accumulate.
        repeat(2) {
            val bitmap = bitmap(encoded)
            val marker = AssistantTextureTraceCodec.decode(bitmap)
            assertEquals(nonce, marker?.noncePrefix)
            assertEquals(0xaf, marker?.stages)
            bitmap.recycle()
        }
        val corrupt = encoded.copyOf().also { it[it.lastIndex] = !it.last() }
        assertNull(AssistantTextureTraceCodec.decode(bitmap(corrupt)))
    }

    private fun bitmap(bits: BooleanArray): Bitmap {
        val scale = 10
        val image = Bitmap.createBitmap(bits.size * scale, 8, Bitmap.Config.ARGB_8888)
        bits.forEachIndexed { index, bit ->
            val color = if (bit) 0xffffffff.toInt() else 0xff000000.toInt()
            for (x in index * scale until (index + 1) * scale) {
                for (y in 0 until image.height) image.setPixel(x, y, color)
            }
        }
        return image
    }
}
