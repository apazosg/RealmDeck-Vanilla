package app.gamenative.ui.screen.wow.assistant

import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import com.winlator.winhandler.WinHandler
import com.winlator.xserver.XServer
import java.util.Locale
import java.util.function.BooleanSupplier

/** Delivers only the structured chat actions supported by the assistant contract. */
internal object AssistantGameInput {
    private val mainHandler = Handler(Looper.getMainLooper())
    fun send(
        xServer: XServer,
        winHandler: WinHandler,
        action: AssistantAction.SendChat,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        val command = chatCommand(action)
        if (command == null) onComplete(false) else deliver(xServer, winHandler, command, isCurrent, onComplete)
    }

    fun chatCommand(action: AssistantAction.SendChat): String? = when (action.channel.lowercase()) {
            "party" -> "/p ${action.text}"
            "raid" -> "/raid ${action.text}"
            "guild" -> "/guild ${action.text}"
            "whisper" -> action.recipient?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) && !it.startsWith("/") }
                ?.let { "/w $it ${action.text}" }
            "reply" -> "/r ${action.text}"
            "general" -> "/1 ${action.text}"
            else -> null
        }

    fun addWaypoint(
        xServer: XServer,
        winHandler: WinHandler,
        action: AssistantAction.AddWaypoint,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        if (action.mapId <= 0 || !action.x.isFinite() || action.x !in 0.0..100.0 ||
            !action.y.isFinite() || action.y !in 0.0..100.0 || action.name.isBlank() ||
            action.name.contains('\n') || action.name.contains('\r')) {
            onComplete(false)
            return
        }
        val command = String.format(Locale.US, "/tomtomway #%d %.6f %.6f %s", action.mapId, action.x, action.y, action.name)
        deliver(xServer, winHandler, command, isCurrent, onComplete)
    }

    private fun deliver(
        xServer: XServer,
        winHandler: WinHandler,
        command: String,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        if (!isCurrent()) {
            onComplete(false)
            return
        }
        winHandler.setClipboardData(command, BooleanSupplier { isCurrent() }, { transferred ->
            mainHandler.post {
                if (!transferred || !isCurrent()) {
                    onComplete(false)
                } else {
                    try {
                        // Slash opens chat if closed; Ctrl+A also replaces any existing input.
                        if (!sendIfCurrent(xServer, isCurrent) { tap(xServer, KeyEvent.KEYCODE_SLASH) } ||
                            !sendIfCurrent(xServer, isCurrent) {
                                keyEvent(xServer, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT)
                                tap(xServer, KeyEvent.KEYCODE_A)
                                keyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT)
                                keyEvent(xServer, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT)
                                tap(xServer, KeyEvent.KEYCODE_V)
                                keyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT)
                            } ||
                            !sendIfCurrent(xServer, isCurrent) { tap(xServer, KeyEvent.KEYCODE_ENTER) }
                        ) {
                            onComplete(false)
                        } else {
                            onComplete(true)
                        }
                    } catch (_: RuntimeException) {
                        onComplete(false)
                    }
                }
            }
        })
    }

    private fun sendIfCurrent(xServer: XServer, isCurrent: () -> Boolean, send: () -> Unit): Boolean {
        if (!isCurrent()) return false
        send()
        return isCurrent()
    }

    private fun tap(xServer: XServer, keyCode: Int) {
        keyEvent(xServer, KeyEvent.ACTION_DOWN, keyCode)
        keyEvent(xServer, KeyEvent.ACTION_UP, keyCode)
    }

    private fun keyEvent(xServer: XServer, action: Int, keyCode: Int) {
        xServer.keyboard.onKeyEvent(KeyEvent(action, keyCode))
    }
}
