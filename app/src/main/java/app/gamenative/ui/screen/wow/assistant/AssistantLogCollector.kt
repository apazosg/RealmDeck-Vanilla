package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import app.gamenative.Diagnostics
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Collects RealmDeckBridge records from the client log files available in the game Logs directory. */
internal object AssistantLogCollector {
    private const val PREFIX = "REALMDECK_TRACE_V1 "
    private const val MAX_LINE_BYTES = 64 * 1024
    private data class FileState(var offset: Long, val partialLine: ByteArrayOutputStream = ByteArrayOutputStream())
    private var logsDirectory: File? = null
    private var states = mutableMapOf<String, FileState>()
    private var requestId: String? = null
    private var nextInventoryMs = 0L
    private var lastInventory: String? = null
    private var activeSession: String? = null
    private val retiredSessions = mutableSetOf<String>()
    private var characterContext: JSONObject? = null
    private var contextOwner: String? = null
    private var contextRevision = 0L

    @Synchronized
    fun start(gameRoot: File) {
        resetAssistantWorldState()
        contextRevision++
        nextInventoryMs = 0L
        lastInventory = null
        logsDirectory = File(gameRoot, "${app.gamenative.ui.screen.wow.WowClientDownloader.FLAVOR_DIR}/Logs")
        states = mutableMapOf()
        logsDirectory?.listFiles()?.filter { it.isFile && it.extension.equals("log", true) }?.forEach {
            states[it.absolutePath] = FileState(it.length())
        }
        requestId = null
        activeSession = null
        retiredSessions.clear()
        characterContext = null
        contextOwner = null
    }

    @Synchronized
    fun observeAttempt(id: String) { requestId = id }

    @Synchronized
    fun characterContextSnapshot(): Pair<String?, JSONObject?> = contextOwner to characterContext?.let { JSONObject(it.toString()) }

    fun inventory(context: Context, root: File, force: Boolean = false) {
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(this) {
            if (!force && now < nextInventoryMs) return
            nextInventoryMs = now + 30_000L
        }
        val files = root.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .filter { it.extension.equals("log", true) && it.isFile }
            .map { JSONObject().put("path", it.relativeTo(root).invariantSeparatorsPath)
                .put("modifiedAtMs", it.lastModified()).put("sizeBytes", it.length()) }
            .sortedBy { it.getString("path") }.toList()
        val signature = JSONArray(files).toString()
        synchronized(this) {
            if (lastInventory == signature) return
            lastInventory = signature
        }
        val id = UUID.randomUUID().toString()
        val pages = files.chunked(100).ifEmpty { listOf(emptyList()) }
        pages.forEachIndexed { index, page ->
            val data = JSONObject().put("files", JSONArray(page)).put("totalFiles", files.size)
                .put("part", index + 1).put("parts", pages.size)
            val event = JSONObject().put("seq", index + 1).put("elapsedMs", 0).put("origin", "android")
                .put("stage", "log_inventory").put("status", "scanned").put("data", data)
            val assistant = JSONObject().put("v", 1).put("requestId", id).put("attemptId", id)
                .put("events", JSONArray().put(event))
            Diagnostics.report(context, "assistant", "assistant.trace", "Inventario de logs de WoW", assistant = assistant)
        }
    }

    @Synchronized
    fun poll(context: Context) {
        val directory = logsDirectory ?: return
        var discoveryError: String? = null
        val files = try {
            val entries = directory.listFiles()
            if (entries == null) {
                discoveryError = if (directory.exists()) "list_unavailable" else "logs_directory_missing"
                emptyList()
            } else entries.filter { it.isFile && it.extension.equals("log", ignoreCase = true) }.sortedBy { it.name }
        } catch (failure: Exception) {
            discoveryError = failure.javaClass.simpleName
            emptyList()
        }
        val inspected = JSONArray()
        var errors = if (discoveryError == null) 0 else 1
        for (file in files) {
            val key = file.absolutePath
            val state = states.getOrPut(key) { FileState(0) }
            var bytesRead = 0L
            var markerLines = 0
            var error: String? = null
            try {
                val size = file.length()
                if (size < state.offset) {
                    state.offset = 0L
                    state.partialLine.reset()
                }
                if (size > state.offset) FileInputStream(file).use { input ->
                    val charset = charsetFor(file)
                    var skipped = 0L
                    while (skipped < state.offset) {
                        val count = input.skip(state.offset - skipped)
                        if (count <= 0) throw java.io.IOException("Unable to seek to log offset")
                        skipped += count
                    }
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytesRead += count
                        state.offset += count
                        var index = 0
                        while (index < count) {
                            val newlineBytes = if (charset == StandardCharsets.UTF_16LE) 2 else if (charset == StandardCharsets.UTF_16BE) 2 else 1
                            val newline = if (newlineBytes == 1) buffer[index] == '\n'.code.toByte()
                                else index + 1 < count && ((charset == StandardCharsets.UTF_16LE && buffer[index] == '\n'.code.toByte() && buffer[index + 1] == 0.toByte()) || (charset == StandardCharsets.UTF_16BE && buffer[index] == 0.toByte() && buffer[index + 1] == '\n'.code.toByte()))
                            if (newline) {
                                val line = state.partialLine.toString(charset.name()).trimStart('\uFEFF', '\u0000')
                                if (acceptLine(context, line, file.name.equals("General.log", ignoreCase = true))) markerLines++
                                state.partialLine.reset()
                                index += newlineBytes
                            } else {
                                if (state.partialLine.size() < MAX_LINE_BYTES) state.partialLine.write(buffer[index].toInt())
                                else state.partialLine.reset()
                                index++
                            }
                        }
                    }
                }
            } catch (failure: Exception) {
                errors++
                error = failure.javaClass.simpleName
            }
            inspected.put(JSONObject().put("name", file.name.take(120)).put("sizeBytes", file.length())
                .put("bytesRead", bytesRead).put("markerLines", markerLines).put("readError", error))
        }
        reportHealth(context, inspected, errors, files.size, discoveryError)
    }

    @Synchronized
    fun stop(context: Context) {
        poll(context)
        resetAssistantWorldState()
        logsDirectory = null
        states.clear()
        requestId = null
        activeSession = null
        retiredSessions.clear()
        characterContext = null
        contextOwner = null
        contextRevision++
    }

    internal fun acceptLine(context: Context, line: String, generalLog: Boolean = true): Boolean {
        val worldMarker = line.indexOf("REALMDECK_WORLD_STATE_V1 ")
        if (worldMarker >= 0) {
            when (line.substring(worldMarker + "REALMDECK_WORLD_STATE_V1 ".length).trim()) {
                "1" -> updateAssistantWorldState(true)
                "0" -> updateAssistantWorldState(false)
            }
            return true
        }
        if (generalLog && acceptSessionOrCharacterLine(line)) return true
        val marker = line.indexOf(PREFIX)
        if (marker < 0) return false
        val record = runCatching { JSONObject(line.substring(marker + PREFIX.length).trim()) }.getOrNull() ?: return false
        if (record.optInt("v") != 1) return false
        val requestId = record.optString("requestId")
        val nonce = record.optString("nonce")
        if (!isUuid(requestId) || !isUuid(nonce)) return false
        val sourceEvent = record.optJSONObject("event") ?: return false
        if (sourceEvent.optInt("seq", -1) < 1 || sourceEvent.optString("stage").isBlank() || sourceEvent.optString("status").isBlank()) return false
        val payload = JSONObject().put("v", 1).put("events", JSONArray().put(sourceEvent))
        AssistantTrace(context, requestId, nonce).importLua(payload.toString(), nonce)
        return true
    }

    private fun acceptSessionOrCharacterLine(line: String): Boolean {
        val marker = line.indexOf("REALMDECK_LATENCY_V1 ")
        if (marker >= 0) {
            val fields = line.substring(marker + "REALMDECK_LATENCY_V1 ".length).trim().split('|')
            if (fields.size == 2 && fields[0] == "boot" && fields[1].isNotBlank()) synchronized(this) {
                val session = fields[1]
                if (session !in retiredSessions && session != activeSession) {
                    activeSession?.let(retiredSessions::add)
                    activeSession = session
                    characterContext = null
                    contextOwner = null
                    contextRevision++
                }
            }
            return true
        }
        val contextMarker = line.indexOf("REALMDECK_CONTEXT_V1 ")
        if (contextMarker < 0) return false
        val record = runCatching { JSONObject(line.substring(contextMarker + "REALMDECK_CONTEXT_V1 ".length).trim()) }.getOrNull() ?: return true
        val session = record.optString("session")
        val event = record.optString("event")
        val source = record.optJSONObject("context") ?: return true
        synchronized(this) {
            if (session != activeSession || session in retiredSessions || event.isBlank()) return true
            val name = source.optString("name").takeIf { it.isNotBlank() } ?: return true
            if (characterContext?.optString("name") != name) contextRevision++
            val snapshot = JSONObject().put("name", name)
            listOf("class", "race", "specialization", "level", "zone", "subzone").forEach { field ->
                if (source.has(field) && !source.isNull(field)) snapshot.put(field, source.get(field))
            }
            characterContext = snapshot
            contextOwner = "$session|$contextRevision|$name"
        }
        return true
    }

    private fun charsetFor(file: File): Charset {
        FileInputStream(file).use { input ->
            val first = input.read()
            val second = input.read()
            if (first == 0xFF && second == 0xFE) return StandardCharsets.UTF_16LE
            if (first == 0xFE && second == 0xFF) return StandardCharsets.UTF_16BE
            if (second == 0 && first >= 0) return StandardCharsets.UTF_16LE
            if (first == 0 && second >= 0) return StandardCharsets.UTF_16BE
        }
        return StandardCharsets.UTF_8
    }

    private fun reportHealth(context: Context, files: JSONArray, errors: Int, fileCount: Int, discoveryError: String?) {
        val id = requestId ?: return
        requestId = null
        val event = JSONObject().put("seq", 1).put("elapsedMs", 0).put("origin", "android")
            .put("stage", "log_reader").put("status", if (errors == 0) "scanned" else "read_error")
            .put("data", JSONObject().put("filesFound", fileCount).put("files", files)
                .put("readErrors", errors).put("discoveryError", discoveryError))
        val assistant = JSONObject().put("v", 1).put("requestId", id).put("attemptId", id).put("events", JSONArray().put(event))
        Diagnostics.report(context, "assistant", "assistant.trace", "Salud del lector de trazas", assistant = assistant)
    }

    private fun isUuid(value: String) = runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
}
