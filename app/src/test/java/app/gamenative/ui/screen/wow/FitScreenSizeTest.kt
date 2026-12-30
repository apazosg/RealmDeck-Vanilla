package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Test

class FitScreenSizeTest {

    @Test
    fun sixteenByNineWindow_keepsBaseSize() {
        assertEquals("1920x1080", fitScreenSize("1920x1080", 2400, 1350))
    }

    @Test
    fun foldInnerScreen_keepsPixelBudget() {
        assertEquals("1104x834", fitScreenSize("1280x720", 2448, 1848))
    }

    @Test
    fun portraitWindow_usesLandscapeAspect() {
        assertEquals("1104x834", fitScreenSize("1280x720", 1848, 2448))
    }

    @Test
    fun adreno740Base_onFoldInnerScreen() {
        assertEquals("1658x1252", fitScreenSize("1920x1080", 2448, 1848))
    }

    @Test
    fun widePhone_widensAndShortens() {
        assertEquals("2146x966", fitScreenSize("1920x1080", 2400, 1080))
    }

    @Test
    fun unknownWindow_keepsBaseSize() {
        assertEquals("1280x720", fitScreenSize("1280x720", 0, 0))
    }

    @Test
    fun fourByThreeMinimum_preservesBudgetOnFoldWithoutRoundingBelowFloor() {
        assertEquals("1664x1248", fitScreenSize("1920x1080", 2208, 1840, minAspect = 4f / 3f))
        assertEquals("1110x832", fitScreenSize("1280x720", 2208, 1840, minAspect = 4f / 3f))
    }

    @Test
    fun fourByThreeMinimum_doesNotChangeExistingFitAtOrAboveFloor() {
        val base = "1920x1080"
        for ((w, h) in listOf(1600 to 1200, 2400 to 1350, 2772 to 1280)) {
            assertEquals(fitScreenSize(base, w, h), fitScreenSize(base, w, h, minAspect = 4f / 3f))
        }
    }
}
