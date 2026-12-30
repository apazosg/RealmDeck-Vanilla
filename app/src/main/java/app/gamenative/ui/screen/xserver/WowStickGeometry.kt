package app.gamenative.ui.screen.xserver

import kotlin.math.min

/** Shared normalized-screen geometry for drawing and routing the WoW stick. */
internal object StickGeometry {
    data class Viewport(val left: Float, val top: Float, val width: Float, val height: Float)
    data class Circle(val centerX: Float, val centerY: Float, val radius: Float) {
        val diameter get() = radius * 2f
    }

    fun centeredViewport(width: Float, height: Float, screenWidth: Float, screenHeight: Float): Viewport {
        val scale = min(width / screenWidth, height / screenHeight)
        val viewportWidth = screenWidth * scale
        val viewportHeight = screenHeight * scale
        return Viewport((width - viewportWidth) / 2f, (height - viewportHeight) / 2f, viewportWidth, viewportHeight)
    }

    fun stickGeometry(viewport: Viewport, x: Float, y: Float, size: Float, profile: Int): Circle {
        val centerX = viewport.left + x * viewport.width
        val centerY = viewport.top + y * viewport.height
        val radius = size * viewport.height / 2f
        val visibleRadius = if (profile == 4) {
            min(radius, minOf(centerX - viewport.left, viewport.left + viewport.width - centerX,
                centerY - viewport.top, viewport.top + viewport.height - centerY).coerceAtLeast(0f))
        } else radius
        return Circle(centerX, centerY, visibleRadius)
    }

    fun panelCoversStick(
        panel: Boolean,
        panelRight: Float,
        profile: Int,
        stickX: Float,
        viewport: Viewport,
        stick: Circle,
    ): Boolean {
        if (!panel) return false
        return if (profile == 4) panelRight >= stickX
        else (stickX - panelRight) * viewport.width < stick.radius
    }

    fun shouldDrawStick(panelCovers: Boolean, editing: Boolean, active: Boolean, radius: Float): Boolean =
        radius > 0f && (!panelCovers || editing || active)
}
