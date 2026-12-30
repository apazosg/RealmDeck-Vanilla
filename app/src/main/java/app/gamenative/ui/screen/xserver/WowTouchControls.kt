package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer

@Composable
internal fun WowTouchControls(context: MobileContext, xServer: XServer?, touchRouter: WowTouchRouter, editingVisualOnly: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val view = LocalView.current
        val opacity = context.opacity.coerceIn(0f, 1f)
        val viewport = xServer?.let {
            StickGeometry.centeredViewport(
                constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(),
                it.screenInfo.width.toFloat(), it.screenInfo.height.toFloat(),
            )
        }
        val geometryProfile = if (app.gamenative.BuildConfig.VANILLA_CLIENT && context.profile == 4) 4 else -1
        val stick = viewport?.let { StickGeometry.stickGeometry(it, context.stickX, context.stickY, context.stickSize, geometryProfile) }
        val panelCoversStick = viewport != null && stick != null &&
            StickGeometry.panelCoversStick(context.panel, context.panelRight, geometryProfile, context.stickX, viewport, stick)
        val drawStick = stick != null && StickGeometry.shouldDrawStick(
            panelCoversStick, editingVisualOnly, touchRouter.stickActive.value, stick.radius,
        )
        val knobDiameter = stick?.radius?.times(0.8f) ?: 0f
        if (viewport != null && stick != null && drawStick && !editingVisualOnly) {
            val stickDiameter = stick.diameter
            val animDuration = if (touchRouter.stickActive.value) 0 else 160
            val originX = animateFloatAsState(
                if (touchRouter.stickActive.value) touchRouter.stickOriginOffset.value.x else 0f,
                tween(animDuration), label = "stick-origin-x",
            ).value
            val originY = animateFloatAsState(
                if (touchRouter.stickActive.value) touchRouter.stickOriginOffset.value.y else 0f,
                tween(animDuration), label = "stick-origin-y",
            ).value
            val knobX = animateFloatAsState(
                if (touchRouter.stickActive.value) touchRouter.stickKnobOffset.value.x else 0f,
                tween(animDuration), label = "stick-knob-x",
            ).value
            val knobY = animateFloatAsState(
                if (touchRouter.stickActive.value) touchRouter.stickKnobOffset.value.y else 0f,
                tween(animDuration), label = "stick-knob-y",
            ).value
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (stick.centerX + originX - stickDiameter / 2f).roundToInt(),
                            (stick.centerY + originY - stickDiameter / 2f).roundToInt(),
                        )
                    }
                    .size(with(androidx.compose.ui.platform.LocalDensity.current) { stickDiameter.toDp() })
                    .background(Color(0x664A4A4A), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                    .alpha(opacity * if (touchRouter.stickActive.value) 0.9f else 0.55f),
            )
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (stick.centerX + originX + knobX - knobDiameter / 2f).roundToInt(),
                            (stick.centerY + originY + knobY - knobDiameter / 2f).roundToInt(),
                        )
                    }
                    .size(with(androidx.compose.ui.platform.LocalDensity.current) { knobDiameter.toDp() })
                    .shadow(5.dp, CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFFFFE6A0), Color(0xFFD49A38), Color(0xFF86551D)),
                        ),
                        CircleShape,
                    )
                    .border(1.dp, Color(0xFFFFF0C4).copy(alpha = 0.85f), CircleShape)
                    .alpha(opacity * if (touchRouter.stickActive.value) 0.9f else 0.55f),
            )
        }
        if (viewport != null && stick != null && drawStick && editingVisualOnly) {
            Box(
                Modifier
                    .offset { IntOffset((stick.centerX - stick.radius).roundToInt(), (stick.centerY - stick.radius).roundToInt()) }
                    .size(with(androidx.compose.ui.platform.LocalDensity.current) { stick.diameter.toDp() })
                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                    .alpha(opacity),
            )
        }
        if (!editingVisualOnly && viewport != null && context.jumpSize > 0f) {
            val jumpDiameter = context.jumpSize * viewport.height
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (viewport.left + context.jumpX * viewport.width - jumpDiameter / 2f).roundToInt(),
                            (viewport.top + context.jumpY * viewport.height - jumpDiameter / 2f).roundToInt(),
                        )
                    }
                    .size(with(androidx.compose.ui.platform.LocalDensity.current) { jumpDiameter.toDp() })
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                    .alpha(opacity),
                contentAlignment = Alignment.Center,
            ) {
                val tint = MaterialTheme.colorScheme.onSurface
                Canvas(Modifier.fillMaxSize(0.56f).semantics { contentDescription = "Saltar" }) {
                    val unit = size.minDimension / 24f
                    fun limb(x1: Float, y1: Float, x2: Float, y2: Float) {
                        drawLine(tint, Offset(x1, y1) * unit, Offset(x2, y2) * unit, 2.4f * unit, StrokeCap.Round)
                    }
                    drawCircle(tint, 2.4f * unit, Offset(13f, 4f) * unit)
                    limb(4f, 5f, 8f, 9f)
                    limb(8f, 9f, 16f, 8f)
                    limb(16f, 8f, 20f, 2f)
                    limb(12f, 9f, 10f, 15f)
                    limb(10f, 15f, 6f, 20f)
                    limb(6f, 20f, 2f, 17f)
                    limb(10f, 15f, 17f, 13f)
                    limb(17f, 13f, 20f, 19f)
                }
            }
        }
        if (!editingVisualOnly && context.interact) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-28).dp)
                    .size(56.dp)
                    .alpha(opacity)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.78f), CircleShape)
                    .semantics { contentDescription = "Interacción" }
                    .clickable {
                        xServer?.let {
                            if (context.rightClickInteract) {
                                it.injectPointerMove(it.screenInfo.width.toInt() / 2, it.screenInfo.height.toInt() / 2)
                                if (context.autoLoot) it.injectKeyPress(XKeycode.KEY_SHIFT_L)
                                try {
                                    it.injectPointerButtonPress(com.winlator.xserver.Pointer.Button.BUTTON_RIGHT)
                                    it.injectPointerButtonRelease(com.winlator.xserver.Pointer.Button.BUTTON_RIGHT)
                                } finally {
                                    if (context.autoLoot) it.injectKeyRelease(XKeycode.KEY_SHIFT_L)
                                }
                            } else {
                                it.injectKeyPress(XKeycode.KEY_F)
                                it.injectKeyRelease(XKeycode.KEY_F)
                            }
                            view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("F", color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
