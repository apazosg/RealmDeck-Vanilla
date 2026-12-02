package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal const val FOREVER_PLUS_STATUS_URL = "https://wowforeverplus.net/api/status"

internal object ForeverPlusStatus {
    suspend fun fetchPlayers(): Int? = try {
        request()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun request(): Int? = suspendCancellableCoroutine { continuation ->
        val client = Net.http.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
        val call = client.newCall(Request.Builder().url(FOREVER_PLUS_STATUS_URL).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val players = response.use {
                    runCatching {
                        if (!it.isSuccessful || it.request.url.scheme != "https") return@runCatching null
                        val json = JSONObject(it.body?.string() ?: return@runCatching null)
                        if (json.opt("checked") != true || json.opt("normal") != true) return@runCatching null
                        val value = (json.opt("players") as? Number)?.toDouble() ?: return@runCatching null
                        if (!value.isFinite() || value < 0 || value > Int.MAX_VALUE || value % 1.0 != 0.0) null
                        else value.toInt()
                    }.getOrNull()
                }
                if (continuation.isActive) continuation.resume(players)
            }
        })
    }
}
