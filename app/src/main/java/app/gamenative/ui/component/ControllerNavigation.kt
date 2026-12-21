package app.gamenative.ui.component

import android.app.Activity
import android.content.ContextWrapper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.winlator.inputcontrols.ExternalController

internal object ControllerNavigation {
    var isController by mutableStateOf(false)
        private set

    fun observeKey(event: KeyEvent) {
        isController = KeyEvent.isGamepadButton(event.keyCode) || ExternalController.isGameController(event.device)
    }

    fun observeMotion(event: MotionEvent) {
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_GAMEPAD)) {
            if (event.device != null && navigationAxes.any { ExternalController.getCenteredAxis(event, it, -1) != 0f }) {
                isController = true
            }
        } else if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            usePointer()
        }
    }

    fun usePointer() {
        isController = false
    }

    private val navigationAxes = intArrayOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y)
}

private class ControllerModalBack {
    private var pressed = false

    fun handle(event: KeyEvent, onDismiss: () -> Unit): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BUTTON_B) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> pressed = true
            KeyEvent.ACTION_UP -> {
                val dismiss = pressed && !event.isCanceled
                pressed = false
                if (dismiss) onDismiss()
            }
        }
        return true
    }
}

@Composable
internal fun ControllerModalInput(onDismiss: () -> Unit) {
    val view = LocalView.current
    var context = LocalContext.current
    while (context is ContextWrapper && context !is Activity) context = context.baseContext
    val window = (view.parent as? DialogWindowProvider)?.window ?: (context as? Activity)?.window ?: return
    val dismiss by rememberUpdatedState(onDismiss)

    DisposableEffect(window) {
        val original = window.callback
        val back = ControllerModalBack()
        val callback = object : Window.Callback by original {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                ControllerNavigation.observeKey(event)
                // A retains Android's BUTTON_A -> DPAD_CENTER fallback and control-specific handlers.
                return back.handle(event) { dismiss() } || original.dispatchKeyEvent(event)
            }

            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                ControllerNavigation.observeMotion(event)
                return original.dispatchTouchEvent(event)
            }

            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                ControllerNavigation.observeMotion(event)
                return original.dispatchGenericMotionEvent(event)
            }
        }
        window.callback = callback
        onDispose {
            if (window.callback === callback) window.callback = original
        }
    }
}

@Composable
internal fun Modifier.controllerPopupInput(onDismiss: () -> Unit): Modifier {
    val back = remember { ControllerModalBack() }
    return onPreviewKeyEvent { event ->
        ControllerNavigation.observeKey(event.nativeKeyEvent)
        back.handle(event.nativeKeyEvent, onDismiss)
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.pressed && !it.previousPressed }) ControllerNavigation.usePointer()
            }
        }
    }
}
