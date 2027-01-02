package app.gamenative.ui.screen.xserver

import android.view.MotionEvent
import com.winlator.xserver.Pointer
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WowTouchRouterTest {
    @Test
    fun `manual recovery without HUD or marker moves and jumps and keeps other taps clickable`() {
        val fallback = VanillaTouchDiagnostics.HudFallback()
        repeat(73) { fallback.update(it * 310L, false, false) }
        assertTrue(!fallback.active)
        fallback.toggleManual()
        fallback.update(23_000, false, null, firstSample = true)
        fallback.update(24_000, false, false)
        assertTrue(fallback.active)
        val server = server()
        val router = WowTouchRouter()
        fun send(action: Int, x: Float, y: Float) =
            touch(router, server, MobileContext.classic, action, 0, 0, x, y, fallback = fallback.active)
        send(MotionEvent.ACTION_DOWN, 160f, 780f)
        send(MotionEvent.ACTION_MOVE, 160f, 660f)
        verify(server).injectKeyPress(XKeycode.KEY_W)
        send(MotionEvent.ACTION_UP, 160f, 660f)
        verify(server).injectKeyRelease(XKeycode.KEY_W)
        send(MotionEvent.ACTION_DOWN, 860f, 780f)
        verify(server).injectKeyPress(XKeycode.KEY_SPACE)
        router.reset(server)
        verify(server).injectKeyRelease(XKeycode.KEY_SPACE)
        send(MotionEvent.ACTION_DOWN, 400f, 780f)
        verify(server).injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        fallback.toggleManual()
        assertTrue(!fallback.active)
        fallback.toggleManual()
        fallback.update(25_000, true, false)
        assertTrue(!fallback.active)
    }

    @Test
    fun `editing drag forwards panel pointer without stick keys or camera`() {
        val server = server()
        val router = WowTouchRouter()
        val context = context(editing = true, profile = 4)
        touch(router, server, context, MotionEvent.ACTION_DOWN, 0, 0, 300f, 700f)
        touch(router, server, context, MotionEvent.ACTION_MOVE, 0, 0, 420f, 760f)

        verify(server).injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        verify(server).injectPointerMove(420, 760)
        verify(server, never()).injectKeyPress(XKeycode.KEY_E)
        verify(server, never()).injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT)
        touch(router, server, context, MotionEvent.ACTION_UP, 0, 0, 420f, 760f)
    }

    @Test
    fun `panel receives focus instead of overlapping stick`() {
        val server = server()
        val router = WowTouchRouter()
        val context = context(panel = true, panelRight = 0.4f, profile = 4)
        touch(router, server, context, MotionEvent.ACTION_DOWN, 0, 0, 300f, 700f, time = 100L)
        val focus = context.copy(pointerX = 0.3f, pointerY = 0.7f, pointerSequence = 1, pointerSampleTimeMs = 110L)
        touch(router, server, focus, MotionEvent.ACTION_MOVE, 0, 0, 360f, 700f, time = 120L)
        verify(server).injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        verify(server, never()).injectKeyPress(XKeycode.KEY_E)
        touch(router, server, focus, MotionEvent.ACTION_UP, 0, 0, 360f, 700f, time = 130L)
        touch(router, server, context, MotionEvent.ACTION_DOWN, 0, 0, 300f, 700f, time = 200L)
        touch(router, server, focus.copy(pointerWorld = true, pointerSampleTimeMs = 210L),
            MotionEvent.ACTION_MOVE, 0, 0, 360f, 700f, time = 220L)
        verify(server).injectKeyPress(XKeycode.KEY_E)
    }

    @Test
    fun `camera and stick can be controlled simultaneously`() {
        val server = server()
        val router = WowTouchRouter()
        val context = context(profile = 4)
        touch(router, server, context, MotionEvent.ACTION_DOWN, 0, 0, 700f, 300f, time = 100L)
        touch(router, server, context, MotionEvent.ACTION_MOVE, 0, 0, 730f, 300f, time = 250L)
        verify(server).injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT)

        touch(router, server, context, MotionEvent.ACTION_POINTER_DOWN, 1, 1, 300f, 700f,
            xs = floatArrayOf(730f, 300f), ys = floatArrayOf(300f, 700f))
        touch(router, server, context, MotionEvent.ACTION_MOVE, 0, 1, 360f, 700f,
            xs = floatArrayOf(730f, 360f), ys = floatArrayOf(300f, 700f))
        verify(server).injectKeyPress(XKeycode.KEY_E)
        assertTrue(router.stickActive.value)
        touch(router, server, context, MotionEvent.ACTION_CANCEL, 0, 0, 730f, 300f)
    }

    @Test
    fun `cancel releases panel button and stick keys`() {
        val server = server()
        val router = WowTouchRouter()
        val context = context(panel = true, panelRight = 0.1f)
        touch(router, server, context, MotionEvent.ACTION_DOWN, 0, 0, 50f, 200f)
        touch(router, server, context, MotionEvent.ACTION_POINTER_DOWN, 1, 1, 300f, 700f,
            xs = floatArrayOf(50f, 300f), ys = floatArrayOf(200f, 700f))
        touch(router, server, context, MotionEvent.ACTION_MOVE, 0, 0, 50f, 200f,
            xs = floatArrayOf(50f, 360f), ys = floatArrayOf(200f, 700f))
        verify(server).injectKeyPress(XKeycode.KEY_E)
        touch(router, server, context, MotionEvent.ACTION_CANCEL, 0, 0, 50f, 200f)
        verify(server).injectKeyRelease(XKeycode.KEY_E)
        verify(server).injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
        assertTrue(!router.stickActive.value)
    }

    private fun server(): XServer = mock<XServer>().also {
        XServer::class.java.getField("screenInfo").apply { isAccessible = true }.set(it, ScreenInfo(1000, 1000))
    }

    private fun context(
        panel: Boolean = false,
        panelRight: Float = 0f,
        editing: Boolean = false,
        profile: Int = 1,
    ) = MobileContext.classic.copy(
        panel = panel, panelRight = panelRight, editing = editing, profile = profile,
        stickX = 0.3f, stickY = 0.7f, stickSize = 0.3f,
        jumpSize = 0f, rightClickInteract = false,
    )

    private fun touch(
        router: WowTouchRouter,
        server: XServer,
        context: MobileContext,
        action: Int,
        actionIndex: Int,
        pointerId: Int,
        x: Float,
        y: Float,
        xs: FloatArray = floatArrayOf(x),
        ys: FloatArray = floatArrayOf(y),
        time: Long = 300L,
        fallback: Boolean = false,
    ) {
        val count = xs.size
        val properties = Array(count) { index -> MotionEvent.PointerProperties().apply { id = index } }
        val coords = Array(count) { index -> MotionEvent.PointerCoords().apply { this.x = xs[index]; this.y = ys[index] } }
        val encodedAction = if (action == MotionEvent.ACTION_POINTER_DOWN) {
            action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else action
        val event = MotionEvent.obtain(1L, time, encodedAction, count, properties, coords,
            0, 0, 1f, 1f, 0, 0, 0, 0)
        try {
            router.onTouchEvent(event, server, context, 1000f, 1000f, fallbackTouch = fallback)
        } finally {
            event.recycle()
        }
    }
}
