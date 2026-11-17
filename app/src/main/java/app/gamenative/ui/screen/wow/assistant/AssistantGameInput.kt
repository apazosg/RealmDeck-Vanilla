package app.gamenative.ui.screen.wow.assistant

import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import com.winlator.xserver.XServer
import java.util.Locale

/** Delivers only the structured chat actions supported by the assistant contract. */
internal object AssistantGameInput {
    private val mainHandler = Handler(Looper.getMainLooper())
    val gameCommands = setOf(
        "sit", "kneel", "sleep", "dance", "wave", "salute", "bow", "cheer", "laugh", "thank",
        "pvp", "duel", "yield", "target", "follow", "assist", "invite", "uninvite", "readycheck",
        "roll", "dismount", "mountspecial", "afk", "dnd", "reload", "played", "who",
    )

    fun send(
        xServer: XServer,
        action: AssistantAction.SendChat,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        val command = chatCommand(action)
        if (command == null) onComplete(false) else deliver(xServer, command, isCurrent, onComplete)
    }

    fun chatCommand(action: AssistantAction.SendChat): String? = when (action.channel.lowercase()) {
            "party" -> "/p ${action.text}"
            "raid" -> "/raid ${action.text}"
            "guild" -> "/guild ${action.text}"
            "whisper" -> null
            "reply" -> if (action.recipient.isNullOrBlank()) "/r ${action.text}" else null
            "general" -> "/1 ${action.text}"
            else -> null
        }

    fun gameCommand(action: AssistantAction.GameCommand): String? {
        if (action.command !in gameCommands || action.argument?.any { it == '\n' || it == '\r' } == true) return null
        if (action.command in setOf("duel", "invite") && action.argument != null) return null
        return "/${action.command}${action.argument?.let { " $it" }.orEmpty()}"
    }

    fun executeCommand(
        xServer: XServer,
        action: AssistantAction.GameCommand,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        val command = gameCommand(action)
        if (command == null) onComplete(false) else deliver(xServer, command, isCurrent, onComplete)
    }

    fun addWaypoint(
        xServer: XServer,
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
        deliver(xServer, command, isCurrent, onComplete)
    }

    private fun deliver(
        xServer: XServer,
        command: String,
        isCurrent: () -> Boolean,
        onComplete: (Boolean) -> Unit,
    ) {
        var clipboardGeneration = -1L
        var pasteQueued = false
        var finished = false

        fun completeOnce(delivered: Boolean) {
            if (finished) return
            finished = true
            pasteQueued = false
            if (clipboardGeneration >= 0) {
                xServer.selectionManager.cancelClipboardReadCallbacks(clipboardGeneration)
            }
            onComplete(delivered)
        }

        fun failDelivery() {
            try {
                try {
                    releaseCtrl(xServer)
                } catch (_: RuntimeException) {
                    // Preserve the failed-delivery callback if the X server is closing.
                }
            } finally {
                completeOnce(false)
            }
        }

        fun isActive(): Boolean {
            if (finished) return false
            if (!isCurrent()) {
                completeOnce(false)
                return false
            }
            return true
        }

        mainHandler.post {
            try {
                if (!isActive()) return@post
                clipboardGeneration = xServer.selectionManager.setClipboardData(command, {
                    mainHandler.post retryPasteAfterTargets@{
                        try {
                            if (!pasteQueued || !isActive()) return@retryPasteAfterTargets
                            if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_A) } ||
                                !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_V) }
                            ) completeOnce(false)
                        } catch (_: RuntimeException) {
                            failDelivery()
                        }
                    }
                }) {
                    mainHandler.post enterWhenPasted@{
                        try {
                            if (!pasteQueued || !isActive()) return@enterWhenPasted
                            if (!sendIfCurrent(xServer, isCurrent) { tap(xServer, KeyEvent.KEYCODE_ENTER) }) {
                                completeOnce(false)
                            } else {
                                completeOnce(true)
                            }
                        } catch (_: RuntimeException) {
                            failDelivery()
                        }
                    }
                }
                // Slash opens chat if closed; if already open it only edits the buffer. In both
                // cases Ctrl+A below replaces that buffer before the clipboard paste.
                if (!sendIfCurrent(xServer, isCurrent) { tap(xServer, KeyEvent.KEYCODE_SLASH) }) {
                    completeOnce(false)
                } else {
                    mainHandler.postDelayed({
                        try {
                            if (!isActive()) return@postDelayed
                            if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_A) } ||
                                !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_V) }
                            ) {
                                completeOnce(false)
                            } else {
                                pasteQueued = true
                            }
                        } catch (_: RuntimeException) {
                            failDelivery()
                        }
                    }, 150)
                }
            } catch (_: RuntimeException) {
                failDelivery()
            }
        }
    }

    private fun sendIfCurrent(xServer: XServer, isCurrent: () -> Boolean, send: () -> Unit): Boolean {
        if (!isCurrent()) return false
        send()
        return isCurrent()
    }

    private fun tap(xServer: XServer, keyCode: Int) {
        keyEvent(xServer, KeyEvent.ACTION_DOWN, keyCode)
        try {
            keyEvent(xServer, KeyEvent.ACTION_UP, keyCode)
        } catch (error: RuntimeException) {
            keyEvent(xServer, KeyEvent.ACTION_UP, keyCode)
            throw error
        }
    }

    private fun ctrlTap(xServer: XServer, keyCode: Int) {
        keyEvent(xServer, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT)
        try {
            tap(xServer, keyCode)
        } finally {
            keyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT)
        }
    }

    private fun releaseCtrl(xServer: XServer) {
        keyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT)
    }

    private fun keyEvent(xServer: XServer, action: Int, keyCode: Int) {
        xServer.keyboard.onKeyEvent(KeyEvent(action, keyCode))
    }
}
