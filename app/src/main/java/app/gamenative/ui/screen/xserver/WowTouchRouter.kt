package app.gamenative.ui.screen.xserver

import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import com.winlator.xserver.Pointer
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import app.gamenative.BuildConfig
import kotlin.math.hypot

/** Routes each WoW touch from its initial down event until it ends. */
internal class WowTouchRouter {
    internal companion object {
        private const val TAP_DURATION_MS = 250L
    }

    private enum class Owner { STICK, JUMP, PANEL, WORLD, PENDING }

    private data class Finger(
        var owner: Owner,
        val downX: Float,
        val downY: Float,
        val downTime: Long,
        var lastX: Float,
        var lastY: Float,
        val controlTap: Boolean = false,
        val onActionWheel: Boolean = false,
        val dragSlop: Float,
        val pendingSequence: Int = -1,
        val pendingStick: Boolean = false,
        var replayWorldMove: Boolean = false,
        var dragged: Boolean = false,
        var rightPressed: Boolean = false,
        var leftPressed: Boolean = false,
        var cameraActive: Boolean = false,
        var cameraResidualX: Float = 0f,
        var cameraResidualY: Float = 0f,
        val keys: Set<XKeycode> = emptySet(),
    )

    private val fingers = mutableMapOf<Int, Finger>()
    private var lastTapTime = -1L
    private var lastTap = Offset.Zero
    private val keyUsers = mutableMapOf<XKeycode, Int>()
    internal val stickKnobOffset = mutableStateOf(Offset.Zero)
    internal val stickOriginOffset = mutableStateOf(Offset.Zero)
    internal val stickActive = mutableStateOf(false)
    private var cameraPointerId: Int? = null

    fun onTouchEvent(
        event: MotionEvent,
        xServer: XServer,
        context: MobileContext,
        width: Float,
        height: Float,
        cameraSensitivityPercent: Int = 100,
        fallbackTouch: Boolean = false,
    ): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = event.getPointerId(index)
                val x = event.getX(index)
                val y = event.getY(index)
                val viewport = viewport(xServer, width, height)
                val editing = context.editing || (context.profile != 4 && context.panelRight >= 1f)
                val u = (x - viewport.left) / viewport.width
                val v = (y - viewport.top) / viewport.height
                val inPanel = if (context.profile == 4) false else
                    context.panel && x <= viewport.left + context.panelRight * viewport.width
                val jumpX = viewport.left + context.jumpX * viewport.width
                val jumpY = viewport.top + context.jumpY * viewport.height
                val jumpRadius = context.jumpSize * viewport.height / 2f
                val inJump = !editing && !context.typing && jumpRadius > 0f &&
                    hypot(x - jumpX, y - jumpY) <= jumpRadius
                val inBag = context.profile != 4 && context.rightClickInteract && context.bags && u >= context.bagLeft && !context.editing
                val onActionWheel = context.wheelBounds?.contains(Offset(u, v)) == true
                val inWheel = if (context.rightClickInteract) {
                    onActionWheel || context.settingsBounds?.contains(Offset(u, v)) == true
                } else u >= 0.72f && v >= 0.72f
                val stick = StickGeometry.stickGeometry(
                    viewport, context.stickX, context.stickY, context.stickSize,
                    if (BuildConfig.VANILLA_CLIENT && context.profile == 4) 4 else -1,
                )
                val stickX = stick.centerX
                val stickY = stick.centerY
                val radius = stick.radius
                val inStick = !editing && !stickActive.value && !inWheel && radius > 0f &&
                    fingers.values.none { it.owner == Owner.PENDING && it.pendingStick } &&
                    (hypot(x - stickX, y - stickY) <= radius ||
                        (!fallbackTouch && x >= viewport.left && x <= viewport.left + viewport.width &&
                            y >= viewport.top && y <= viewport.top + viewport.height &&
                            x < viewport.left + viewport.width * 0.46f && y > viewport.top + viewport.height * 0.48f))
                val owner = when {
                    editing -> Owner.PANEL
                    inPanel || inBag -> Owner.PANEL
                    inJump -> Owner.JUMP
                    inWheel && !context.rightClickInteract -> Owner.PANEL
                    inStick && (context.profile != 4 || cameraPointerId != null) -> Owner.STICK
                    fallbackTouch -> Owner.PANEL // Preserve direct input outside the two visible controls.
                    cameraPointerId != null -> Owner.WORLD
                    context.profile == 4 -> Owner.PENDING
                    else -> Owner.WORLD
                }
                if (owner != Owner.STICK && owner != Owner.JUMP) movePointer(xServer, x, y, width, height)
                if ((owner != Owner.WORLD && owner != Owner.PENDING) || inWheel || fingers.isNotEmpty()) lastTapTime = -1L
                val finger = Finger(
                    owner, x, y, event.eventTime, x, y,
                    controlTap = inWheel,
                    onActionWheel = onActionWheel,
                    dragSlop = if (owner == Owner.WORLD || owner == Owner.PENDING || editing || context.bags) maxOf(8f, viewport.height * 0.02f) else 0f,
                    pendingSequence = if (owner == Owner.PENDING) context.pointerSequence else -1,
                    pendingStick = owner == Owner.PENDING && inStick,
                    keys = if (owner == Owner.JUMP) setOf(XKeycode.KEY_SPACE) else emptySet(),
                )
                fingers[id] = finger
                if (owner == Owner.STICK) {
                    stickActive.value = true
                    stickOriginOffset.value = Offset(x - stickX, y - stickY)
                    stickKnobOffset.value = Offset.Zero
                    updateStick(finger, xServer, x, y, width, height, context)
                }
                if (owner == Owner.JUMP) pressKeys(finger.keys, xServer)
                if (owner == Owner.PANEL) {
                    xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val finger = fingers[id] ?: continue
                    val x = event.getX(i)
                    val y = event.getY(i)
                    if (finger.owner == Owner.PENDING) {
                        resolvePending(finger, context, xServer, x, y, width, height, event.eventTime)
                    }
                    when (finger.owner) {
                        Owner.STICK -> updateStick(finger, xServer, x, y, width, height, context)
                        Owner.JUMP -> Unit
                        Owner.PENDING -> Unit
                        Owner.PANEL -> {
                            if (finger.dragged || distance(finger, x, y) > finger.dragSlop) {
                                finger.dragged = true
                                movePointer(xServer, x, y, width, height)
                            }
                        }
                        Owner.WORLD -> {
                            val moved = distance(finger, x, y) > finger.dragSlop
                            // A held wheel slot starts a left drag; quick swipes still turn the camera.
                            if (cameraPointerId == null && finger.onActionWheel && !finger.dragged && moved && event.eventTime - finger.downTime >= 250L) {
                                movePointer(xServer, finger.downX, finger.downY, width, height)
                                xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
                                finger.leftPressed = true
                                finger.dragged = true
                            }
                            if (finger.leftPressed) {
                                movePointer(xServer, x, y, width, height)
                                continue
                            }
                            // Touch HUD routes bag touches to PANEL on down. Keep WORLD drags relative.
                            if (context.bags && !context.rightClickInteract && (finger.dragged || moved)) {
                                if (finger.rightPressed) xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT)
                                finger.rightPressed = false
                                finger.dragged = true
                                lastTapTime = -1L
                                continue
                            }
                            if (!finger.dragged && moved) {
                                lastTapTime = -1L
                                finger.dragged = true
                                if (cameraPointerId == null) cameraPointerId = id
                                finger.cameraActive = cameraPointerId == id
                                if (finger.cameraActive) {
                                    finger.lastX = if (finger.replayWorldMove) finger.downX else x
                                    finger.lastY = if (finger.replayWorldMove) finger.downY else y
                                    finger.replayWorldMove = false
                                    xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT)
                                    finger.rightPressed = true
                                }
                            }
                            if (finger.cameraActive && finger.rightPressed) {
                                val viewport = viewport(xServer, width, height)
                                val sensitivity = cameraSensitivityPercent.coerceIn(25, 200) / 100f
                                val rawDx = (x - finger.lastX) * xServer.screenInfo.width / viewport.width * sensitivity
                                val rawDy = (y - finger.lastY) * xServer.screenInfo.height / viewport.height * 0.8f * sensitivity
                                finger.cameraResidualX += rawDx
                                finger.cameraResidualY += rawDy
                                val dx = if (kotlin.math.abs(finger.cameraResidualX) < 2f) 0 else finger.cameraResidualX.toInt()
                                val dy = if (kotlin.math.abs(finger.cameraResidualY) < 2f) 0 else finger.cameraResidualY.toInt()
                                finger.cameraResidualX -= dx
                                finger.cameraResidualY -= dy
                                xServer.injectPointerMoveDelta(dx, dy)
                            }
                        }
                    }
                    finger.lastX = x
                    finger.lastY = y
                }
                return fingers.isNotEmpty()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val finger = fingers.remove(event.getPointerId(index)) ?: return false
                val x = event.getX(index)
                val y = event.getY(index)
                if (finger.owner == Owner.PENDING) {
                    resolvePending(finger, context, xServer, x, y, width, height, event.eventTime, onUp = true)
                }
                when (finger.owner) {
                    Owner.STICK -> {
                        releaseKeys(finger.keys, xServer)
                        stickKnobOffset.value = Offset.Zero
                        stickOriginOffset.value = Offset.Zero
                        stickActive.value = false
                    }
                    Owner.JUMP -> releaseKeys(finger.keys, xServer)
                    Owner.PENDING -> Unit
                    Owner.PANEL -> {
                        if (finger.dragged || distance(finger, x, y) > finger.dragSlop) {
                            movePointer(xServer, x, y, width, height)
                        }
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
                    }
                    Owner.WORLD -> {
                        if (finger.rightPressed) {
                            xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT)
                        } else if (finger.leftPressed) {
                            movePointer(xServer, x, y, width, height)
                            xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
                        } else if (!finger.dragged && cameraPointerId == null) {
                            val tap = !finger.controlTap && context.rightClickInteract && event.actionMasked == MotionEvent.ACTION_UP &&
                                event.downTime == finger.downTime && event.eventTime - finger.downTime < TAP_DURATION_MS
                            // Aim at touchdown, not at the small drift as the finger lifts off a target.
                            val point = if (tap || finger.onActionWheel) Offset(finger.downX, finger.downY) else Offset(x, y)
                            val interact = tap && lastTapTime >= 0 &&
                                finger.downTime - lastTapTime <= ViewConfiguration.getDoubleTapTimeout() &&
                                (point - lastTap).getDistance() <= height * 0.06f
                            val target = if (interact) lastTap else point
                            movePointer(xServer, target.x, target.y, width, height)
                            lastTapTime = if (tap && !interact) event.eventTime else -1L
                            lastTap = point
                            val button = if (interact) Pointer.Button.BUTTON_RIGHT else Pointer.Button.BUTTON_LEFT
                            if (interact) {
                                if (context.autoLoot) xServer.injectKeyPress(XKeycode.KEY_SHIFT_L)
                                try {
                                    xServer.injectPointerButtonPress(button)
                                    xServer.injectPointerButtonRelease(button)
                                } finally {
                                    if (context.autoLoot) xServer.injectKeyRelease(XKeycode.KEY_SHIFT_L)
                                }
                            } else {
                                xServer.injectPointerButtonPress(button)
                                xServer.injectPointerButtonRelease(button)
                            }
                        }
                        if (cameraPointerId == event.getPointerId(index)) {
                            cameraPointerId = null
                            val nextCamera = fingers.entries.firstOrNull {
                                it.value.owner == Owner.WORLD && it.value.dragged && !it.value.leftPressed
                            }
                            if (nextCamera != null && (!context.bags || context.rightClickInteract)) {
                                val pointerIndex = (0 until event.pointerCount).firstOrNull {
                                    event.getPointerId(it) == nextCamera.key
                                }
                                if (pointerIndex != null) {
                                    nextCamera.value.lastX = event.getX(pointerIndex)
                                    nextCamera.value.lastY = event.getY(pointerIndex)
                                    nextCamera.value.cameraActive = true
                                    nextCamera.value.rightPressed = true
                                    cameraPointerId = nextCamera.key
                                    xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT)
                                }
                            }
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                reset(xServer)
                return true
            }
        }
        return fingers.isNotEmpty()
    }

    // A stationary hold may not produce any MOVE events before release.
    fun onBagFocus(context: MobileContext, xServer: XServer, width: Float, height: Float) {
        if (context.pointerWorld || fingers.isEmpty()) return
        for (finger in fingers.values) {
            if (finger.owner == Owner.PENDING) {
                resolvePending(finger, context, xServer, finger.downX, finger.downY,
                    width, height, android.os.SystemClock.uptimeMillis(), focusOnly = true)
            }
        }
    }

    private fun resolvePending(
        finger: Finger,
        context: MobileContext,
        xServer: XServer,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        eventTime: Long,
        onUp: Boolean = false,
        focusOnly: Boolean = false,
    ) {
        // A second finger can still be awaiting focus when the first starts turning.
        if (cameraPointerId != null && !finger.pendingStick) {
            finger.owner = Owner.WORLD
            return
        }
        val viewport = viewport(xServer, width, height)
        val u = (finger.downX - viewport.left) / viewport.width
        val v = (finger.downY - viewport.top) / viewport.height
        val epsilonX = 1.5f / 255f + 1f / viewport.width
        val epsilonY = 1.5f / 255f + 1f / viewport.height
        val newSample = context.pointerSequence >= 0 && context.pointerSequence != finger.pendingSequence &&
            context.pointerSampleTimeMs > finger.downTime && eventTime - context.pointerSampleTimeMs in 0L..120L
        val matches = newSample && kotlin.math.abs(context.pointerX - u) <= epsilonX &&
            kotlin.math.abs(context.pointerY - v) <= epsilonY
        val moved = distance(finger, x, y) > finger.dragSlop
        if (cameraPointerId == null && !matches && (focusOnly || (!onUp && eventTime - finger.downTime < 120L))) return
        // A short stationary touch in the floating stick area can still be a world tap.
        if (finger.pendingStick && cameraPointerId == null && !moved && context.rightClickInteract &&
            eventTime - finger.downTime < TAP_DURATION_MS && (!matches || context.pointerWorld)) {
            if (onUp) finger.owner = Owner.WORLD
            return
        }
        val panel = cameraPointerId == null && (if (matches) !context.pointerWorld else finger.pendingStick && onUp && !moved)
        if (panel || finger.pendingStick) lastTapTime = -1L
        if (finger.pendingStick && !panel) {
            finger.owner = Owner.STICK
            stickActive.value = true
            val stick = StickGeometry.stickGeometry(
                viewport, context.stickX, context.stickY, context.stickSize,
                if (BuildConfig.VANILLA_CLIENT && context.profile == 4) 4 else -1,
            )
            stickOriginOffset.value = Offset(finger.downX - stick.centerX, finger.downY - stick.centerY)
            stickKnobOffset.value = Offset.Zero
            return
        }
        finger.owner = if (panel) Owner.PANEL else Owner.WORLD
        finger.replayWorldMove = !panel
        if (finger.owner == Owner.PANEL) {
            movePointer(xServer, finger.downX, finger.downY, width, height)
            xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
            if (moved) {
                finger.dragged = true
                movePointer(xServer, x, y, width, height)
            }
        }
    }

    fun reset(xServer: XServer) {
        lastTapTime = -1L
        fingers.values.forEach { finger ->
            if (finger.owner == Owner.PANEL) xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
            if (finger.rightPressed) xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT)
            if (finger.leftPressed) xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
            releaseKeys(finger.keys, xServer)
        }
        fingers.clear()
        stickKnobOffset.value = Offset.Zero
        stickOriginOffset.value = Offset.Zero
        stickActive.value = false
        cameraPointerId = null
    }

    private fun updateStick(
        finger: Finger,
        xServer: XServer,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        context: MobileContext,
    ) {
        val viewport = viewport(xServer, width, height)
        val stickSize = context.stickSize
        val geometry = StickGeometry.stickGeometry(
            viewport, context.stickX, context.stickY, stickSize,
            if (BuildConfig.VANILLA_CLIENT && context.profile == 4) 4 else -1,
        )
        val radius = geometry.radius
        val offsetX = x - finger.downX
        val offsetY = y - finger.downY
        val distance = hypot(offsetX, offsetY)
        val visualRadius = (radius - radius * 0.4f).coerceAtLeast(0f)
        val visualScale = if (distance > visualRadius && distance > 0f) visualRadius / distance else 1f
        stickKnobOffset.value = Offset(offsetX * visualScale, offsetY * visualScale)
        val axisScale = maxOf(radius, distance, 1f)
        val dx = offsetX / axisScale
        val dy = offsetY / axisScale
        fun axisKey(value: Float, negative: XKeycode, positive: XKeycode, existing: Set<XKeycode>): XKeycode? = when {
            value < if (negative in existing) -0.25f else -0.35f -> negative
            value > if (positive in existing) 0.25f else 0.35f -> positive
            else -> null
        }
        val next = buildSet {
            axisKey(dy, XKeycode.KEY_W, XKeycode.KEY_S, finger.keys)?.let(::add)
            axisKey(dx, XKeycode.KEY_Q, XKeycode.KEY_E, finger.keys)?.let(::add)
        }
        releaseKeys(finger.keys - next, xServer)
        pressKeys(next - finger.keys, xServer)
        fingers.entries.firstOrNull { it.value === finger }?.setValue(finger.copy(keys = next))
    }

    private fun pressKeys(keys: Set<XKeycode>, xServer: XServer) {
        keys.forEach { key ->
            val users = keyUsers.getOrDefault(key, 0)
            keyUsers[key] = users + 1
            if (users == 0) xServer.injectKeyPress(key)
        }
    }

    private fun releaseKeys(keys: Set<XKeycode>, xServer: XServer) {
        keys.forEach { key ->
            val users = keyUsers.getOrDefault(key, 0)
            if (users <= 1) {
                keyUsers.remove(key)
                xServer.injectKeyRelease(key)
            } else keyUsers[key] = users - 1
        }
    }

    private fun movePointer(xServer: XServer, x: Float, y: Float, width: Float, height: Float) {
        // Absolute cursor warps become large camera deltas while right-click is held.
        if (cameraPointerId != null) return
        val viewport = viewport(xServer, width, height)
        val px = ((x - viewport.left) / viewport.width * xServer.screenInfo.width).toInt()
            .coerceIn(0, xServer.screenInfo.width - 1)
        val py = ((y - viewport.top) / viewport.height * xServer.screenInfo.height).toInt()
            .coerceIn(0, xServer.screenInfo.height - 1)
        xServer.injectPointerMove(px, py)
    }

    private fun viewport(xServer: XServer, width: Float, height: Float) = StickGeometry.centeredViewport(
        width, height, xServer.screenInfo.width.toFloat(), xServer.screenInfo.height.toFloat(),
    )

    private fun distance(finger: Finger, x: Float, y: Float) = hypot(x - finger.downX, y - finger.downY)
}
