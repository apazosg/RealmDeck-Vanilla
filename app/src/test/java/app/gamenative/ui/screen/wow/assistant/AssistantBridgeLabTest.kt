package app.gamenative.ui.screen.wow.assistant

import android.os.Looper
import android.view.KeyEvent
import app.gamenative.Diagnostics
import com.winlator.xserver.Keyboard
import com.winlator.xserver.SelectionManager
import com.winlator.xserver.XServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class AssistantBridgeLabTest {
    @Test
    fun luaBridgeDispatchesChatAndPreservesVisualAck() = runBlocking {
        val lua = System.getenv("LUA") ?: listOf("lua", "texlua").firstOrNull { executable(it) }
            ?: error("Assistant bridge lab requires lua or texlua on PATH")
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "tools/assistant-lab/client.lua").isFile }
            ?: error("Cannot locate repository root containing tools/assistant-lab/client.lua")
        val client = File(root, "tools/assistant-lab/client.lua")
        val addon = File(root, "realmdeck-forever/src/main/assets/assistant/WoWForeverAssistantBridge.lua")
        assertTrue("Lua client not found: $client", client.isFile)
        assertTrue("Addon asset not found: $addon", addon.isFile)
        val process = ProcessBuilder(lua, client.path, addon.path).start()
        val input = BufferedWriter(OutputStreamWriter(process.outputStream))
        val output = BufferedReader(InputStreamReader(process.inputStream))
        val xServer = mockk<XServer>(relaxed = true)
        val selection = mockk<SelectionManager>()
        val keyboard = mockk<Keyboard>()
        XServer::class.java.getField("selectionManager").apply { isAccessible = true }.set(xServer, selection)
        XServer::class.java.getField("keyboard").apply { isAccessible = true }.set(xServer, keyboard)
        var clipboard = ""
        var awaitingTargetRead = false
        var copiedText = ""
        val onTargets = AtomicReference<Runnable?>(null)
        val onPaste = AtomicReference<Runnable?>(null)
        val commands = mutableListOf<String>()
        val status = AtomicReference<Pair<Boolean, String>?>(null)
        var ctrl = false
        var hexTyping = false
        val hexInput = StringBuilder()
        val keyEvents = mutableListOf<KeyEvent>()
        every { selection.setClipboardData(any(), any(), any()) } answers {
            clipboard = firstArg()
            onTargets.set(secondArg())
            onPaste.set(thirdArg())
            awaitingTargetRead = true
            ++clipboardGeneration
        }
        every { selection.requestIncomingClipboardText(any()) } answers {
            firstArg<java.util.function.Consumer<String>>().accept(copiedText)
            ++incomingToken
        }
        every { selection.cancelClipboardReadCallbacks(any()) } returns Unit
        every { selection.releaseClipboardData(any()) } returns Unit
        every { selection.cancelIncomingClipboardText(any()) } returns Unit
        every { keyboard.onKeyEvent(any()) } answers {
            val event = firstArg<KeyEvent>()
            keyEvents += event
            if (event.keyCode == KeyEvent.KEYCODE_CTRL_LEFT) ctrl = event.action == KeyEvent.ACTION_DOWN
            if (event.action == KeyEvent.ACTION_UP && ctrl && event.keyCode == KeyEvent.KEYCODE_F11) {
                clientCommand(input, output, "focushex", commands)
                hexTyping = true
                hexInput.setLength(0)
            } else if (event.action == KeyEvent.ACTION_UP && hexTyping && !ctrl && event.keyCode != KeyEvent.KEYCODE_CTRL_LEFT) {
                val character = keyCharacter(event.keyCode)
                hexInput.append(character)
                if (character == 'z') {
                    clientCommand(input, output, "type $hexInput", commands)
                    clientCommand(input, output, "tick 0.3", commands)
                    hexTyping = false
                }
            } else if (event.action == KeyEvent.ACTION_UP && ctrl && event.keyCode == KeyEvent.KEYCODE_F12) {
                clientCommand(input, output, "focus", commands)
            } else if (event.action == KeyEvent.ACTION_UP && ctrl && event.keyCode == KeyEvent.KEYCODE_V) {
                if (awaitingTargetRead) {
                    awaitingTargetRead = false
                    onTargets.get()?.run()
                } else {
                    clientCommand(input, output, "paste $clipboard", commands)
                    clientCommand(input, output, "tick 0.3", commands)
                    onPaste.get()?.run()
                }
            } else if (event.action == KeyEvent.ACTION_UP && ctrl && event.keyCode == KeyEvent.KEYCODE_C) {
                copiedText = clientCommand(input, output, "copy", commands)
            }
            true
        }
        mockkObject(Diagnostics)
        mockkObject(AssistantTextureTraceSampler)
        every { AssistantTextureTraceSampler.sample(any(), any()) } answers {
            val nonce = firstArg<String>()
            val marker = decodePaintedMarker(clientCommand(input, output, "pixels"))
            val callback = secondArg<(Set<String>, Int?, String?) -> Unit>()
            if (marker == null) callback(emptySet(), null, "marker_not_decoded")
            else if (marker.first != nonce.take(8)) callback(emptySet(), null, "nonce_mismatch")
            else callback(buildSet {
                if (marker.second and 1 != 0) add("start_detected")
                if (marker.second and 2 != 0) add("validation_or_rejection")
                if (marker.second and 4 != 0) add("ready_generated")
                if (marker.second and 8 != 0) add("copy_attempted")
            }, marker.second ushr 4, null)
        }
        every { Diagnostics.report(any(), any(), any(), any(), assistant = any()) } returns Unit
        try {
            val trace = AssistantTrace(RuntimeEnvironment.getApplication(), "bridge-lab")
            val clipboardCalls = clipboardGeneration
            keyEvents.clear()
            AssistantGameInput.send(
                xServer,
                AssistantAction.SendChat("guild", null, "hola"),
                "chat-lab", trace, { true },
            ) { delivered, _ -> status.set(delivered to "") }
            shadowOf(Looper.getMainLooper()).idleFor(8, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("Lua bridge commands: $commands", true, status.get()?.first)
            assertEquals(clipboardCalls, clipboardGeneration)
            val typed = keyEvents.filter { it.action == KeyEvent.ACTION_UP && it.keyCode != KeyEvent.KEYCODE_CTRL_LEFT }
                .drop(1).joinToString("") { keyCharacter(it.keyCode).toString() }
            val chatPayload = String(hexToBytes(typed.dropLast(1)))
            assertTrue(chatPayload.startsWith("chat|1|chat-lab|"))
            assertTrue(chatPayload.endsWith("|guild|686f6c61"))
            assertEquals('z', typed.last())
            verify(exactly = 0) { selection.setClipboardData(any(), any(), any()) }
        } finally {
            try {
                input.close()
            } finally {
                try {
                    process.destroyForcibly()
                } finally {
                    unmockkObject(AssistantTextureTraceSampler)
                    unmockkObject(Diagnostics)
                }
            }
        }
    }

    private fun clientCommand(input: BufferedWriter, output: BufferedReader, command: String, commands: MutableList<String>? = null): String {
        input.write(command)
        input.newLine()
        input.flush()
        val response = output.readLine() ?: error("Lua lab client closed while handling '$command'")
        commands?.add("$command => $response")
        return response
    }

    private fun executable(name: String) = runCatching {
        ProcessBuilder("sh", "-c", "command -v $name").start().waitFor() == 0
    }.getOrDefault(false)

    private fun keyCharacter(keyCode: Int): Char = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + keyCode - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_F -> 'a' + keyCode - KeyEvent.KEYCODE_A
        KeyEvent.KEYCODE_Z -> 'z'
        else -> error("Unexpected transport keycode $keyCode")
    }

    private fun hexToBytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun decodePaintedMarker(pixels: String): Pair<String, Int>? {
        if (pixels.length < 56) return null
        val bytes = pixels.take(56).chunked(8).map { it.toInt(2) }
        if (bytes.first() != 0xD3 || bytes.take(6).fold(0x5A) { checksum, byte -> checksum xor byte } != bytes[6]) return null
        val nonce = bytes.slice(1..4).joinToString("") { it.toString(16).padStart(2, '0') }
        return nonce to bytes[5]
    }

    private var clipboardGeneration = 0L
    private var incomingToken = 0L
}
