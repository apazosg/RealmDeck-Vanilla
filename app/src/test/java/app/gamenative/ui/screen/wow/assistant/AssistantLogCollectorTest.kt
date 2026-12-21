package app.gamenative.ui.screen.wow.assistant

import app.gamenative.Diagnostics
import app.gamenative.ui.screen.wow.WowClientDownloader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AssistantLogCollectorTest {
    @Test
    fun incrementallyCollectsAddonLogEventsWithoutAckOrSavedVariables() {
        val context = RuntimeEnvironment.getApplication()
        val requestId = "123e4567-e89b-42d3-a456-426614174000"
        val nonce = "123e4567-e89b-42d3-a456-426614174001"
        val preferences = context.getSharedPreferences("assistant_lua_log_events", 0)
        preferences.edit().clear().commit()
        val gameRoot = File(context.cacheDir, "assistant-client-log-${System.nanoTime()}")
        val log = File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/Logs/Client.log")
        log.parentFile?.mkdirs()
        log.writeText("existing client log content\n")
        val event = JSONObject()
            .put("seq", 1)
            .put("elapsedMs", 37)
            .put("stage", "transport")
            .put("status", "started")
        val line = "2026-11-21 12:00:00 REALMDECK_TRACE_V1 " + JSONObject()
            .put("v", 1).put("requestId", requestId).put("nonce", nonce).put("event", event)
        Diagnostics.initialize(context)
        val existingReports = Diagnostics.queuedReports(context).map { it.name }.toSet()
        try {
            AssistantLogCollector.start(gameRoot)
            log.appendText("$line\n")
            AssistantLogCollector.poll(context)

            val queued = (0 until 50).firstNotNullOfOrNull {
                Diagnostics.queuedReports(context).firstOrNull { it.name !in existingReports }
                    ?.let { file -> runCatching { JSONObject(file.readText()) }.getOrNull() }
                    ?: run { Thread.sleep(100); null }
            }
            requireNotNull(queued)
            val report = queued.getJSONObject("assistant")
            assertEquals(requestId, report.getString("requestId"))
            assertEquals(nonce, report.getString("attemptId"))
            val collected = report.getJSONArray("events").getJSONObject(0)
            assertEquals("lua", collected.getString("origin"))
            assertEquals("transport", collected.getString("stage"))
            assertEquals("started", collected.getString("status"))
            assertEquals(nonce, collected.getString("bridgeNonce"))
            assertFalse(File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/WTF").exists())

            AssistantLogCollector.poll(context)
            assertEquals(1, Diagnostics.queuedReports(context).count { it.name !in existingReports })
        } finally {
            AssistantLogCollector.stop(context)
            Diagnostics.queuedReports(context).filter { it.name !in existingReports }.forEach(File::delete)
            gameRoot.deleteRecursively()
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun ignoresUnmarkedOrMalformedClientLogLines() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(AssistantLogCollector.acceptLine(context, "C_Log.LogMessage unrelated"))
        assertFalse(AssistantLogCollector.acceptLine(context, "REALMDECK_TRACE_V1 not-json"))
    }

    @Test
    fun worldStateHeartbeatRecoversAfterLeaveAndLeaveHidesAgain() {
        val context = RuntimeEnvironment.getApplication()
        AssistantLogCollector.start(File(context.cacheDir, "world-state-${System.nanoTime()}"))
        try {
            assertTrue(AssistantLogCollector.acceptLine(context, "REALMDECK_WORLD_STATE_V1 1"))
            assertTrue(AssistantWorldState.values.value)
            assertTrue(AssistantLogCollector.acceptLine(context, "REALMDECK_WORLD_STATE_V1 0"))
            assertFalse(AssistantWorldState.values.value)

            // A periodic Lua reconciliation heartbeat restores state even when
            // PLAYER_ENTERING_WORLD was missed by the event/log stream.
            assertTrue(AssistantLogCollector.acceptLine(context, "REALMDECK_WORLD_STATE_V1 1"))
            assertTrue(AssistantWorldState.values.value)
            assertTrue(AssistantLogCollector.acceptLine(context, "REALMDECK_WORLD_STATE_V1 0"))
            assertFalse(AssistantWorldState.values.value)

            assertTrue(AssistantLogCollector.acceptLine(context, "REALMDECK_WORLD_STATE_V1 1"))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(16, java.util.concurrent.TimeUnit.SECONDS)
            assertFalse(AssistantWorldState.values.value)
        } finally {
            AssistantLogCollector.stop(context)
        }
    }

    @Test
    fun readsOnlyLatestActiveSessionCharacterSnapshot() {
        val context = RuntimeEnvironment.getApplication()
        AssistantLogCollector.start(File(context.cacheDir, "character-context-${System.nanoTime()}"))
        try {
            val firstSession = "session-one"
            val secondSession = "session-two"
            fun boot(session: String) = AssistantLogCollector.acceptLine(context, "REALMDECK_LATENCY_V1 boot|$session")
            fun character(session: String, name: String, zone: String) = AssistantLogCollector.acceptLine(
                context,
                "REALMDECK_CONTEXT_V1 " + JSONObject().put("session", session).put("event", "PLAYER_ENTERING_WORLD")
                    .put("context", JSONObject().put("name", name).put("class", "Mage").put("level", 60).put("zone", zone)),
            )
            assertTrue(boot(firstSession))
            assertTrue(character(firstSession, "A", "Elwynn Forest"))
            val (firstOwner, firstSnapshot) = AssistantLogCollector.characterContextSnapshot()
            assertTrue(firstOwner?.startsWith("$firstSession|") == true)
            assertEquals("A", firstSnapshot?.getString("name"))
            assertFalse(firstSnapshot?.has("session") ?: true)

            assertTrue(boot(secondSession))
            assertEquals(null, AssistantLogCollector.characterContextSnapshot().second)
            assertTrue(character(firstSession, "Old", "Durotar"))
            assertEquals(null, AssistantLogCollector.characterContextSnapshot().second)
            assertTrue(character(secondSession, "B", "Dun Morogh"))
            val (secondOwner, secondSnapshot) = AssistantLogCollector.characterContextSnapshot()
            assertTrue(secondOwner?.startsWith("$secondSession|") == true)
            assertEquals("B", secondSnapshot?.getString("name"))
            assertEquals("Dun Morogh", secondSnapshot?.getString("zone"))
            boot(firstSession)
            assertEquals(secondOwner, AssistantLogCollector.characterContextSnapshot().first)
            assertTrue(character(secondSession, "A", "Elwynn Forest"))
            assertTrue(firstOwner != AssistantLogCollector.characterContextSnapshot().first)
        } finally {
            AssistantLogCollector.stop(context)
        }
    }

    @Test
    fun reportsReaderHealthWithoutLuaMarksAndReadsUtf16LogFiles() {
        val context = RuntimeEnvironment.getApplication()
        Diagnostics.initialize(context)
        val existingReports = Diagnostics.queuedReports(context).map { it.name }.toSet()
        val gameRoot = File(context.cacheDir, "assistant-reader-health-${System.nanoTime()}")
        val logDirectory = File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/Logs")
        val clientLog = File(logDirectory, "Client.log")
        val generalLog = File(logDirectory, "General.log")
        logDirectory.mkdirs()
        clientLog.writeText("existing content\n")
        generalLog.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "existing\n".toByteArray(Charsets.UTF_16LE))
        try {
            AssistantLogCollector.start(gameRoot)
            generalLog.appendBytes("new UTF-16 record\n".toByteArray(Charsets.UTF_16LE))
            AssistantLogCollector.observeAttempt("123e4567-e89b-42d3-a456-426614174000")
            AssistantLogCollector.poll(context)

            val queued = (0 until 50).firstNotNullOfOrNull {
                Diagnostics.queuedReports(context).firstOrNull { it.name !in existingReports }
                    ?.let { file -> runCatching { JSONObject(file.readText()) }.getOrNull() }
                    ?: run { Thread.sleep(100); null }
            }
            requireNotNull(queued)
            val assistant = queued.getJSONObject("assistant")
            assertEquals(1, assistant.getInt("v"))
            assertEquals(36, assistant.getString("requestId").length)
            val health = assistant.getJSONArray("events").getJSONObject(0)
            assertEquals("log_reader", health.getString("stage"))
            assertEquals("scanned", health.getString("status"))
            val files = health.getJSONObject("data").getJSONArray("files")
            assertEquals(2, files.length())
            assertEquals(0, files.getJSONObject(0).getInt("markerLines"))
            assertEquals(0, health.getJSONObject("data").getInt("readErrors"))
        } finally {
            AssistantLogCollector.stop(context)
            Diagnostics.queuedReports(context).filter { it.name !in existingReports }.forEach(File::delete)
            gameRoot.deleteRecursively()
        }
    }
}
