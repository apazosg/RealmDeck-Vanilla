package app.gamenative.ui.screen.wow

import android.content.Context
import app.gamenative.utils.Net
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class ClassicForeverStatusStoreTest {
    @Test
    fun failedRefreshReturnsAndPreservesPreviouslyPersistedValidatedSnapshot() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        clearPreferences(context)
        val responses = AtomicBoolean(false)
        installHttpClient(OkHttpClient.Builder().addInterceptor { chain ->
            if (responses.compareAndSet(false, true)) {
                successfulResponse(chain.request())
            } else {
                throw IOException("offline")
            }
        }.build())
        try {
            val first = ClassicForeverStatusStore(context).refresh()
            assertNotNull(first)

            val failedRefreshResult = ClassicForeverStatusStore(context).refresh()
            val reloaded = ClassicForeverStatusStore(context).cached()

            assertEquals(first, failedRefreshResult)
            assertEquals(first, reloaded)
            assertEquals("Last good realm", reloaded?.feed?.realmName)
        } finally {
            unmockkObject(Net)
            clearPreferences(context)
        }
    }

    @Test
    fun cancelingInFlightRefreshPropagatesCancellationAndCancelsTransport() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        clearPreferences(context)
        installHttpClient(OkHttpClient.Builder().addInterceptor { chain -> successfulResponse(chain.request()) }.build())
        try {
            val original = ClassicForeverStatusStore(context).refresh()
            assertNotNull(original)

            val interceptorEntered = CountDownLatch(1)
            val releaseInterceptor = CountDownLatch(1)
            val transportCanceled = CountDownLatch(1)
            every { Net.http } returns OkHttpClient.Builder().addInterceptor { chain ->
                interceptorEntered.countDown()
                check(releaseInterceptor.await(5, TimeUnit.SECONDS)) { "test did not release interceptor" }
                if (chain.call().isCanceled()) transportCanceled.countDown()
                successfulResponse(chain.request())
            }.build()

            val refresh = async(Dispatchers.IO) { ClassicForeverStatusStore(context).refresh() }
            assertTrue("refresh did not enter transport", interceptorEntered.await(5, TimeUnit.SECONDS))
            refresh.cancelAndJoin()
            releaseInterceptor.countDown()

            try {
                refresh.await()
                throw AssertionError("Expected cancellation to propagate")
            } catch (_: CancellationException) {
                // Expected.
            }
            assertTrue("OkHttp call was not canceled", transportCanceled.await(5, TimeUnit.SECONDS))
            assertEquals(original, ClassicForeverStatusStore(context).cached())
        } finally {
            unmockkObject(Net)
            clearPreferences(context)
        }
    }

    private fun installHttpClient(client: OkHttpClient) {
        mockkObject(Net)
        every { Net.http } returns client
    }

    private fun successfulResponse(request: okhttp3.Request): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(FEED.toResponseBody(null))
        .build()

    private fun clearPreferences(context: Context) {
        context.getSharedPreferences("classic_forever_status", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private companion object {
        const val FEED = """{"schema":1,"updated":"2026-11-07T19:00:00Z","realm":{"name":"Last good realm"}}"""
    }
}
