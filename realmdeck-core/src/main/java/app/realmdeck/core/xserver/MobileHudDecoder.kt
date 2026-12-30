package app.realmdeck.core.xserver

data class MobileHudBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

data class DecodedMobileHud(
    val enabled: Boolean,
    val panel: Boolean,
    val bags: Boolean,
    val typing: Boolean,
    val interact: Boolean,
    val editing: Boolean,
    val dragging: Boolean,
    val pad: Boolean,
    val panelRight: Float,
    val stickX: Float,
    val stickY: Float,
    val stickSize: Float,
    val opacity: Float,
    val profile: Int,
    val reload: Boolean,
    val jumpX: Float,
    val jumpY: Float,
    val jumpSize: Float,
    val autoLoot: Boolean,
    val wheelBounds: MobileHudBounds? = null,
    val settingsBounds: MobileHudBounds? = null,
    val pointerWorld: Boolean = false,
    val pointerX: Float = 0f,
    val pointerY: Float = 0f,
    val pointerSequence: Int = -1,
)

enum class MobileHudDecodeFailure { none, signature, profile, missingControl, other }

class MobileHudDecodeResult internal constructor(
    val decoded: DecodedMobileHud?,
    val failure: MobileHudDecodeFailure,
)

object MobileHudDecoder {
    private val signatureFailure = MobileHudDecodeResult(null, MobileHudDecodeFailure.signature)
    private val profileFailure = MobileHudDecodeResult(null, MobileHudDecodeFailure.profile)
    private val missingControlFailure = MobileHudDecodeResult(null, MobileHudDecodeFailure.missingControl)

    // 13 x 7 monochrome cells (13 x 11 for Vanilla), 4 source pixels per side, LSB first.
    fun decode(pixel: (Int, Int) -> Int): DecodedMobileHud? {
        return decodeCore(pixel).decoded
    }

    /** Decodes once and reports why a rejected HUD candidate failed. Rejections reuse singleton results. */
    fun decodeDetailed(pixel: (Int, Int) -> Int): MobileHudDecodeResult = decodeCore(pixel)

    private fun decodeCore(pixel: (Int, Int) -> Int): MobileHudDecodeResult {
        var bits = 0L
        for (i in 0..64) {
            val rgb = pixel(i % 13, i / 13)
            val sum = (rgb and 255) + (rgb shr 8 and 255) + (rgb shr 16 and 255)
            if (sum in 180..585) return signatureFailure
            val on = sum > 585
            if (i == 64) {
                if (on != (bits.countOneBits() % 2 == 1)) return signatureFailure
            } else if (on) bits = bits or (1L shl i)
            if (i == 7 && bits != 0xD3L) return signatureFailure
        }
        val profile = (bits ushr 56 and 63L).toInt()
        if (profile !in 1..2 && profile != 4) return profileFailure
        val jump = decodeControl(5, pixel)
        val base = mobileValues(bits, profile, jump).copy(autoLoot = bits and (1L shl 62) != 0L)
        if (profile != 4) return MobileHudDecodeResult(base, MobileHudDecodeFailure.none)
        val stick = decodeControl(7, pixel)
        val settings = decodeControl(9, pixel)
        if (jump == 0 || stick == 0 || settings == 0) return missingControlFailure
        val x = controlFraction(settings, 0)
        val y = controlFraction(settings, 8)
        val radius = controlFraction(settings, 16) / 2f
        // Touch.lua reports a percentage of the wheel's base scale, not its absolute scale.
        val scale = 1.86f * base.stickSize * 255f / 100f
        val decoded = base.copy(
            wheelBounds = MobileHudBounds(
                base.stickX - (162f * scale + 3f) / 1440f, base.stickY - (162f * scale + 2f) / 664f,
                base.stickX + (75f * scale + 3f) / 1440f, base.stickY + (73f * scale + 2f) / 664f,
            ),
            stickX = controlFraction(stick, 0), stickY = controlFraction(stick, 8), stickSize = controlFraction(stick, 16),
            settingsBounds = MobileHudBounds(
                x - (radius * 664 + 4) / 1440, y - radius - 3f / 664,
                x + (radius * 664 + 4) / 1440, y + radius + 3f / 664,
            ),
            pointerWorld = decodePointer(pixel)?.let { it and 1 != 0 } ?: false,
            pointerX = decodePointer(pixel)?.let { (it ushr 1 and 255) / 255f } ?: 0f,
            pointerY = decodePointer(pixel)?.let { (it ushr 9 and 255) / 255f } ?: 0f,
            pointerSequence = decodePointer(pixel)?.let { (it ushr 17 and 63) } ?: -1,
        )
        return MobileHudDecodeResult(decoded, MobileHudDecodeFailure.none)
    }

    private fun controlFraction(value: Int, shift: Int) = (value ushr shift and 255) / 255f

    private inline fun decodeControl(row: Int, pixel: (Int, Int) -> Int): Int {
        var value = 0
        for (i in 0..25) {
            val rgb = pixel(i % 13, row + i / 13)
            val sum = (rgb and 255) + (rgb shr 8 and 255) + (rgb shr 16 and 255)
            if (sum in 180..585) return 0
            if (sum > 585) value = value or (1 shl i)
        }
        return if (value and (1 shl 24) != 0 && value.countOneBits() % 2 == 0) value else 0
    }

    private inline fun decodePointer(pixel: (Int, Int) -> Int): Int? {
        val first = 143
        var value = 0
        var parity = 0
        for (i in 0..24) {
            val rgb = pixel((first + i) % 13, (first + i) / 13)
            val sum = (rgb and 255) + (rgb shr 8 and 255) + (rgb shr 16 and 255)
            if (sum in 180..585) return null
            val on = sum > 585
            if (i < 24 && on) { value = value or (1 shl i); parity++ }
            if (i == 24 && on != (parity % 2 == 1)) return null
        }
        if (value and (1 shl 23) == 0) return null
        return value and 0x7fffff
    }

    private fun mobileValues(bits: Long, profile: Int, jump: Int): DecodedMobileHud {
        fun flag(i: Int) = bits and (1L shl i) != 0L
        fun fraction(i: Int) = (bits ushr i and 255L) / 255f
        return DecodedMobileHud(
            flag(8), flag(9), flag(10), flag(11), flag(12), flag(13), flag(14), flag(15),
            fraction(16), fraction(24), fraction(32), fraction(40), fraction(48), profile, flag(63),
            (jump and 255) / 255f, (jump ushr 8 and 255) / 255f, (jump ushr 16 and 255) / 255f,
            autoLoot = false,
        )
    }
}
