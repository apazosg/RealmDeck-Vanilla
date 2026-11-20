package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import android.os.SystemClock
import app.gamenative.Diagnostics
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Best-effort, incrementally persisted diagnostics for one processing attempt. */
internal class AssistantTrace(
    private val context: Context,
    val requestId: String,
    val attemptId: String = UUID.randomUUID().toString(),
) {
    private val startedAt = SystemClock.elapsedRealtime()
    private var sequence = 0
    private val luaSequences = mutableSetOf<String>()

    @Synchronized
    fun event(stage: String, status: String, data: JSONObject? = null) {
        runCatching {
            val event = JSONObject()
                .put("seq", ++sequence)
                .put("elapsedMs", (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0))
                .put("origin", "android")
                .put("stage", stage)
                .put("status", status)
            data?.let { event.put("data", it) }
            report(event)
        }
    }

    @Synchronized
    fun importLua(raw: String?, bridgeNonce: String?) {
        runCatching {
            if (raw.isNullOrBlank()) return
            val metadata = JSONObject(raw)
            if (metadata.optInt("v") != 1) return
            val events = metadata.optJSONArray("events") ?: return
            val imported = JSONArray()
            for (index in 0 until events.length()) {
                val source = events.optJSONObject(index) ?: continue
                val luaSeq = source.optInt("seq", -1)
                val eventKey = "$bridgeNonce:$luaSeq"
                if (luaSeq < 1 || !luaSequences.add(eventKey)) continue
                val event = JSONObject()
                    .put("seq", ++sequence)
                    .put("elapsedMs", (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0))
                    .put("origin", "lua")
                    .put("stage", source.optString("stage", "unknown"))
                    .put("status", source.optString("status", "unknown"))
                if (!bridgeNonce.isNullOrBlank()) event.put("bridgeNonce", bridgeNonce)
                if (source.has("durationMs")) event.put("durationMs", source.optDouble("durationMs"))
                val data = source.optJSONObject("data") ?: JSONObject()
                if (source.has("seq")) data.put("luaSeq", source.opt("seq"))
                if (source.has("elapsedMs")) data.put("luaElapsedMs", source.opt("elapsedMs"))
                event.put("data", data)
                imported.put(event)
            }
            if (imported.length() > 0) report(imported)
        }
    }

    private fun report(event: JSONObject) = report(JSONArray().put(event))

    private fun report(events: JSONArray) {
        val metadata = JSONObject().put("v", 1).put("requestId", requestId)
            .put("attemptId", attemptId).put("events", events)
        Diagnostics.report(
            context, "assistant", "assistant.trace", "Trazado de ejecución del asistente",
            assistant = metadata,
        )
    }
}
