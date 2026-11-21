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
import kotlinx.coroutines.async
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun luaBridgeReturnsCharacterContextAndDispatchesChat() = runBlocking {
        val lua = System.getenv("LUA") ?: listOf("lua", "texlua").firstOrNull { executable(it) }
            ?: error("Assistant bridge lab requires lua or texlua on PATH")
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "tools/assistant-lab/client.lua").isFile }
            ?: error("Cannot locate repository root containing tools/assistant-lab/client.lua")
        val client = File(root, "tools/assistant-lab/client.lua")
        val addon = File(root, "app/src/main/assets/assistant/WoWForeverAssistantBridge.lua")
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
            if (event.keyCode == KeyEvent.KEYCODE_CTRL_LEFT) ctrl = event.action == KeyEvent.ACTION_DOWN
            if (event.action == KeyEvent.ACTION_UP && ctrl && event.keyCode == KeyEvent.KEYCODE_F12) {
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
        every { Diagnostics.report(any(), any(), any(), any(), assistant = any()) } returns Unit
        try {
            val trace = AssistantTrace(RuntimeEnvironment.getApplication(), "bridge-lab")
            val context = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                AssistantGameInput.requestCharacterContext(xServer, "context-lab", trace) { true }
            }
            shadowOf(Looper.getMainLooper()).idleFor(5, java.util.concurrent.TimeUnit.SECONDS)
            val result = context.await()
            assertNotNull("Context response was absent; Lua commands: $commands", result)
            assertEquals("Elwynn Forest", result?.getJSONObject("location")?.optString("zone"))

            AssistantGameInput.send(
                xServer,
                AssistantAction.SendChat("guild", null, "hola"),
                "chat-lab", trace, { true },
            ) { delivered, _ -> status.set(delivered to "") }
            shadowOf(Looper.getMainLooper()).idleFor(8, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(true, status.get()?.first)
            assertEquals("GUILD hola", clientCommand(input, output, "effect"))
            verify(atLeast = 1) {
                selection.setClipboardData(match { it.startsWith("chat|1|chat-lab|") && it.contains("|guild|686f6c61") }, any(), any())
            }
        } finally {
            input.close()
            process.destroyForcibly()
            unmockkObject(Diagnostics)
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

    private var clipboardGeneration = 0L
    private var incomingToken = 0L
}
