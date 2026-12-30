package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WowStickGeometryTest {
    // Touch.lua defaults: 152, 526, 178 on the 1440 × 664 design canvas, encoded as HUD bytes.
    private val defaultX = 27f / 255f
    private val defaultY = 202f / 255f
    private val defaultSize = 68f / 255f

    @Test
    fun `default stick remains centered and inside aspect ratio viewports`() {
        val viewports = listOf(1f to 1f, 1.2f to 1f, 4f to 3f, 16f to 9f, 20f to 9f)
        for ((ratioX, ratioY) in viewports) {
            val viewport = StickGeometry.centeredViewport(ratioX * 1000, ratioY * 1000, ratioX * 1000, ratioY * 1000)
            val stick = StickGeometry.stickGeometry(viewport, defaultX, defaultY, defaultSize, 4)
            assertEquals(defaultX * viewport.width, stick.centerX - viewport.left, 0.01f)
            assertTrue(stick.radius > 0f)
            assertTrue(stick.centerX - stick.radius >= viewport.left - 0.01f)
            assertTrue(stick.centerX + stick.radius <= viewport.left + viewport.width + 0.01f)
            assertTrue(stick.centerY - stick.radius >= viewport.top - 0.01f)
            assertTrue(stick.centerY + stick.radius <= viewport.top + viewport.height + 0.01f)
        }
    }

    @Test
    fun `profile four clamp preserves center while other profiles preserve radius`() {
        val viewport = StickGeometry.centeredViewport(1000f, 1000f, 1000f, 1000f)
        val clamped = StickGeometry.stickGeometry(viewport, 0.106f, 0.78f, 0.268f, 4)
        val unchanged = StickGeometry.stickGeometry(viewport, 0.106f, 0.78f, 0.268f, 2)
        assertEquals(106f, clamped.centerX, 0f)
        assertEquals(134f, unchanged.radius, 0f)
        assertTrue(clamped.radius < unchanged.radius)
    }

    @Test
    fun `panel covers profile four at its center but other profiles retain edge heuristic`() {
        val viewport = StickGeometry.centeredViewport(1000f, 1000f, 1000f, 1000f)
        val stick4 = StickGeometry.stickGeometry(viewport, 0.3f, 0.7f, 0.2f, 4)
        val stick2 = StickGeometry.stickGeometry(viewport, 0.3f, 0.7f, 0.2f, 2)
        assertFalse(StickGeometry.panelCoversStick(true, 0.21f, 4, 0.3f, viewport, stick4))
        assertTrue(StickGeometry.panelCoversStick(true, 0.3f, 4, 0.3f, viewport, stick4))
        assertTrue(StickGeometry.panelCoversStick(true, 1f, 4, 0.3f, viewport, stick4))
        assertTrue(StickGeometry.panelCoversStick(true, 0.21f, 2, 0.3f, viewport, stick2))
        assertFalse(StickGeometry.panelCoversStick(false, 1f, 4, 0.3f, viewport, stick4))
    }

    @Test
    fun `editing and active state keep covered stick visible`() {
        assertFalse(StickGeometry.shouldDrawStick(true, false, false, 20f))
        assertTrue(StickGeometry.shouldDrawStick(true, true, false, 20f))
        assertTrue(StickGeometry.shouldDrawStick(true, false, true, 20f))
    }

    @Test
    fun `oversized custom stick is clamped against the viewport not the black bars`() {
        val viewport = StickGeometry.centeredViewport(1000f, 1000f, 1280f, 720f)
        val stick = StickGeometry.stickGeometry(viewport, 0.95f, 0.05f, 1f, 4)
        assertEquals(218.75f, viewport.top, 0.01f)
        assertEquals(viewport.top, stick.centerY - stick.radius, 0.01f)
        assertEquals(950f, stick.centerX, 0.01f)
        assertEquals(0f, StickGeometry.stickGeometry(viewport, 1f, 0.5f, 1f, 4).radius, 0f)
    }
}
