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
            var observedReceiptBits = 0
            for (index in 0 until events.length()) {
                val source = events.optJSONObject(index) ?: continue
                val luaSeq = source.optInt("seq", -1)
                if (luaSeq < 1 || bridgeNonce.isNullOrBlank() ||
                    !markLuaEvent(context, requestId, bridgeNonce, luaSeq)) continue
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
                if (source.optString("stage") == "transport" && source.optString("status") == "started") {
                    observedReceiptBits = observedReceiptBits or 1
                }
                if (source.optString("stage") == "acknowledgement" && source.optString("status") == "ready") {
                    observedReceiptBits = observedReceiptBits or 2
                }
            }
            if (imported.length() > 0) {
                if (!bridgeNonce.isNullOrBlank()) {
                    AssistantSavedVariables.markObserved(context, requestId, bridgeNonce, observedReceiptBits)
                }
                report(imported)
            }
        }
    }

    @Synchronized
    fun visualMarker(nonce: String, stages: Set<String>) {
        report(JSONObject().put("seq", ++sequence).put("elapsedMs", SystemClock.elapsedRealtime() - startedAt)
            .put("origin", "lua").put("bridgeNonce", nonce).put("stage", "assistant_texture_trace").put("status", "decoded")
            .put("data", JSONObject().put("stages", JSONArray(stages.toList()))))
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

    private fun markLuaEvent(context: Context, requestId: String, nonce: String, luaSeq: Int): Boolean =
        synchronized(luaEventLock) {
            val preferences = context.applicationContext.getSharedPreferences("assistant_lua_log_events", Context.MODE_PRIVATE)
            val key = "event_${requestId}_${nonce}_$luaSeq"
            if (preferences.getBoolean(key, false)) false
            else preferences.edit().putBoolean(key, true).commit()
        }

    private companion object {
        val luaEventLock = Any()
    }
}
