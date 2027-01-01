package app.gamenative.ui.screen.wow

import java.io.File
import java.util.concurrent.CancellationException
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VanillaHdManagerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun officialManifestMatchesIndexAndExactHttpLengths() {
        val standard = hdPacks(HdMode.STANDARD)
        val ultra = hdPacks(HdMode.ULTRA)
        assertEquals("ABCDEFGHIMPOSTZ".toSet(), standard.map { it.name[6] }.toSet())
        assertEquals(15, standard.size)
        assertEquals(17, ultra.size)
        assertEquals(10091436208L, standard.sumOf { it.bytes })
        assertEquals(11711385880L, ultra.sumOf { it.bytes })
        assertTrue(standard.single { it.name == "patch-T.mpq" }.url.endsWith("/extras/patch-T.mpq"))
        assertEquals(listOf("patch-T.mpq", "patch-U.mpq", "Patch-V.mpq"), (ultra - standard.toSet()).map { it.name })
        val snapshot = (standard + ultra).distinct().joinToString("\n") { "${it.url}:${it.bytes}:${it.sha}" }
        assertEquals("4f5b2f1b05cbcf8f260b1c62bbe1b298763f71e49d5bb3c534b836d2257245af", snapshot.encodeUtf8().sha256().hex())
    }

    private fun pack(name: String, text: String) = HdPack("https://example.org/$name", text.length.toLong(), text.encodeUtf8().sha256().hex())

    @Test fun swapDisableReapplyAndRemoveRestoreOriginals() {
        val data = folder.root
        val a = File(data, "patch-A.mpq").apply { writeText("original") }
        val t = File(data, "patch-T.mpq")
        val u = File(data, "patch-U.mpq")
        val store = File(data, ".realmdeck-hd").apply { mkdir() }
        fun staged(file: File, content: String) = pack(file.name, content).also {
            File(store, "${it.sha}.disabled").writeText(content)
        }
        val shared = staged(a, "hd")
        val standard = listOf(shared, staged(t, "standard"))
        val ultra = listOf(shared, staged(t, "ultra"), staged(u, "U"))
        val manager = HdManager(data) { when (it) {
            HdMode.OFF -> emptyList()
            HdMode.STANDARD -> standard
            HdMode.ULTRA -> ultra
        } }
        manager.apply(HdMode.STANDARD)
        assertEquals("hd", a.readText())
        assertEquals("standard", t.readText())
        File(data, "patch-2.MPQ").writeText("base")
        assertEquals("Exact set verified", manager.checkSet(HdMode.STANDARD))
        val extra = File(data, "Patch-Custom.MPQ").apply { writeText("extra") }
        assertEquals("Extra: Patch-Custom.MPQ", manager.checkSet(HdMode.STANDARD))
        extra.delete()
        u.mkdir() // Force a late move failure, after A and T have changed.
        assertTrue(runCatching { manager.apply(HdMode.ULTRA) }.isFailure)
        assertEquals("standard", t.readText())
        assertEquals(HdMode.STANDARD, manager.active())
        u.delete()
        manager.apply(HdMode.ULTRA)
        assertEquals("ultra", t.readText())
        assertTrue(manager.checkSet(HdMode.STANDARD).contains("Extra: patch-U.mpq"))
        manager.apply(HdMode.OFF)
        assertEquals("original", a.readText())
        assertFalse(u.exists())
        assertEquals(100, manager.percent(HdMode.STANDARD))
        manager.apply(HdMode.STANDARD)
        a.writeText("xx")
        t.delete()
        val report = manager.checkSet(HdMode.STANDARD)
        assertTrue(report.contains("SHA-256 mismatch: patch-A.mpq"))
        assertTrue(report.contains("Missing: patch-T.mpq"))
        manager.remove()
        assertEquals("original", a.readText())
        assertFalse(store.exists())
    }

    @Test fun resumeAfterCancellationAndRejectBadDigestOrInsufficientSpace() {
        MockWebServer().use { server ->
            val file = File(folder.root, "pack.disabled")
            val pack = pack("patch-A.mpq", "abcdef").copy(url = server.url("/patch-A.mpq").toString())
            val files = mapOf(pack to file)
            assertTrue(runCatching { downloadHd(files, 5) {} }.exceptionOrNull()!!.message!!.contains("space"))
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("abc"))
            assertTrue(runCatching {
                downloadHd(files, 6) { if (it == 3L) throw CancellationException() }
            }.exceptionOrNull() is CancellationException)
            server.takeRequest()
            assertFalse(file.exists())
            assertEquals("abc", file.partial().readText())
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 3-5/6").setBody("def"))
            downloadHd(files, 3) {}
            assertEquals("bytes=3-", server.takeRequest().getHeader("Range"))
            assertEquals("abcdef", file.readText())
            file.delete()
            server.enqueue(MockResponse().setBody("broken"))
            assertTrue(runCatching { downloadHd(files, 6) {} }.exceptionOrNull()!!.message!!.contains("SHA-256"))
            assertFalse(file.exists())
            assertFalse(file.partial().exists())
        }
    }
}
