package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal const val FOREVER_EU_STATUS_URL = "https://foreverwow.biz"

internal object ForeverEuStatus {
    suspend fun fetchPlayers(): Int? = try {
        request()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    internal fun parsePlayers(html: String): Int? {
        val match = Regex(
            """<div\b[^>]*\bclass\s*=\s*[\"'](?:[^\"']*\s)?fv-realm__online(?:\s[^\"']*)?[\"'][^>]*>\s*<b\b[^>]*>\s*(\d+)\s*</b>""",
            RegexOption.IGNORE_CASE,
        ).find(html) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private suspend fun request(): Int? = suspendCancellableCoroutine { continuation ->
        val client = Net.http.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
        val call = client.newCall(Request.Builder().url(FOREVER_EU_STATUS_URL).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val players = response.use {
                    runCatching {
                        if (!it.isSuccessful || it.request.url.scheme != "https") return@runCatching null
                        parsePlayers(it.body?.string() ?: return@runCatching null)
                    }.getOrNull()
                }
                if (continuation.isActive) continuation.resume(players)
            }
        })
    }
}
