package app.gamenative.ui.screen.xserver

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
internal fun WowTouchControls(context: MobileContext, xServer: XServer?, touchRouter: WowTouchRouter) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val view = LocalView.current
        val opacity = context.opacity.coerceIn(0f, 1f)
        val viewport = xServer?.let {
            WowTouchRouter.centeredViewport(
                constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(),
                it.screenInfo.width.toFloat(), it.screenInfo.height.toFloat(),
            )
        }
        val knobDiameter = viewport?.let { context.stickSize * it.height * 0.4f } ?: 0f
        if (viewport != null && knobDiameter > 0f) {
            val stickDiameter = context.stickSize * viewport.height
            val knobOffset = touchRouter.stickKnobOffset.value
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (viewport.left + context.stickX * viewport.width - stickDiameter / 2f).roundToInt(),
                            (viewport.top + context.stickY * viewport.height - stickDiameter / 2f).roundToInt(),
                        )
                    }
                    .size(with(androidx.compose.ui.platform.LocalDensity.current) { stickDiameter.toDp() })
                    .background(Color(0x664A4A4A), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                    .alpha(opacity),
            )
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (viewport.left + context.stickX * viewport.width + knobOffset.x - knobDiameter / 2f).roundToInt(),
                            (viewport.top + context.stickY * viewport.height + knobOffset.y - knobDiameter / 2f).roundToInt(),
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
                    .alpha(opacity),
            )
        }
        if (viewport != null && context.jumpSize > 0f) {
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
                Text("↑", color = MaterialTheme.colorScheme.onSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (context.interact) {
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
                                it.injectPointerButtonPress(com.winlator.xserver.Pointer.Button.BUTTON_RIGHT)
                                it.injectPointerButtonRelease(com.winlator.xserver.Pointer.Button.BUTTON_RIGHT)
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
