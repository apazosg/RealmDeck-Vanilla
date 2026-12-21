package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import android.util.Base64
import app.gamenative.utils.Net
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

internal sealed interface AssistantChatProposal {
    data class Send(val channel: String, val recipient: String, val text: String) : AssistantChatProposal
    data class Find(val recipient: String) : AssistantChatProposal
    data class Answer(val text: String) : AssistantChatProposal
}

internal class AssistantClient(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("wow_ai_assistant_session", Context.MODE_PRIVATE)
    private val sessionLock = Any()
    private val refreshLock = Mutex()
    private var generation = 0L
    private var session: AssistantSession? = loadSession()

    fun savedSession(): AssistantSession? = synchronized(sessionLock) { session }

    suspend fun requestCode(email: String) = withContext(Dispatchers.IO) {
        post("auth", JSONObject().put("action", "request_code").put("email", email))
        Unit
    }

    suspend fun verifyCode(email: String, code: String): AssistantSession = withContext(Dispatchers.IO) {
        val revision = synchronized(sessionLock) { generation }
        install(parseSession(post("auth", JSONObject().put("action", "verify_code").put("email", email).put("code", code))), revision)
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        val current = synchronized(sessionLock) { session.also { session = null; generation++; preferences.edit().clear().commit() } }
        if (current != null) runCatching { post("auth", JSONObject().put("action", "sign_out"), current.accessToken) }
        Unit
    }

    suspend fun account(): AssistantAccount = withContext(Dispatchers.IO) {
        val current = currentSession()
        val json = accountGet("summary", current)
        val userJson = json.getJSONObject("user")
        val packs = json.getJSONArray("packs")
        synchronized(sessionLock) {
            if (session?.user?.id != current.user.id) throw ApiException("session-invalidated")
        }
        AssistantAccount(
            AssistantUser(userJson.getString("id"), userJson.getString("email")), json.getLong("balance"),
            (0 until packs.length()).map { packs.getJSONObject(it).let { p -> AssistantPack(p.getString("id"), p.getString("label"), p.getLong("credits")) } },
            json.getLong("consumedCredits"),
            json.optJSONObject("eur")?.let { AssistantEurSummary(it.getString("balance"), it.getString("consumed")) },
        )
    }

    suspend fun ledger(cursor: String? = null, userId: String): AssistantLedgerPage = withContext(Dispatchers.IO) {
        val current = currentSession()
        if (current.user.id != userId) throw ApiException("session-invalidated")
        val json = accountGet("ledger", current, cursor)
        synchronized(sessionLock) {
            if (session?.user?.id != userId) throw ApiException("session-invalidated")
        }
        val ledger = json.getJSONArray("ledger")
        AssistantLedgerPage(
            (0 until ledger.length()).map { ledger.getJSONObject(it).let { m ->
                AssistantMovement(
                    m.getString("id"), m.getString("kind"), m.getLong("credits"), m.getString("createdAt"),
                    if (m.has("nominalEUR") && !m.isNull("nominalEUR")) m.getString("nominalEUR") else null,
                    if (m.has("amountEUR") && !m.isNull("amountEUR")) m.getString("amountEUR") else null,
                )
            } },
            if (json.has("nextCursor") && !json.isNull("nextCursor")) json.getString("nextCursor") else null,
        )
    }

    private suspend fun accountGet(view: String, current: AssistantSession, cursor: String? = null): JSONObject {
        val url = BASE + "account?view=$view" + (cursor?.let { "&cursor=${java.net.URLEncoder.encode(it, Charsets.UTF_8.name())}" } ?: "")
        return execute(Request.Builder().url(url).header("Authorization", "Bearer ${current.accessToken}").get().build())
    }

    suspend fun checkout(packId: String, requestId: String): String = withContext(Dispatchers.IO) {
        val current = currentSession()
        post("checkout", JSONObject().put("packId", packId).put("requestId", requestId), current.accessToken).getString("url")
    }

    suspend fun request(
        audio: File,
        mimeType: String,
        durationSeconds: Double,
        requestId: String,
        responseMode: AssistantResponseMode,
        context: String? = null,
        characterContext: JSONObject? = null,
        onAudioChunk: ((ByteArray) -> Unit)? = null,
    ): AssistantReply = withContext(Dispatchers.IO) {
        val current = currentSession()
        val revision = synchronized(sessionLock) { generation }
        val body = JSONObject().put("requestId", requestId).put("responseMode", responseMode.value)
            .apply { context?.let { put("context", it) } }
            .apply { characterContext?.let { put("logCharacterContext", it) } }
            .put("audio", JSONObject().put("base64", Base64.encodeToString(audio.readBytes(), Base64.NO_WRAP))
                .put("mimeType", mimeType).put("durationSeconds", durationSeconds))
        val json = if (responseMode == AssistantResponseMode.VOICE && onAudioChunk != null) {
            streamRequest(body, current.accessToken, requestId, revision, onAudioChunk)
        } else post("requests", body, current.accessToken)
        parseReply(json, requestId, current, revision)
    }

    suspend fun requestText(
        text: String,
        requestId: String,
        context: String? = null,
        characterContext: JSONObject? = null,
    ): AssistantReply = withContext(Dispatchers.IO) {
        if (text.isBlank()) throw ApiException("invalid-request")
        val current = currentSession()
        val revision = synchronized(sessionLock) { generation }
        val body = JSONObject().put("requestId", requestId)
            .put("responseMode", AssistantResponseMode.TEXT.value)
            .put("text", text)
            .apply { context?.let { put("context", it) } }
            .apply { characterContext?.let { put("logCharacterContext", it) } }
        val json = post("requests", body, current.accessToken)
        parseReply(json, requestId, current, revision)
    }

    suspend fun requestChatProposal(
        audio: File,
        durationSeconds: Double,
        defaultChannel: String?,
        defaultRecipient: String,
        contacts: List<AssistantChatContact>,
        whoQuery: String? = null,
        generalChannelId: Int? = null,
    ): AssistantChatProposal = withContext(Dispatchers.IO) {
        val current = currentSession()
        val revision = synchronized(sessionLock) { generation }
        val requestId = UUID.randomUUID().toString()
        val chatContext = JSONObject()
            .apply { defaultChannel?.let { put("defaultChannel", it.lowercase(Locale.ROOT)) } }
            .put("contacts", JSONArray().apply {
                contacts.forEach { contact ->
                    put(JSONObject()
                        .put("name", contact.name)
                        .put("sources", JSONArray(contact.source.split(',')))
                        .put("online", contact.online ?: JSONObject.NULL))
                }
            })
            .apply { defaultRecipient.takeIf { it.isNotBlank() }?.let { put("defaultRecipient", it) } }
            .apply { whoQuery?.let { put("whoQuery", it) } }
            .apply { generalChannelId?.takeIf { it > 0 }?.let { put("generalChannelId", it) } }
        val json = post("requests", JSONObject()
            .put("requestId", requestId)
            .put("responseMode", "text")
            .put("scope", "chat")
            .put("audio", JSONObject()
                .put("base64", Base64.encodeToString(audio.readBytes(), Base64.NO_WRAP))
                .put("mimeType", "audio/wav")
                .put("durationSeconds", durationSeconds))
            .put("chatContext", chatContext), current.accessToken)
        synchronized(sessionLock) {
            if (revision != generation || session?.user?.id != current.user.id) throw ApiException("session-invalidated")
        }
        if (json.optString("requestId") != requestId) throw ApiException("invalid-response")
        val result = json.getJSONObject("result")
        when (result.getString("type")) {
            "send_chat" -> AssistantChatProposal.Send(result.getString("channel"), result.optString("recipient", ""), result.getString("text"))
            "find_player" -> AssistantChatProposal.Find(result.getString("recipient"))
            "answer" -> AssistantChatProposal.Answer(result.getString("text"))
            else -> throw ApiException("invalid-response")
        }
    }

    suspend fun continueAction(
        parentRequestId: String,
        continuation: AssistantContinuation,
        responseMode: AssistantResponseMode,
        outcome: AssistantActionOutcome,
        bridgeStatus: String,
        onAudioChunk: ((ByteArray) -> Unit)? = null,
    ): AssistantReply = withContext(Dispatchers.IO) {
        val current = currentSession()
        val revision = synchronized(sessionLock) { generation }
        val body = JSONObject()
            .put("requestId", continuation.requestId)
            .put("parentRequestId", parentRequestId)
            .put("responseMode", responseMode.value)
            .put("toolResult", JSONObject()
                .put("callId", continuation.callId)
                .put("outcome", outcome.value)
                .put("bridgeStatus", bridgeStatus))
        val json = if (responseMode == AssistantResponseMode.VOICE && onAudioChunk != null) {
            streamRequest(body, current.accessToken, continuation.requestId, revision, onAudioChunk)
        } else post("requests", body, current.accessToken)
        parseReply(json, continuation.requestId, current, revision)
    }

    private fun parseReply(
        json: JSONObject,
        requestId: String,
        current: AssistantSession,
        revision: Long,
    ): AssistantReply {
        synchronized(sessionLock) { if (generation != revision || session?.accessToken != current.accessToken) throw ApiException("session-invalidated") }
        val result = json.getJSONObject("result")
        val action = when (result.getString("type")) {
            "send_chat" -> AssistantAction.SendChat(result.getString("channel"), result.optString("recipient").takeIf { it.isNotEmpty() }, result.getString("text"))
            "game_command" -> AssistantAction.GameCommand(
                result.getString("command"),
                if (result.has("argument") && !result.isNull("argument")) result.getString("argument") else null,
            )
            "add_waypoint" -> {
                val mapIdValue = result.opt("mapId") as? Number ?: throw ApiException("invalid-response")
                val mapIdNumber = mapIdValue.toDouble()
                val x = result.getDouble("x")
                val y = result.getDouble("y")
                if (!mapIdNumber.isFinite() || mapIdNumber % 1.0 != 0.0 || mapIdNumber !in 1.0..Int.MAX_VALUE.toDouble() ||
                    !x.isFinite() || x !in 0.0..100.0 || !y.isFinite() || y !in 0.0..100.0) throw ApiException("invalid-response")
                val sources = result.getJSONArray("sources")
                AssistantAction.AddWaypoint(result.getString("name"), result.getString("map"), mapIdNumber.toInt(), x, y,
                    (0 until sources.length()).map { sources.getJSONObject(it).let { s -> AssistantSource(s.getString("title"), s.getString("url")) } })
            }
            "answer" -> {
                val sources = result.optJSONArray("sources") ?: JSONArray()
                val audioJson = result.optJSONObject("audio")
                AssistantAction.Answer(result.getString("text"), result.getString("language"),
                    (0 until sources.length()).map { sources.getJSONObject(it).let { s -> AssistantSource(s.getString("title"), s.getString("url")) } },
                    audioJson?.let { AssistantAudio(it.getString("base64"), it.getString("mimeType")) })
            }
            else -> throw ApiException("invalid-response")
        }
        if (json.optString("requestId") != requestId) throw ApiException("invalid-response")
        val continuation = json.optJSONObject("continuation")?.let {
            val id = it.getString("requestId")
            val callId = it.getString("callId")
            val validId = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
            if (!validId || id == requestId || callId.isBlank()) throw ApiException("invalid-response")
            AssistantContinuation(id, callId)
        }
        return AssistantReply(requestId, json.getLong("balance"), action, json.optBoolean("audioStreamed"), continuation)
    }

    private suspend fun streamRequest(
        body: JSONObject,
        token: String,
        requestId: String,
        revision: Long,
        onAudioChunk: (ByteArray) -> Unit,
    ): JSONObject {
        val request = Request.Builder().url(BASE + "requests")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/x-ndjson")
            .post(body.toString().toRequestBody(JSON)).build()
        return awaitAssistantStream(Net.http.newCall(request), requestId,
            stillCurrent = { synchronized(sessionLock) { generation == revision && session?.accessToken == token } },
            onAudioChunk = onAudioChunk)
    }

    internal suspend fun awaitAssistantStream(
        call: Call,
        requestId: String,
        stillCurrent: () -> Boolean = { true },
        onAudioChunk: (ByteArray) -> Unit,
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(ApiException("service-unavailable")))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) {
                            val json = runCatching { JSONObject(it.body?.string().orEmpty()) }
                                .getOrElse { throw ApiException("service-unavailable") }
                            throw ApiException(json.optString("error").ifBlank { "service-unavailable" })
                        }
                        val contentType = it.header("Content-Type").orEmpty()
                        if (!contentType.substringBefore(';').trim().equals("application/x-ndjson", ignoreCase = true)) {
                            JSONObject(it.body?.string().orEmpty()).put("audioStreamed", false)
                        } else {
                            val source = it.body?.source() ?: throw ApiException("invalid-response")
                            parseAssistantStream(
                                source,
                                requestId,
                                stillCurrent = { continuation.isActive && stillCurrent() },
                                onAudioChunk = onAudioChunk,
                            )
                        }
                    }
                    if (continuation.isActive) continuation.resume(value)
                } catch (e: CancellationException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                } catch (e: ApiException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(ApiException("service-unavailable")))
                }
            }
        })
    }

    private suspend fun currentSession(): AssistantSession {
        val current = savedSession() ?: throw ApiException("unauthenticated")
        if (current.expiresAt > System.currentTimeMillis() / 1000 + 30) return current
        return refreshLock.withLock {
            val (latest, revision) = synchronized(sessionLock) { (session ?: throw ApiException("unauthenticated")) to generation }
            if (latest.accessToken != current.accessToken) return@withLock latest
            val refreshed = parseSession(post("auth", JSONObject().put("action", "refresh").put("refreshToken", latest.refreshToken)))
            install(refreshed, revision)
        }
    }

    private fun install(value: AssistantSession, expectedGeneration: Long? = null): AssistantSession = synchronized(sessionLock) {
        if (expectedGeneration != null && generation != expectedGeneration) throw ApiException("session-invalidated")
        generation++
        session = value
        preferences.edit().putString("accessToken", value.accessToken).putString("refreshToken", value.refreshToken)
            .putLong("expiresAt", value.expiresAt).putString("userId", value.user.id).putString("email", value.user.email).commit()
        value
    }

    private fun loadSession(): AssistantSession? = runCatching {
        AssistantSession(preferences.getString("accessToken", null)!!, preferences.getString("refreshToken", null)!!,
            preferences.getLong("expiresAt", 0), AssistantUser(preferences.getString("userId", null)!!, preferences.getString("email", null)!!))
    }.getOrNull()

    private fun parseSession(value: JSONObject): AssistantSession {
        val user = value.getJSONObject("user")
        return AssistantSession(value.getString("accessToken"), value.getString("refreshToken"), value.getLong("expiresAt"),
            AssistantUser(user.getString("id"), user.getString("email")))
    }

    private suspend fun post(route: String, body: JSONObject, token: String? = null): JSONObject {
        val builder = Request.Builder().url(BASE + route).post(body.toString().toRequestBody(JSON))
        if (token != null) builder.header("Authorization", "Bearer $token")
        return execute(builder.build())
    }

    private suspend fun execute(request: Request): JSONObject = withContext(Dispatchers.IO) {
        try {
            Net.http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrElse { throw ApiException("invalid-response") }
                if (!response.isSuccessful) throw ApiException(json.optString("error").ifBlank { "service-unavailable" })
                json
            }
        } catch (e: CancellationException) { throw e }
        catch (e: ApiException) { throw e }
        catch (_: Exception) { throw ApiException("service-unavailable") }
    }

    internal class ApiException(val code: String) : IllegalStateException(code)

    private companion object {
        const val BASE = "https://wow-forever-mali-backend.vercel.app/api/assistant/"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

internal fun parseAssistantStream(
    source: BufferedSource,
    requestId: String,
    stillCurrent: () -> Boolean = { true },
    onAudioChunk: (ByteArray) -> Unit,
): JSONObject {
    var streamed = false
    var terminal: JSONObject? = null
    while (true) {
        val line = source.readUtf8Line() ?: break
        if (line.isBlank()) continue
        val event = runCatching { JSONObject(line) }.getOrElse { throw AssistantClient.ApiException("invalid-response") }
        if (terminal != null) throw AssistantClient.ApiException("invalid-response")
        when (event.optString("type")) {
            "audio" -> {
                val pcm = runCatching { Base64.decode(event.getString("data"), Base64.DEFAULT) }
                    .getOrElse { throw AssistantClient.ApiException("invalid-response") }
                if (pcm.isEmpty()) throw AssistantClient.ApiException("invalid-response")
                if (!stillCurrent()) throw AssistantClient.ApiException("session-invalidated")
                onAudioChunk(pcm)
                streamed = true
            }
            "result" -> {
                val finalResponse = event.getJSONObject("response")
                if (finalResponse.optString("requestId") != requestId) throw AssistantClient.ApiException("invalid-response")
                if (streamed && finalResponse.optJSONObject("result")?.optString("type") != "answer") {
                    throw AssistantClient.ApiException("invalid-response")
                }
                terminal = finalResponse.put("audioStreamed", streamed)
            }
            "error" -> throw AssistantClient.ApiException(event.optString("error").ifBlank { "service-unavailable" })
            else -> throw AssistantClient.ApiException("invalid-response")
        }
    }
    return terminal ?: throw AssistantClient.ApiException("invalid-response")
}
