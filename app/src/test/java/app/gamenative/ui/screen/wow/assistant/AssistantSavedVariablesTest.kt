package app.gamenative.ui.screen.wow.assistant

import app.gamenative.Diagnostics
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AssistantSavedVariablesTest {
    @Test
    fun recoversStartReadyAndOnlyAnAttemptedCopyOnceAfterMissedClipboardAck() {
        val context = RuntimeEnvironment.getApplication()
        val requestId = "123e4567-e89b-42d3-a456-426614174000"
        val nonce = "123e4567-e89b-42d3-a456-426614174001"
        val preferences = context.getSharedPreferences("assistant_saved_variable_receipts", 0)
        preferences.edit().clear().commit()
        val gameRoot = File(context.cacheDir, "assistant-saved-variables-${System.nanoTime()}")
        val savedVariables = File(
            gameRoot,
            "${app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR}/WTF/Account/account/SavedVariables/RealmDeckBridge.lua",
        )
        savedVariables.parentFile?.mkdirs()
        savedVariables.writeText(
            """WoWForeverAssistantBridgeDB = {
                ["$requestId|$nonce"] = {
                    ["nonce"] = "$nonce",
                    ["readyCopyAttempted"] = true,
                    ["readyGenerated"] = true,
                    ["requestId"] = "$requestId",
                    ["startReceived"] = true,
                },
            }
            """.trimIndent(),
        )

        val reports = mutableListOf<JSONObject>()
        mockkObject(Diagnostics)
        every { Diagnostics.report(any(), any(), any(), any(), assistant = any()) } answers {
            reports += JSONObject(arg<JSONObject>(7).toString())
        }
        every { Diagnostics.queueRealmDeckSavedVariables(any(), any(), any()) } returns true
        try {
            AssistantSavedVariables.recover(context, gameRoot)
            AssistantSavedVariables.recover(context, gameRoot)

            assertEquals(1, reports.size)
            val report = reports.single()
            assertEquals(requestId, report.getString("requestId"))
            assertEquals(nonce, report.getString("attemptId"))
            val events = report.getJSONArray("events")
            assertEquals(3, events.length())
            assertEquals("transport", events.getJSONObject(0).getString("stage"))
            assertEquals("started", events.getJSONObject(0).getString("status"))
            assertEquals("acknowledgement", events.getJSONObject(1).getString("stage"))
            assertEquals("ready", events.getJSONObject(1).getString("status"))
            assertEquals("ready_copy", events.getJSONObject(2).getString("stage"))
            assertEquals("attempted", events.getJSONObject(2).getString("status"))
            assertTrue(events.getJSONObject(2).has("bridgeNonce"))
            assertFalse(events.getJSONObject(2).getString("status") == "copied")
        } finally {
            unmockkObject(Diagnostics)
            gameRoot.deleteRecursively()
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun queuesCompleteMalformedSnapshotOnAppearanceAndChangeButNotRepeatedVersion() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences("assistant_saved_variable_receipts", 0)
        preferences.edit().clear().commit()
        val gameRoot = File(context.cacheDir, "assistant-saved-snapshot-${System.nanoTime()}")
        val savedVariables = File(
            gameRoot,
            "${app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR}/WTF/Account/account/SavedVariables/RealmDeckBridge.lua",
        )
        savedVariables.parentFile?.mkdirs()
        val first = "not valid lua\n\u0000complete file".toByteArray()
        val changed = "changed, still malformed\ncomplete file".toByteArray()
        val queued = mutableListOf<ByteArray>()
        mockkObject(Diagnostics)
        every { Diagnostics.queueRealmDeckSavedVariables(any(), any(), any()) } answers {
            queued += arg<ByteArray>(1).copyOf()
            true
        }
        try {
            savedVariables.writeBytes(first)
            AssistantSavedVariables.recover(context, gameRoot, forceSnapshotCheck = true)
            AssistantSavedVariables.recover(context, gameRoot, forceSnapshotCheck = true)
            savedVariables.writeBytes(changed)
            AssistantSavedVariables.recover(context, gameRoot, forceSnapshotCheck = true)

            assertEquals(2, queued.size)
            assertArrayEquals(first, queued[0])
            assertArrayEquals(changed, queued[1])
        } finally {
            unmockkObject(Diagnostics)
            gameRoot.deleteRecursively()
            preferences.edit().clear().commit()
        }
    }
}
