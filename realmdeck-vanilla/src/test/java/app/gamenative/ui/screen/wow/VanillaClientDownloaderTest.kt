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

    @Test fun manifestRetriesTransportAndTransientHttpThenReturnsOriginalFailureOnExhaustion() = runBlocking {
        val body = """{"build":"test","root":{"type":"dir","name":"","files":[]}}"""
        val delays = mutableListOf<Long>()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setBody(body))
        val manifest = fetchVanillaManifest(OkHttpClient(), server.url("/manifest").toString()) { delays += it }
        assertEquals("test", manifest.build)
        assertEquals(3, server.requestCount)
        assertEquals(listOf(1000L, 2000L), delays)

        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        val failureProgress = VanillaDownloadProgress()
        var exhausted: java.io.IOException? = null
        try {
            fetchVanillaManifest(OkHttpClient(), server.url("/manifest").toString(), failureProgress = failureProgress) { }
        } catch (error: java.io.IOException) { exhausted = error }
        assertEquals("Couldn't retrieve the Vanilla manifest (503)", exhausted?.message)
        assertEquals("manifest", failureProgress.snapshot.phase)
        assertEquals(3, failureProgress.snapshot.attempt)
        assertEquals(3, failureProgress.snapshot.attempts)
        assertEquals(503, failureProgress.snapshot.httpStatus)
        assertEquals(6, server.requestCount)
        val reports = mutableListOf<Map<String, Any>>()
        reportVanillaDownloadFailure(exhausted, failureProgress.snapshot) { error, data ->
            org.junit.Assert.assertSame(exhausted, error)
            reports += data
        }
        assertEquals(1, reports.size)
        assertEquals(503, reports.single()["http_status"])
    }

    @Test fun manifestDoesNotRetryNotFoundAndFailureReportRedactsMessage() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        val delays = mutableListOf<Long>()
        try {
            fetchVanillaManifest(OkHttpClient(), server.url("/manifest").toString()) { delays += it }
            throw AssertionError("Expected manifest 404")
        } catch (error: java.io.IOException) {
            assertEquals("Couldn't retrieve the Vanilla manifest (404)", error.message)
        }
        assertEquals(1, server.requestCount)
        assertEquals(emptyList<Long>(), delays)

        var captured: Map<String, Any>? = null
        reportVanillaDownloadFailure(
            java.io.IOException("alice@example.org: failed /storage/My Games/Private User/WoW.exe (Permission denied)"),
            VanillaDownloadFailureSnapshot(phase = "file", percent = 41, file = "/home/user/game/WoW.exe", bytesWritten = 12, expectedSize = 40),
            VanillaDownloadFailureReporter { _, data -> captured = data },
        )
        assertEquals("file", captured?.get("phase"))
        assertEquals(41, captured?.get("percent"))
        assertEquals(12L, captured?.get("bytes_written"))
        assertEquals(40L, captured?.get("expected_size"))
        assertEquals("WoW.exe", captured?.get("file"))
        assertEquals("[email]: failed [path]", captured?.get("message"))
        assertEquals("Could not open [path]", redactDownloadMessage("Could not open /storage/emulated/0/Games (Alice Smith)/WoW.exe"))
    }

    @Test fun manifestIgnoresRetryAfterZeroAndUsesConfiguredBackoff() = runBlocking {
        val body = """{"build":"test","root":{"type":"dir","name":"","files":[]}}"""
        server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "00"))
        server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setBody(body))
        val delays = mutableListOf<Long>()

        assertEquals("test", fetchVanillaManifest(OkHttpClient(), server.url("/manifest").toString()) { delays += it }.build)
        assertEquals(3, server.requestCount)
        assertEquals(listOf(1000L, 2000L), delays)
    }

    @Test fun manifestRecoversOnSecondAttemptAndCancellationStopsBackoff() = runBlocking {
        val url = server.url("/manifest").toString()
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setBody("""{"build":"second","root":{"type":"dir","files":[]}}"""))
        val delays = mutableListOf<Long>()
        assertEquals("second", fetchVanillaManifest(OkHttpClient(), url) { delays += it }.build)
        assertEquals(listOf(1000L), delays)
        assertEquals(2, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(408))
        try {
            fetchVanillaManifest(OkHttpClient(), url) { throw kotlinx.coroutines.CancellationException("cancelled") }
            throw AssertionError("Expected cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(3, server.requestCount)
    }

    @Test fun manifestRetriesReadTimeoutAndRecoversOnThirdAttempt() = runBlocking {
        val body = """{"build":"recovered","root":{"type":"dir","name":"","files":[]}}"""
        server.enqueue(MockResponse().setBody(body).throttleBody(1, 200, java.util.concurrent.TimeUnit.MILLISECONDS))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setBody(body))
        val delays = mutableListOf<Long>()
        val manifest = fetchVanillaManifest(
            OkHttpClient.Builder().readTimeout(50, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
            server.url("/manifest").toString(),
        ) { delays += it }
        assertEquals("recovered", manifest.build)
        assertEquals(3, server.requestCount)
        assertEquals(listOf(1000L, 2000L), delays)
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

    @Test fun noProgressExhaustsConsecutiveAttemptsWithJitteredBackoff() = runBlocking {
        val content = ByteArray(100) { it.toByte() }
        repeat(5) { server.enqueue(MockResponse().setResponseCode(503)) }
        val temporary = File(directory, "cut-limit.tmp")
        val delays = mutableListOf<Long>()
        try {
            downloadVanillaFile(OkHttpClient(), server.url("/file").toString(), temporary, content.size.toLong(), sha1(content), {}, { delays += it })
            throw AssertionError("Expected exhausted retries")
        } catch (error: java.io.IOException) {
            assertEquals("Couldn't download or verify ${server.url("/file")} after 5 attempts", error.message)
        }
        assertEquals(5, server.requestCount)
        assertEquals(4, delays.size)
        delays.forEachIndexed { index, delay -> assertTrue(delay in (1000L shl index)..(1000L shl index) + 250L) }
    }

    @Test fun retainedProgressResetsConsecutiveFailuresButKeepsTotalCap() = runBlocking {
        val expectedSize = 100L
        val temporary = File(directory, "progress-limit.tmp").apply { writeBytes(byteArrayOf(0)) }
        repeat(20) { index ->
            val start = index + 1
            server.enqueue(
                MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-99/100")
                    .setBody(byteArrayOf(index.toByte()).toString(Charsets.ISO_8859_1)),
            )
        }
        val delays = mutableListOf<Long>()
        try {
            downloadVanillaFile(
                OkHttpClient(), server.url("/file").toString(), temporary, expectedSize,
                sha1(ByteArray(expectedSize.toInt())), {}, { delays += it },
            )
            throw AssertionError("Expected total retry cap")
        } catch (error: java.io.IOException) {
            assertEquals("Couldn't download or verify ${server.url("/file")} after 20 attempts", error.message)
        }
        assertEquals(20, server.requestCount)
        assertEquals(21L, temporary.length())
        assertEquals(19, delays.size)
        assertTrue(delays.all { it in 1000L..1250L })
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
        repeat(6) { server.enqueue(MockResponse().setBody(String(actual))) }
        val temporary = File(directory, "invalid.tmp")
        try {
            downloadVanillaFile(
                client = OkHttpClient(), url = server.url("/file").toString(), temporary = temporary,
                expectedSize = 10, expectedSha1 = sha1("expected!!".toByteArray()), onBytes = {}, backoff = { },
            )
            throw AssertionError("Expected invalid content failure")
        } catch (_: java.io.IOException) { }
        assertEquals(6, server.requestCount)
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

    @Test fun acceptsCompleteBodyAheadOfManifestWhenCallerKeepsItAsUnverified() = runBlocking {
        // Reproduces REALMDECK-VANILLA-7: OctoWoW served 15356 bytes while the manifest said 15355.
        val manifest = ByteArray(15355) { 'a'.code.toByte() }
        val served = manifest + byteArrayOf('b'.code.toByte())
        server.enqueue(MockResponse().setBody(String(served, Charsets.US_ASCII)).setHeader("ETag", "\"override\""))
        val temporary = File(directory, "override.tmp")
        var accepted: Pair<Long, String>? = null
        val etag = downloadVanillaFile(
            OkHttpClient(), server.url("/file").toString(), temporary, manifest.size.toLong(), sha1(manifest),
            onBytes = {}, backoff = { throw AssertionError("Expected acceptance without retry") },
            onMismatch = { null },
            onAcceptMismatch = { written, actual -> accepted = written to actual; true },
        )
        assertEquals("\"override\"", etag)
        assertEquals(1, server.requestCount)
        assertEquals(15356L to sha1(served), accepted)
        assertArrayEquals(served, temporary.readBytes())
    }

    @Test fun stillRejectsMismatchWhenCallerDoesNotKeepIt() = runBlocking {
        val expected = ByteArray(10) { 'a'.code.toByte() }
        val served = ByteArray(10) { 'b'.code.toByte() }
        repeat(5) { server.enqueue(MockResponse().setBody(String(served, Charsets.US_ASCII))) }
        val temporary = File(directory, "strict.tmp")
        try {
            downloadVanillaFile(
                OkHttpClient(), server.url("/file").toString(), temporary, expected.size.toLong(), sha1(expected),
                onBytes = {}, backoff = { },
                onMismatch = { null },
                onAcceptMismatch = { _, _ -> false },
            )
            throw AssertionError("Expected the mismatch to be rejected")
        } catch (_: java.io.IOException) { }
        assertEquals(5, server.requestCount)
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
