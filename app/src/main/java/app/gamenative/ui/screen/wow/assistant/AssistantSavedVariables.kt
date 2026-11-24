package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import app.gamenative.Diagnostics
import app.gamenative.ui.screen.wow.WowClientDownloader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Recovers bridge receipts from WoW's data file without evaluating SavedVariables as Lua. */
internal object AssistantSavedVariables {
    private const val PREFS = "assistant_saved_variable_receipts"
    private const val START_RECEIVED = 1
    private const val READY_GENERATED = 2
    private const val READY_COPY_ATTEMPTED = 4
    private const val RECEIPT_MASK = START_RECEIVED or READY_GENERATED or READY_COPY_ATTEMPTED
    private const val UUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}"
    private val receiptLock = Any()
    private val snapshotLock = Any()
    @Volatile private var lastSnapshotCheckMillis = 0L
    private val assignment = Regex("(?m)^[ \\t]*WoWForeverAssistantBridgeDB[ \\t]*=[ \\t]*\\{")
    private val receiptEntry = Regex("""\[\s*"($UUID)\|($UUID)"\s*\]\s*=\s*\{([^{}]*)\}""", RegexOption.DOT_MATCHES_ALL)

    private data class Receipt(val requestId: String, val nonce: String, val bits: Int)

    fun recover(context: Context, gameRoot: File) {
        recover(context, gameRoot, forceSnapshotCheck = false)
    }

    fun recover(context: Context, gameRoot: File, forceSnapshotCheck: Boolean) {
        val now = android.os.SystemClock.elapsedRealtime()
        val checkSnapshot = forceSnapshotCheck || now - lastSnapshotCheckMillis >= 30_000L
        if (checkSnapshot) lastSnapshotCheckMillis = now
        val accounts = File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/WTF/Account")
            .listFiles()?.filter { it.isDirectory }.orEmpty()
        for (account in accounts) {
            for (fileName in listOf("WoWForeverAssistantBridge.lua", "RealmDeckBridge.lua")) {
                val savedVariables = File(account, "SavedVariables/$fileName")
                if (!savedVariables.isFile) continue
                val sourceBytes = runCatching { savedVariables.readBytes() }.getOrNull() ?: continue
                if (fileName == "RealmDeckBridge.lua" && checkSnapshot) {
                    val digest = MessageDigest.getInstance("SHA-256").digest(sourceBytes).joinToString("") { "%02x".format(it) }
                    val accountKey = MessageDigest.getInstance("SHA-256").digest(account.absolutePath.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    val key = "snapshot_$accountKey"
                    synchronized(snapshotLock) {
                        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        if (preferences.getString(key, null) != digest && Diagnostics.queueRealmDeckSavedVariables(context, sourceBytes, digest)) {
                            preferences.edit().putString(key, digest).commit()
                        }
                    }
                }
                val receipts = runCatching { parse(sourceBytes.toString(Charsets.UTF_8)) }.getOrDefault(emptyList())
                for (receipt in receipts) {
                    val newBits = markNew(context, receipt)
                    if (newBits == 0) continue
                    report(context, receipt, newBits)
                }
            }
        }
    }

    fun markObserved(context: Context, requestId: String, nonce: String, bits: Int) {
        if (bits == 0) return
        synchronized(receiptLock) {
            val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = receiptKey(requestId, nonce)
            val previous = preferences.getInt(key, 0)
            val updated = previous or (bits and RECEIPT_MASK)
            if (updated != previous) preferences.edit().putInt(key, updated).commit()
        }
    }

    private fun markNew(context: Context, receipt: Receipt): Int = synchronized(receiptLock) {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = receiptKey(receipt.requestId, receipt.nonce)
        val previous = preferences.getInt(key, 0)
        val newBits = receipt.bits and RECEIPT_MASK and previous.inv()
        if (newBits != 0) preferences.edit().putInt(key, previous or newBits).commit()
        newBits
    }

    private fun receiptKey(requestId: String, nonce: String) = "receipt_${requestId}_$nonce"

    private fun report(context: Context, receipt: Receipt, bits: Int) {
        val events = JSONArray()
        fun append(stage: String, status: String) {
            events.put(JSONObject()
                .put("seq", events.length() + 1)
                .put("elapsedMs", 0)
                .put("origin", "lua")
                .put("stage", stage)
                .put("status", status)
                .put("bridgeNonce", receipt.nonce)
                .put("data", JSONObject()
                    .put("requestId", receipt.requestId)
                    .put("nonce", receipt.nonce)
                    .put("source", "saved_variables")))
        }
        if (bits and START_RECEIVED != 0) append("transport", "started")
        if (bits and READY_GENERATED != 0) append("acknowledgement", "ready")
        if (bits and READY_COPY_ATTEMPTED != 0) append("ready_copy", "attempted")
        Diagnostics.report(
            context,
            "assistant",
            "assistant.trace",
            "Trazado del asistente recuperado desde SavedVariables",
            assistant = JSONObject()
                .put("v", 1)
                .put("requestId", receipt.requestId)
                .put("attemptId", receipt.nonce)
                .put("events", events),
        )
    }

    private fun parse(source: String): List<Receipt> {
        val assignmentMatch = assignment.find(source) ?: return emptyList()
        val tableStart = assignmentMatch.range.last
        val tableEnd = findTableEnd(source, tableStart) ?: return emptyList()
        val table = source.substring(tableStart + 1, tableEnd)
        return receiptEntry.findAll(table).mapNotNull { match ->
            val requestId = match.groupValues[1]
            val nonce = match.groupValues[2]
            val fields = match.groupValues[3]
            if (stringField(fields, "requestId") != requestId || stringField(fields, "nonce") != nonce) return@mapNotNull null
            var bits = 0
            if (booleanField(fields, "startReceived")) bits = bits or START_RECEIVED
            if (booleanField(fields, "readyGenerated")) bits = bits or READY_GENERATED
            if (booleanField(fields, "readyCopyAttempted")) bits = bits or READY_COPY_ATTEMPTED
            if (bits == 0) null else Receipt(requestId, nonce, bits)
        }.distinctBy { it.requestId to it.nonce }.toList()
    }

    private fun stringField(table: String, name: String): String? =
        Regex("""\[\s*"$name"\s*\]\s*=\s*"($UUID)(?=")""", RegexOption.IGNORE_CASE)
            .find(table)?.groupValues?.get(1)

    private fun booleanField(table: String, name: String): Boolean =
        Regex("""\[\s*"$name"\s*\]\s*=\s*true\b""")
            .containsMatchIn(table)

    private fun findTableEnd(source: String, openBrace: Int): Int? {
        var depth = 0
        var quote: Char? = null
        var escaped = false
        for (index in openBrace until source.length) {
            val character = source[index]
            if (quote != null) {
                if (escaped) escaped = false
                else if (character == '\\') escaped = true
                else if (character == quote) quote = null
                continue
            }
            when (character) {
                '"', '\'' -> quote = character
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        return null
    }
}
