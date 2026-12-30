package app.gamenative.ui.screen.wow

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class VanillaClientDownloaderTest {
    private lateinit var server: MockWebServer
    private lateinit var directory: File

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        directory = createTempDir(prefix = "vanilla-download-")
    }

    @After fun tearDown() {
        server.shutdown()
        directory.deleteRecursively()
    }

    @Test fun resumesPartialUsingStrictRangeAndIdentity() = runBlocking {
        val content = "abcdefghij".toByteArray()
        val temporary = File(directory, "file.tmp").apply { writeBytes(content.copyOfRange(0, 4)) }
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 4-9/10").setBody("efghij"))
        val progress = mutableListOf<Long>()
        download(temporary, content) { progress += it }
        val request = server.takeRequest()
        assertEquals("bytes=4-", request.getHeader("Range"))
        assertEquals("identity", request.getHeader("Accept-Encoding"))
        assertEquals(4L, progress.first())
        assertEquals(10L, progress.last())
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun keepsConsecutive206SegmentsAndResumesFromEachNewOffset() = runBlocking {
        val content = "abcdefghij".toByteArray()
        val temporary = File(directory, "segmented.tmp").apply { writeBytes("ab".toByteArray()) }
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 2-3/10").setBody("cd"))
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 4-6/10").setBody("efg"))
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 7-9/10").setBody("hij"))
        val progress = mutableListOf<Long>()
        downloadVanillaFile(
            OkHttpClient(), server.url("/file").toString(), temporary, content.size.toLong(), sha1(content),
            onBytes = { progress += it },
            backoff = { throw AssertionError("A complete range segment is not a failed transfer") },
            onMismatch = { throw AssertionError("A complete range segment is not a manifest mismatch") },
        )
        assertEquals(3, server.requestCount)
        assertEquals(listOf("bytes=2-", "bytes=4-", "bytes=7-"), List(3) { server.takeRequest().getHeader("Range") })
        assertEquals(2L, progress.first())
        assertEquals(10L, progress.last())
        assertEquals(progress.sorted(), progress)
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun serverIgnoringRangeRestartsRatherThanAppending() = runBlocking {
        val content = "complete-content".toByteArray()
        val temporary = File(directory, "file.tmp").apply { writeBytes("bad".toByteArray()) }
        server.enqueue(MockResponse().setBody(String(content)))
        val progress = mutableListOf<Long>()
        download(temporary, content) { progress += it }
        assertEquals(0L, progress.first())
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun inconsistent206RestartsFromZero() = runBlocking {
        val content = "abcdefgh".toByteArray()
        val temporary = File(directory, "file.tmp").apply { writeBytes("abcd".toByteArray()) }
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 2-7/8").setBody("cdefgh"))
        server.enqueue(MockResponse().setBody(String(content)))
        download(temporary, content)
        assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
        assertEquals(null, server.takeRequest().getHeader("Range"))
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun rangeNotSatisfiableRestartsFromZero() = runBlocking {
        val content = "abcdefgh".toByteArray()
        val temporary = File(directory, "file.tmp").apply { writeBytes("abcd".toByteArray()) }
        server.enqueue(MockResponse().setResponseCode(416))
        server.enqueue(MockResponse().setBody(String(content)))
        download(temporary, content)
        assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
        assertEquals(null, server.takeRequest().getHeader("Range"))
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun retriesTransientStatusButNot404() = runBlocking {
        val content = "ok".toByteArray()
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody(String(content)))
        download(File(directory, "retry.tmp"), content)
        assertEquals(2, server.requestCount)
        server.enqueue(MockResponse().setResponseCode(404))
        try {
            download(File(directory, "missing.tmp"), content)
            throw AssertionError("Expected 404 failure")
        } catch (_: java.io.IOException) { }
        assertEquals(3, server.requestCount)
    }

    @Test fun resumesAfterSocketCutAtActualPartialLength() = runBlocking {
        val content = "abcdefghij".toByteArray()
        server.enqueue(MockResponse().setBody(String(content)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 5-9/10").setBody("fghij"))
        val temporary = File(directory, "cut.tmp")
        download(temporary, content)
        server.takeRequest()
        val resumed = server.takeRequest()
        assertEquals("bytes=5-", resumed.getHeader("Range"))
        assertArrayEquals(content, temporary.readBytes())
    }

    @Test fun fiveCutsPreservePartialAndUseBoundedBackoff() = runBlocking {
        val content = ByteArray(100) { it.toByte() }
        repeat(5) { server.enqueue(MockResponse().setBody(String(content)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)) }
        val temporary = File(directory, "cut-limit.tmp")
        val delays = mutableListOf<Long>()
        try {
            downloadVanillaFile(OkHttpClient(), server.url("/file").toString(), temporary, content.size.toLong(), sha1(content), {}, { delays += it })
            throw AssertionError("Expected exhausted retries")
        } catch (_: java.io.IOException) { }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L), delays)
        assertTrue(temporary.length() in 1 until content.size.toLong())
    }

    @Test fun cancellationDuringStalledReadPreservesPartialAndStopsCall() = runBlocking {
        val content = ByteArray(100) { 1 }
        server.enqueue(MockResponse().setBody(String(content)).throttleBody(1, 2, java.util.concurrent.TimeUnit.SECONDS))
        val temporary = File(directory, "cancel.tmp")
        val received = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO) {
            downloadVanillaFile(OkHttpClient(), server.url("/file").toString(), temporary, content.size.toLong(), sha1(content),
                onBytes = { if (it > 0) received.complete(Unit) })
        }
        withTimeout(5_000) { received.await() }
        withTimeout(1_000) { job.cancelAndJoin() }
        assertTrue(temporary.length() > 0)
        assertEquals(1, server.requestCount)
    }

    @Test fun rejectsWrongSizeAndSha1WithoutTreatingItAsPublished() = runBlocking {
        val actual = "wrong".toByteArray()
        repeat(5) { server.enqueue(MockResponse().setBody(String(actual))) }
        val temporary = File(directory, "invalid.tmp")
        try {
            downloadVanillaFile(
                client = OkHttpClient(), url = server.url("/file").toString(), temporary = temporary,
                expectedSize = 10, expectedSha1 = sha1("expected!!".toByteArray()), onBytes = {}, backoff = { },
            )
            throw AssertionError("Expected invalid content failure")
        } catch (_: java.io.IOException) { }
        assertEquals(5, server.requestCount)
    }

    @Test fun rejectsFullWrongHashAndOverlongBodyWithValidPrefix() = runBlocking {
        val expected = "right".toByteArray()
        for (body in listOf("wrong", "right-and-extra")) {
            repeat(5) { server.enqueue(MockResponse().setBody(body)) }
            val temporary = File(directory, "invalid.tmp")
            try {
                download(temporary, expected)
                throw AssertionError("Expected verification to reject $body")
            } catch (_: java.io.IOException) { }
        }
        assertEquals(10, server.requestCount)
    }

    @Test fun acceptsShorterCompleteBodyOnlyAfterRefreshedMetadataVerifiesIt() = runBlocking {
        val actual = "new".toByteArray()
        server.enqueue(MockResponse().setBody("new").setHeader("ETag", "new-etag"))
        val temporary = File(directory, "refresh.tmp")
        val etag = downloadVanillaFile(
            OkHttpClient(), server.url("/file").toString(), temporary, 10, sha1("oldcontent".toByteArray()),
            onBytes = {}, backoff = { throw AssertionError("Expected verification without another GET") },
            onMismatch = { actual.size.toLong() to sha1(actual) },
        )
        assertEquals("new-etag", etag)
        assertEquals(1, server.requestCount)
        assertArrayEquals(actual, temporary.readBytes())
    }

    private suspend fun download(file: File, content: ByteArray, onBytes: (Long) -> Unit = {}) {
        downloadVanillaFile(
            client = OkHttpClient(), url = server.url("/file").toString(), temporary = file,
            expectedSize = content.size.toLong(), expectedSha1 = sha1(content), onBytes = onBytes, backoff = { },
        )
    }

    private fun sha1(content: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(content).joinToString("") { "%02x".format(it) }

    private fun assertTrue(value: Boolean) = org.junit.Assert.assertTrue(value)
}
