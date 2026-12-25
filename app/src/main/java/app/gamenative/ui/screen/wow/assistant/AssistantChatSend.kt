package app.gamenative.ui.screen.wow.assistant

import android.view.KeyEvent
import com.winlator.xserver.XServer
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class AssistantChatChannel(val label: String) {
    SAY("Say"),
    YELL("Yell"),
    WHISPER("Whisper"),
    GENERAL("General"),
    PARTY("Party"),
    GUILD("Guild"),
    RAID("Raid"),
}

private const val MAX_CHAT_LINE_BYTES = 255
private const val CLIPBOARD_SNAPSHOT_TIMEOUT_MS = 2_000L
private const val CLIPBOARD_READ_TIMEOUT_MS = 5_000L
private const val CHAT_INPUT_SETTLE_MS = 80L

internal enum class AssistantChatSendResult { SENT, TOO_LONG, FAILED }
internal class AssistantChatSendException(val tooLong: Boolean) : Exception()

internal suspend fun sendAssistantChat(
    xServer: XServer,
    channel: AssistantChatChannel,
    text: String,
    recipient: String = "",
    channelId: Int? = null,
    closeChatAfterSend: Boolean = true,
): AssistantChatSendResult {
    val generalChannelId = if (channel == AssistantChatChannel.GENERAL) {
        (channelId ?: assistantGeneralChannel(xServer))?.takeIf { it > 0 } ?: return AssistantChatSendResult.FAILED
    } else {
        null
    }
    val commandLine = chatCommandLine(channel, text, recipient, generalChannelId) ?: return AssistantChatSendResult.FAILED
    if (commandLine.toByteArray(StandardCharsets.UTF_8).size > MAX_CHAT_LINE_BYTES) return AssistantChatSendResult.TOO_LONG
    return submitChatLine(xServer, commandLine, closeChatAfterSend = closeChatAfterSend)
        .let { if (it) AssistantChatSendResult.SENT else AssistantChatSendResult.FAILED }
}

internal suspend fun sendAssistantVoiceCommand(xServer: XServer, text: String): AssistantChatSendResult {
    if (text.isBlank() || text.any { it.isISOControl() || it in '\u2028'..'\u2029' }) {
        return AssistantChatSendResult.FAILED
    }
    val commandLine = "/rdvoz $text"
    if (commandLine.toByteArray(StandardCharsets.UTF_8).size > MAX_CHAT_LINE_BYTES) {
        return AssistantChatSendResult.TOO_LONG
    }
    return submitChatLine(xServer, commandLine, closeChatAfterSend = true)
        .let { if (it) AssistantChatSendResult.SENT else AssistantChatSendResult.FAILED }
}

internal fun isAssistantCharacterName(name: String): Boolean =
    name.length in 1..64 && name.all { it.isLetterOrDigit() || it == '-' || Character.getType(it) == Character.NON_SPACING_MARK.toInt() } &&
        name.first().isLetter() && name.last() != '-' && "--" !in name

internal suspend fun requestAssistantWho(xServer: XServer, name: String): AssistantChatSendResult {
    if (!isAssistantCharacterName(name)) return AssistantChatSendResult.FAILED
    val commandLine = "/who n-\"${name.substringBefore('-')}\""
    if (commandLine.toByteArray(StandardCharsets.UTF_8).size > MAX_CHAT_LINE_BYTES) return AssistantChatSendResult.TOO_LONG
    return submitChatLine(xServer, commandLine, closeChatAfterSend = false).let {
        if (it) AssistantChatSendResult.SENT else AssistantChatSendResult.FAILED
    }
}

private suspend fun submitChatLine(xServer: XServer, commandLine: String, closeChatAfterSend: Boolean): Boolean {
    if (commandLine.toByteArray(StandardCharsets.UTF_8).size > MAX_CHAT_LINE_BYTES) return false
    return try {
        withContext(Dispatchers.Main.immediate) {
            val clipboard = captureClipboard(xServer) ?: return@withContext false
            val selectionManager = xServer.selectionManager
            val clipboardRead = CompletableDeferred<Unit>()
            val generation = selectionManager.setClipboardData(
                commandLine,
                null,
                Runnable { clipboardRead.complete(Unit) },
            )

            try {
                if (!tapKey(xServer, KeyEvent.KEYCODE_SLASH)) return@withContext false
                delay(CHAT_INPUT_SETTLE_MS)
                if (!selectChatInput(xServer)) return@withContext false
                if (!pasteClipboard(xServer)) return@withContext false
                val pasted = withTimeoutOrNull(CLIPBOARD_READ_TIMEOUT_MS) {
                    clipboardRead.await()
                    true
                } ?: false
                if (!pasted) return@withContext false
                delay(CHAT_INPUT_SETTLE_MS)
                if (!tapKey(xServer, KeyEvent.KEYCODE_ENTER)) return@withContext false
                if (closeChatAfterSend && !tapKey(xServer, KeyEvent.KEYCODE_ESCAPE)) return@withContext false
                true
            } finally {
                restoreClipboard(selectionManager, xServer, clipboard, generation, commandLine)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

private fun chatCommandLine(
    channel: AssistantChatChannel,
    text: String,
    recipient: String,
    generalChannelId: Int?,
): String? {
    if (text.isEmpty() || text.any { it.isISOControl() || it in '\u2028'..'\u2029' }) return null
    if (channel == AssistantChatChannel.WHISPER && !isAssistantCharacterName(recipient)) return null

    return when (channel) {
        AssistantChatChannel.SAY -> "/say $text"
        AssistantChatChannel.YELL -> "/yell $text"
        AssistantChatChannel.WHISPER -> "/w $recipient $text"
        AssistantChatChannel.GENERAL -> "/${generalChannelId?.takeIf { it > 0 } ?: return null} $text"
        AssistantChatChannel.PARTY -> "/party $text"
        AssistantChatChannel.GUILD -> "/guild $text"
        AssistantChatChannel.RAID -> "/raid $text"
    }
}

private data class ClipboardSnapshot(val text: String?)

private suspend fun captureClipboard(xServer: XServer): ClipboardSnapshot? {
    val selectionManager = xServer.selectionManager
    val clipboardAtom = selectionManager.clipboardAtom
    val selection = selectionManager.getSelection(clipboardAtom)
    val ownedText = selectionManager.getClipboardData(clipboardAtom)
    if (ownedText != null) return ClipboardSnapshot(String(ownedText, StandardCharsets.UTF_8))
    if (selection.owner == null) return ClipboardSnapshot(null)
    if (selection.owner === xServer.windowManager.rootWindow) return null

    val externalText = withTimeoutOrNull(CLIPBOARD_SNAPSHOT_TIMEOUT_MS) {
        suspendCancellableCoroutine<String?> { continuation ->
            val token = selectionManager.requestIncomingClipboardText { value ->
                if (continuation.isActive) continuation.resume(value)
            }
            continuation.invokeOnCancellation {
                selectionManager.cancelIncomingClipboardText(token)
            }
        }
    } ?: return null
    return ClipboardSnapshot(externalText)
}

private fun restoreClipboard(
    selectionManager: com.winlator.xserver.SelectionManager,
    xServer: XServer,
    snapshot: ClipboardSnapshot,
    generation: Long,
    commandLine: String,
) {
    runCatching {
        synchronized(selectionManager) {
            val clipboardAtom = selectionManager.clipboardAtom
            val currentText = selectionManager.getClipboardData(clipboardAtom)
            if (selectionManager.getSelection(clipboardAtom).owner !== xServer.windowManager.rootWindow ||
                currentText == null || !currentText.contentEquals(commandLine.toByteArray(StandardCharsets.UTF_8))
            ) return@synchronized

            if (snapshot.text == null) {
                selectionManager.releaseClipboardData(generation)
            } else {
                selectionManager.setClipboardData(snapshot.text, null, null)
            }
        }
    }
}

private fun pasteClipboard(xServer: XServer): Boolean {
    if (!sendKeyEvent(xServer, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CTRL_LEFT)) return false
    var controlReleased = false
    val pasted = try {
        tapKey(xServer, KeyEvent.KEYCODE_V)
    } finally {
        controlReleased = sendKeyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT)
    }
    return pasted && controlReleased
}

private fun selectChatInput(xServer: XServer): Boolean {
    if (!tapKey(xServer, KeyEvent.KEYCODE_MOVE_HOME)) return false
    if (!sendKeyEvent(xServer, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT)) return false
    var shiftReleased = false
    val selected = try {
        tapKey(xServer, KeyEvent.KEYCODE_MOVE_END)
    } finally {
        shiftReleased = sendKeyEvent(xServer, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT)
    }
    return selected && shiftReleased
}

private fun tapKey(xServer: XServer, keyCode: Int): Boolean {
    if (!sendKeyEvent(xServer, KeyEvent.ACTION_DOWN, keyCode)) return false
    return sendKeyEvent(xServer, KeyEvent.ACTION_UP, keyCode)
}

private fun sendKeyEvent(xServer: XServer, action: Int, keyCode: Int): Boolean =
    xServer.keyboard.onKeyEvent(KeyEvent(action, keyCode))
