package app.gamenative.ui.screen.wow

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class ClassicForeverLoginFormHdTest {
    private data class Palette(val background: Int, val gold: Int, val blue: Int, val button: Int)
    private val hd = Palette(0xff120808.toInt(), 0xffb8af5e.toInt(), 0xff4d7681.toInt(), 0xff8a1d16.toInt())
    private val standard = Palette(0xff1c1410.toInt(), 0xff93874b.toInt(), 0xff3c64a9.toInt(), 0xff7a1910.toInt())
    private val real = Palette(0xff120808.toInt(), 0xffaa8200.toInt(), 0xff1e5aa0.toInt(), 0xff8a1d16.toInt())

    @Test fun detectsHdAndStandardLoginFootersAtReportedSizes() {
        for ((width, height) in listOf(1440 to 664, 2400 to 1080)) for (palette in listOf(hd, standard)) {
            val footer = footer(width, height, palette)
            val form = usualForm(width, height, palette)
            assertTrue(ClassicForeverLoginForm.confirmsOctoCredentialForm(form, footer))
            assertTrue(ClassicForeverLoginForm.confirmsLoginScreen(form, footer))
            assertTrue(ClassicForeverLoginForm.confirmsCredentialForm(form, footer))
        }
    }

    @Test fun footerSurvivesLetterboxingWhileWorldAndDialogsDoNotConfirmLogin() {
        val palette = standard
        val width = 2400
        val height = 1080
        val footer = footer(width, height, palette, letterbox = true)
        assertTrue(ClassicForeverLoginForm.loginFooter(footer))

        val world = Bitmap.createBitmap((width * .8).roundToInt(), (height * .16).roundToInt(), Bitmap.Config.ARGB_8888)
        world.eraseColor(0xff38505a.toInt())
        for (i in 0 until 200) world.setPixel((i * 37) % world.width, (i * 13) % world.height, palette.gold)
        for (i in 0 until 300) world.setPixel((i * 29) % world.width, (i * 7) % world.height, palette.blue)
        assertFalse(ClassicForeverLoginForm.loginFooter(world))

        val dialog = footer(width, height, palette)
        for (x in 0 until dialog.width) for (y in 0 until dialog.height) dialog.setPixel(x, y, 0xff202020.toInt())
        for (x in 0 until dialog.width) for (y in 0 until 20) dialog.setPixel(x, y, 0xff999999.toInt())
        assertFalse(ClassicForeverLoginForm.loginFooter(dialog))
    }

    @Test fun modalBlocksOctoAutoLoginEvenWhenFooterIsVisible() {
        val palette = hd
        val width = 1440
        val height = 664
        val footer = footer(width, height, palette)
        val form = usualForm(width, height, palette)
        val modal = Bitmap.createBitmap(form.width, form.height, Bitmap.Config.ARGB_8888)
        modal.eraseColor(0xff202020.toInt())
        for (x in 0 until modal.width) for (y in 0 until (modal.height * .4).roundToInt())
            modal.setPixel(x, y, 0xffc8c8c8.toInt())
        val buttonLeft = (modal.width * .40).roundToInt()
        val buttonRight = (modal.width * .60).roundToInt()
        for (x in buttonLeft until buttonRight) for (y in (modal.height * .84).roundToInt() until (modal.height * .94).roundToInt())
            modal.setPixel(x, y, palette.button)
        assertFalse(ClassicForeverLoginForm.confirmsOctoCredentialForm(modal, footer))
    }

    @Test fun combinedObservationSplitsReportedSurfacesIntoCentralAndFooter() {
        for ((viewWidth, viewHeight) in listOf(2048 to 946, 2400 to 1080)) for (palette in listOf(hd, standard)) {
            val geometry = ClassicForeverLoginForm.observationGeometry(viewWidth, viewHeight, 1440, 664)
            assertNotNull(geometry)
            geometry!!
            assertTrue(geometry.combined.bottom <= viewHeight - 1)
            for (region in listOf(geometry.central, geometry.footer)) {
                assertTrue(region.left >= geometry.combined.left)
                assertTrue(region.top >= geometry.combined.top)
                assertTrue(region.right <= geometry.combined.right)
                assertTrue(region.bottom <= geometry.combined.bottom)
            }
            val combined = combinedLoginFrame(geometry.combined.width(), geometry.combined.height(), palette)
            val crops = ClassicForeverLoginForm.cropObservation(combined, geometry)
            assertNotNull(crops)
            val (central, footer) = crops!!
            assertTrue(ClassicForeverLoginForm.confirmsOctoCredentialForm(central, footer))
            assertTrue(ClassicForeverLoginForm.confirmsLoginScreen(central, footer))
            assertTrue(ClassicForeverLoginForm.confirmsCredentialForm(central, footer))
        }
    }

    @Test fun viewportPillarboxGeometryAndUnblendedGoldDetectRealLoginFooter() {
        val palette = real
        val viewport = RectF(247f, 0f, 2523f, 1280f)
        val geometry = ClassicForeverLoginForm.observationGeometry(2772, 1280, 1412, 652, viewport)
        assertNotNull(geometry)
        geometry!!
        assertEquals(Rect(247, 409, 2068, 1279), geometry.combined)
        assertEquals(Rect(816, 409, 1954, 1050), geometry.central)
        assertEquals(Rect(247, 1075, 2068, 1279), geometry.footer)
        val combined = combinedLoginFrame(geometry.combined.width(), geometry.combined.height(), palette)
        val crops = ClassicForeverLoginForm.cropObservation(combined, geometry)
        assertNotNull(crops)
        val (central, footer) = crops!!
        assertEquals(1821, footer.width)
        assertEquals(204, footer.height)
        assertTrue(ClassicForeverLoginForm.loginFooter(footer))
        assertTrue(ClassicForeverLoginForm.confirmsOctoCredentialForm(central, footer))
        assertTrue(ClassicForeverLoginForm.loginFooter(footerStrip(1821, 204, palette)))
    }

    private fun combinedLoginFrame(width: Int, height: Int, palette: Palette): Bitmap {
        val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        frame.eraseColor(palette.background)
        fun screenX(fraction: Double) = (fraction / .8 * width).roundToInt().coerceIn(0, width - 1)
        fun screenY(fraction: Double) = ((fraction - .32) / .68 * height).roundToInt().coerceIn(0, height - 1)
        fun fill(x0: Double, x1: Double, y0: Double, y1: Double, color: Int, bar: Int = 0, gap: Int = 0) {
            val left = screenX(x0); val right = screenX(x1)
            val top = screenY(y0); val bottom = screenY(y1)
            for (x in left..right) if (bar == 0 || (x - left) % (bar + gap) < bar)
                for (y in top..bottom) frame.setPixel(x, y, color)
        }
        fill(.42, .58, .72, .82, palette.button)
        fill(.44, .56, .872, .932, palette.blue, bar = 5, gap = 3)
        fill(.28, .72, .963, .971, palette.gold, bar = 5, gap = 4)
        fill(.28, .72, .978, .986, palette.gold, bar = 5, gap = 4)
        fill(.01, .15, .963, .971, palette.gold, bar = 4, gap = 5)
        fill(.01, .15, .978, .986, palette.gold, bar = 4, gap = 5)
        return frame
    }

    private fun usualForm(width: Int, height: Int, palette: Palette): Bitmap {
        val form = Bitmap.createBitmap((width * .5).roundToInt(), (height * .5).roundToInt(), Bitmap.Config.ARGB_8888)
        form.eraseColor(palette.background)
        val left = (form.width * .40).roundToInt()
        val right = (form.width * .60).roundToInt()
        val top = (form.height * .84).roundToInt()
        val bottom = (form.height * .94).roundToInt()
        for (x in left until right) for (y in top until bottom) form.setPixel(x, y, palette.button)
        return form
    }

    // Mirrors PixelCopy's screen-normalized footer strip and the measured geometry
    // of the footer in both reference captures (2048x946).
    private fun footer(width: Int, height: Int, palette: Palette, letterbox: Boolean = false): Bitmap =
        footerStrip((width * .8).roundToInt(), (height * .16).roundToInt(), palette, letterbox)

    private fun footerStrip(width: Int, height: Int, palette: Palette, letterbox: Boolean = false): Bitmap {
        val strip = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        fun screenX(fraction: Double) = (fraction / .8 * strip.width).roundToInt().coerceIn(0, strip.width - 1)
        fun screenY(fraction: Double) = ((fraction - .84) / .16 * strip.height).roundToInt().coerceIn(0, strip.height - 1)
        fun fill(x0: Double, x1: Double, y0: Double, y1: Double, color: Int, bar: Int = 0, gap: Int = 0) {
            val left = screenX(x0); val right = screenX(x1)
            val top = screenY(y0); val bottom = screenY(y1)
            for (x in left..right) if (bar == 0 || (x - left) % (bar + gap) < bar)
                for (y in top..bottom) strip.setPixel(x, y, color)
        }
        strip.eraseColor(palette.background)
        if (letterbox) {
            // Pillar bars present in the non-HD 4:3 capture lie outside the normalized screen area.
            fill(.79, .8, .84, 1.0, 0xff000000.toInt())
            fill(.02, .2, .90, .93, 0xffd07020.toInt())
        }
        // BLIZZARD ENTERTAINMENT logo, measured at y 865..945 and x 43%..57%.
        fill(.44, .56, .872, .932, palette.blue, bar = 5, gap = 3)
        // Two gold disclaimer lines and two gold version lines around y 95%..99%.
        fill(.28, .72, .963, .971, palette.gold, bar = 5, gap = 4)
        fill(.28, .72, .978, .986, palette.gold, bar = 5, gap = 4)
        fill(.01, .15, .963, .971, palette.gold, bar = 4, gap = 5)
        fill(.01, .15, .978, .986, palette.gold, bar = 4, gap = 5)
        return strip
    }
}
