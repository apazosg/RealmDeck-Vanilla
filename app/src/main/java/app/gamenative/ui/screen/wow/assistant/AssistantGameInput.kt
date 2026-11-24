package app.gamenative.ui.screen.wow.assistant

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.winlator.xserver.XServer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

/** Sends the input used by the assistant bridge. */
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
        deliverTypedCommand(xServer, payload, requestId, nonce, isCurrent, onComplete, {}, trace)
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
        deliverTypedCommand(xServer, payload, requestId, nonce, isCurrent, onComplete, {}, trace)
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
        trace.event("action_received", "add_waypoint", JSONObject().put("mapId", action.mapId).put("x", action.x).put("y", action.y).put("name", action.name))
        val payload = String.format(Locale.US, "payload|1|%s|%s|%d|%.6f|%.6f|%s", requestId, nonce,
            action.mapId, action.x, action.y, encodedName)
        deliverTypedCommand(xServer, payload, requestId, nonce, isCurrent, onComplete, onStatus, trace)
    }

    private fun deliverTypedCommand(
        xServer: XServer,
        payload: String,
        requestId: String?,
        nonce: String?,
        isCurrent: () -> Boolean,
        onComplete: (Boolean, String) -> Unit,
        onBridgeStatus: (String) -> Unit,
        trace: AssistantTrace,
    ): () -> Unit {
        val commandNonce = nonce.orEmpty()
        val encoded = hex(payload) + "z"
        var finished = false
        var emitted = 0
        var sampleFailure: String? = null
        val textureStages = linkedSetOf<String>()
        fun complete(delivered: Boolean, status: String) {
            if (finished) return
            finished = true
            trace.event("typed_transport", if (delivered) "acknowledged" else status, JSONObject()
                .put("requestId", requestId).put("nonce", commandNonce).put("status", status)
                .put("keysEmitted", emitted).put("keyCount", encoded.length)
                .put("confirmed", delivered))
            if (status != "ok") onBridgeStatus(status)
            onComplete(delivered, status)
        }
        fun sample() {
            if (finished) return
            AssistantTextureTraceSampler.sample(commandNonce) { stages, terminal, failure ->
                if (finished) return@sample
                if (failure != null) sampleFailure = failure
                val newlySeen = stages - textureStages
                if (newlySeen.isNotEmpty()) {
                    textureStages.addAll(newlySeen)
                    trace.visualMarker(commandNonce, newlySeen)
                }
                if (terminal != null && terminal > 0) {
                    val statuses = listOf(
                        "", "ok", "tomtom_missing", "invalid_waypoint", "api_error", "invalid_chat",
                        "chat_error", "chat_uncertain", "chat_timeout", "command_error", "command_uncertain",
                        "duplicate_mismatch", "dispatch_error", "invalid_command",
                    )
                    val status = statuses.getOrNull(terminal) ?: "unknown_terminal_$terminal"
                    complete(terminal == 1, status)
                } else if (!finished) mainHandler.postDelayed({ sample() }, 250)
            }
        }
        trace.event("typed_transport", "started", JSONObject().put("requestId", requestId)
            .put("nonce", commandNonce).put("payloadKind", payload.substringBefore('|'))
            .put("keyCount", encoded.length))
        mainHandler.post {
            if (finished) return@post
            try {
                if (!isCurrent()) {
                    complete(false, "session_changed")
                    return@post
                }
                ctrlTap(xServer, KeyEvent.KEYCODE_F11)
                trace.event("typed_transport", "field_focused", JSONObject().put("requestId", requestId).put("nonce", commandNonce))
                fun emitBlock() {
                    if (finished) return
                    if (!isCurrent()) {
                        complete(false, "session_changed")
                        return
                    }
                    val end = (emitted + 24).coerceAtMost(encoded.length)
                    try {
                        while (emitted < end) {
                            tap(xServer, keyCode(encoded[emitted]))
                            emitted++
                        }
                        trace.event("typed_transport", "keys_emitted", JSONObject()
                            .put("requestId", requestId).put("nonce", commandNonce)
                            .put("emitted", emitted).put("keyCount", encoded.length))
                        if (emitted < encoded.length) mainHandler.postDelayed({ emitBlock() }, 1)
                        else {
                            trace.event("typed_transport", "typing_finished", JSONObject()
                                .put("requestId", requestId).put("nonce", commandNonce).put("keysEmitted", emitted))
                            sample()
                        }
                    } catch (error: RuntimeException) {
                        trace.event("typed_transport", "error", JSONObject().put("requestId", requestId)
                            .put("nonce", commandNonce).put("keysEmitted", emitted)
                            .put("class", error.javaClass.name).put("message", error.message.orEmpty())
                            .put("stackTrace", error.stackTraceToString()))
                        runCatching { releaseCtrl(xServer) }
                        complete(false, "dispatch_error")
                    }
                }
                emitBlock()
                mainHandler.postDelayed({
                    if (!finished) {
                        trace.event("typed_transport", "timeout_unconfirmed", JSONObject()
                            .put("requestId", requestId).put("nonce", commandNonce)
                            .put("keysEmitted", emitted).put("sampleFailure", sampleFailure))
                        complete(false, "no_ack")
                    }
                }, 15_000)
            } catch (error: RuntimeException) {
                trace.event("typed_transport", "error", JSONObject().put("requestId", requestId)
                    .put("nonce", commandNonce).put("keysEmitted", emitted)
                    .put("class", error.javaClass.name).put("message", error.message.orEmpty())
                    .put("stackTrace", error.stackTraceToString()))
                runCatching { releaseCtrl(xServer) }
                complete(false, "dispatch_error")
            }
        }
        return {
            mainHandler.post { complete(false, "cancelled") }
        }
    }

    private fun keyCode(character: Char): Int = when (character) {
        in '0'..'9' -> KeyEvent.KEYCODE_0 + (character - '0')
        in 'a'..'f' -> KeyEvent.KEYCODE_A + (character - 'a')
        'z' -> KeyEvent.KEYCODE_Z
        else -> error("Unsupported typed transport character: $character")
    }

    fun requestVisualContext(xServer: XServer) = ctrlTap(xServer, KeyEvent.KEYCODE_F10)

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
