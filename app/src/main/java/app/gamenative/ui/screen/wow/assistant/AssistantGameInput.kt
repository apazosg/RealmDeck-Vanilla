package app.gamenative.ui.screen.wow.assistant

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.winlator.xserver.XServer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import org.json.JSONObject
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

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
        requestId: String,
        trace: AssistantTrace,
        isCurrent: () -> Boolean,
        onComplete: (Boolean, String) -> Unit,
    ) {
        val channel = action.channel.lowercase()
        if (chatCommand(action) == null || action.text.any { it == '\n' || it == '\r' } ||
            action.text.toByteArray(StandardCharsets.UTF_8).size > 255) { onComplete(false, "invalid_chat"); return }
        val nonce = UUID.randomUUID().toString()
        val payload = "chat|1|$requestId|$nonce|$channel|${hex(action.text)}"
        trace.event("action_received", "chat", JSONObject().put("channel", channel).put("text", action.text))
        deliver(xServer, "start|1|$requestId|$nonce", isCurrent, onComplete, bridgePayload = payload, requestId = requestId, nonce = nonce, trace = trace)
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
        requestId: String,
        trace: AssistantTrace,
        isCurrent: () -> Boolean,
        onComplete: (Boolean, String) -> Unit,
    ) {
        if (gameCommand(action) == null) { onComplete(false, "invalid_command"); return }
        val nonce = UUID.randomUUID().toString()
        val payload = "command|1|$requestId|$nonce|${action.command}|${hex(action.argument.orEmpty())}"
        trace.event("action_received", "game_command", JSONObject().put("command", action.command).put("argument", action.argument.orEmpty()))
        deliver(xServer, "start|1|$requestId|$nonce", isCurrent, onComplete, bridgePayload = payload, requestId = requestId, nonce = nonce, trace = trace)
    }

    suspend fun requestCharacterContext(
        xServer: XServer,
        requestId: String,
        trace: AssistantTrace,
        isCurrent: () -> Boolean,
    ): JSONObject? = suspendCancellableCoroutine { continuation ->
        var cancelDelivery: (() -> Unit)? = null
        var resumed = false
        fun finish(value: JSONObject?) {
            if (!resumed && continuation.isActive) {
                resumed = true
                continuation.resume(value)
            }
        }
        continuation.invokeOnCancellation { cancelDelivery?.invoke() }
        val nonce = UUID.randomUUID().toString()
        cancelDelivery = deliver(
            xServer,
            "start|1|$requestId|$nonce",
            { continuation.isActive && isCurrent() },
            { delivered, _ -> if (!delivered) finish(null) },
            bridgePayload = "context|1|$requestId|$nonce",
            requestId = requestId,
            nonce = nonce,
            trace = trace,
            contextRead = true,
            onContext = { value -> finish(value) },
        )
    }

    private fun hex(value: String) = value.toByteArray(StandardCharsets.UTF_8)
        .joinToString("") { "%02x".format(Locale.US, it) }

    fun addWaypoint(
        xServer: XServer,
        action: AssistantAction.AddWaypoint,
        requestId: String,
        trace: AssistantTrace,
        isCurrent: () -> Boolean,
        onComplete: (Boolean, String) -> Unit,
        onStatus: (String) -> Unit,
    ) {
        if (action.mapId <= 0 || !action.x.isFinite() || action.x !in 0.0..100.0 ||
            !action.y.isFinite() || action.y !in 0.0..100.0 || action.name.isBlank() ||
            action.name.contains('\n') || action.name.contains('\r')) {
            onStatus("invalid_waypoint")
            onComplete(false, "invalid_waypoint")
            return
        }
        val nonce = UUID.randomUUID().toString()
        val encodedName = action.name.toByteArray(StandardCharsets.UTF_8).joinToString("") { "%02x".format(Locale.US, it) }
        val command = "start|1|$requestId|$nonce"
        trace.event("action_received", "add_waypoint", JSONObject().put("mapId", action.mapId).put("x", action.x).put("y", action.y).put("name", action.name))
        val payload = String.format(Locale.US, "payload|1|%s|%s|%d|%.6f|%.6f|%s", requestId, nonce,
            action.mapId, action.x, action.y, encodedName)
        deliver(xServer, command, isCurrent, onComplete, bridgePayload = payload, requestId = requestId,
            nonce = nonce, onBridgeStatus = onStatus, trace = trace)
    }

    private fun deliver(
        xServer: XServer,
        command: String,
        isCurrent: () -> Boolean,
        onComplete: (Boolean, String) -> Unit,
        bridgePayload: String? = null,
        requestId: String? = null,
        nonce: String? = null,
        onBridgeStatus: (String) -> Unit = {},
        contextRead: Boolean = false,
        trace: AssistantTrace,
        onContext: (JSONObject?) -> Unit = {},
    ): () -> Unit {
        var clipboardGeneration = -1L
        var pasteQueued = false
        var finished = false
        var incomingToken = -1L
        trace.event(if (contextRead) "context_delivery" else "delivery", "started", JSONObject().put("nonce", nonce).put("payloadKind", if (contextRead) "context" else "action"))

        fun completeOnce(delivered: Boolean, bridgeStatus: String? = null) {
            if (finished) return
            finished = true
            pasteQueued = false
            if (clipboardGeneration >= 0) {
                xServer.selectionManager.cancelClipboardReadCallbacks(clipboardGeneration)
                if (contextRead) xServer.selectionManager.releaseClipboardData(clipboardGeneration)
            }
            if (incomingToken >= 0) xServer.selectionManager.cancelIncomingClipboardText(incomingToken)
            trace.event(if (contextRead) "context_delivery" else "delivery", if (delivered) "acknowledged" else bridgeStatus ?: "not_confirmed", JSONObject().put("status", bridgeStatus ?: if (delivered) "ok" else "no_ack").put("nonce", nonce))
            if (bridgeStatus != null) onBridgeStatus(bridgeStatus)
            onComplete(delivered, bridgeStatus ?: if (delivered) "ok" else "no_ack")
        }

        fun failDelivery() {
            try {
                try {
                    releaseCtrl(xServer)
                } catch (error: RuntimeException) {
                    trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                    // Preserve the failed-delivery callback if the X server is closing.
                }
            } finally {
                completeOnce(false)
            }
        }

        fun isActive(): Boolean {
            if (finished) return false
            if (!isCurrent()) {
                trace.event("delivery", "session_changed", JSONObject().put("nonce", nonce))
                completeOnce(false, "session_changed")
                return false
            }
            return true
        }

        fun readBridgeAck(expectReady: Boolean, callback: (String) -> Unit) {
            val deadline = SystemClock.uptimeMillis() + if (expectReady) 2_000 else 6_000
            val prefix = "WFBRIDGE:1:$requestId:$nonce:"
            var acknowledged = false
            var reading = false
            var polls = 0
            fun poll() {
                if (acknowledged || !isActive()) return
                polls++
                if (SystemClock.uptimeMillis() >= deadline) {
                    trace.event(if (expectReady) "bridge_ready" else "bridge_result", "timeout", JSONObject().put("timeoutMs", if (expectReady) 2000 else 6000).put("polls", polls))
                    completeOnce(false, "no_ack")
                    return
                }
                try {
                    if (!reading) {
                        reading = true
                        if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_F12) } ||
                            !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_C) }) {
                            completeOnce(false, "no_ack")
                            return
                        }
                        // Keep a pending X11 read until its callback or the phase deadline, even on slow Wine sessions.
                        mainHandler.postDelayed({
                            if (acknowledged || !isActive()) return@postDelayed
                            try {
                                incomingToken = xServer.selectionManager.requestIncomingClipboardText { ack ->
                                    mainHandler.post {
                                        if (acknowledged || !isActive()) return@post
                                        reading = false
                                        val response = ack?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
                                        val contextPayload = contextRead && response?.startsWith("context:") == true
                                        val traceSeparator = if (contextPayload) -1 else response?.indexOf("|trace:") ?: -1
                                        val status = if (traceSeparator >= 0) response!!.substring(0, traceSeparator) else response
                                        if (traceSeparator >= 0) trace.importLua(response!!.substring(traceSeparator + 7), nonce)
                                        val expected = if (expectReady) "ready" else "ok"
                                        val errors = setOf(
                                            "tomtom_missing", "invalid_waypoint", "api_error", "invalid_chat", "chat_error",
                                            "command_error", "chat_uncertain", "command_uncertain", "duplicate_mismatch",
                                            "dispatch_error", "chat_timeout",
                                        )
                                        val isContextResponse = contextRead &&
                                            (status == "context_error" || status?.startsWith("context:") == true)
                                        if (status != null && (status == expected || status in errors || isContextResponse)) {
                                            acknowledged = true
                                            trace.event(if (expectReady) "bridge_ready" else "bridge_result", if (contextPayload) "context" else status, JSONObject().put("nonce", nonce).put("polls", polls))
                                            try {
                                                callback(status)
                                            } catch (error: RuntimeException) {
                                                trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                                                failDelivery()
                                            }
                                        }
                                    }
                                }
                            } catch (error: RuntimeException) {
                                trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                                failDelivery()
                            }
                        }, 50)
                    }
                    mainHandler.postDelayed({ poll() }, 200)
                } catch (error: RuntimeException) {
                    trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                    failDelivery()
                }
            }
            mainHandler.postDelayed({ poll() }, 100)
        }

        mainHandler.postDelayed({
            if (!finished) {
                trace.event("delivery", "global_timeout", JSONObject().put("timeoutMs", 15000).put("nonce", nonce))
                runCatching { releaseCtrl(xServer) }
                completeOnce(false, "no_ack")
            }
        }, 15_000)

        mainHandler.post {
            try {
                if (!isActive()) return@post
                clipboardGeneration = xServer.selectionManager.setClipboardData(command, {
                    trace.event("clipboard", "initial_copy_callback")
                    mainHandler.post retryPasteAfterTargets@{
                        try {
                            if (!pasteQueued || !isActive()) return@retryPasteAfterTargets
                            if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_A) } ||
                                !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_V) }
                            ) completeOnce(false)
                        } catch (error: RuntimeException) {
                            trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                            failDelivery()
                        }
                    }
                }) {
                    trace.event("clipboard", "initial_paste_callback")
                    mainHandler.post commandPasted@{
                        try {
                            if (!pasteQueued || !isActive()) return@commandPasted
                            if (bridgePayload != null) pasteQueued = false
                            if (bridgePayload == null) {
                                if (!sendIfCurrent(xServer, isCurrent) { tap(xServer, KeyEvent.KEYCODE_ENTER) }) completeOnce(false)
                                else completeOnce(true)
                            } else readBridgeAck(expectReady = true) { status ->
                                    if (status != "ready") {
                                        completeOnce(false, status)
                                    } else {
                                        var payloadPending = true
                                         clipboardGeneration = xServer.selectionManager.setClipboardData(bridgePayload, {
                                             trace.event("clipboard", "payload_copy_callback")
                                            mainHandler.post {
                                                if (payloadPending && isActive() &&
                                                    (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_F12) } ||
                                                        !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_A) } ||
                                                        !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_V) })) {
                                                    completeOnce(false, "no_ack")
                                                }
                                            }
                                         }) {
                                             trace.event("clipboard", "payload_paste_callback")
                                            mainHandler.post {
                                                payloadPending = false
                                                if (isActive()) readBridgeAck(expectReady = false) { result ->
                                                     if (contextRead) {
                                                         val value = result.takeIf { it.startsWith("context:") }
                                                             ?.removePrefix("context:")
                                                             ?.let { raw ->
                                                                  runCatching { JSONObject(raw) }.getOrNull()?.takeIf { json ->
                                                                      (json.opt("v") as? Number)?.toDouble() == 1.0
                                                                  }?.also { json ->
                                                                      trace.importLua(json.optJSONObject("_trace")?.toString(), nonce)
                                                                      json.remove("_trace")
                                                                  }
                                                             }
                                                          completeOnce(value != null, if (value != null) "context" else "context_error")
                                                         onContext(value)
                                                     } else completeOnce(result == "ok", result)
                                                }
                                            }
                                        }
                                        if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_F12) } ||
                                            !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_A) } ||
                                            !sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_V) }) {
                                            completeOnce(false, "no_ack")
                                        }
                                    }
                                }
                        } catch (error: RuntimeException) {
                            trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                            failDelivery()
                        }
                    }
                }
                // A private addon binding focuses its hidden transport edit box without opening chat.
                if (!sendIfCurrent(xServer, isCurrent) { ctrlTap(xServer, KeyEvent.KEYCODE_F12) }) {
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
                        } catch (error: RuntimeException) {
                            trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                            failDelivery()
                        }
                    }, 150)
                }
            } catch (error: RuntimeException) {
                trace.event("delivery_exception", "error", JSONObject().put("class", error.javaClass.name).put("message", error.message.orEmpty()).put("stackTrace", error.stackTraceToString()))
                failDelivery()
            }
        }

        return {
            mainHandler.post {
                if (!finished) {
                    trace.event("delivery", "cancelled", JSONObject().put("nonce", nonce))
                    runCatching { releaseCtrl(xServer) }
                    completeOnce(false, "cancelled")
                }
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
