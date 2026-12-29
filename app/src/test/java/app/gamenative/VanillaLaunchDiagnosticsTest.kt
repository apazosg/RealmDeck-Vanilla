package app.gamenative

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.winlator.core.envvars.EnvVars
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VanillaLaunchDiagnosticsTest {
    private data class Outcome(val error: Throwable?, val event: String, val data: Map<String, Any>)
    private val outcomes = mutableListOf<Outcome>()
    private val phases = mutableListOf<String>()
    private var outcomeLatch = CountDownLatch(1)

    private val testReporter = object : VanillaLaunchDiagnostics.Reporter {
        override fun breadcrumb(phase: String) { phases += phase }
        override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) {
            outcomes += Outcome(error, event, data)
            outcomeLatch.countDown()
        }
    }

    private fun awaitOutcome(): Outcome {
        assertTrue("diagnostic report timed out", outcomeLatch.await(5, TimeUnit.SECONDS))
        return outcomes.last()
    }

    @After
    fun resetReporter() {
        VanillaLaunchDiagnostics.reporter = null
    }

    @Test
    fun preparationFailureIncludesPhaseAndSafeExtras() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val failure = IllegalStateException("prep")
        VanillaLaunchDiagnostics.begin(mapOf("model" to "device"))
        VanillaLaunchDiagnostics.breadcrumb("component_preparation", "in_progress")
        VanillaLaunchDiagnostics.preparationFailed(failure)

        val outcome = awaitOutcome()
        assertEquals(failure, outcome.error)
        assertEquals("launch_failed", outcome.event)
        assertEquals("component_preparation", outcome.data["last_phase"])
        assertEquals("in_progress", outcome.data["last_status"])
        assertEquals("device", outcome.data["model"])
        assertTrue(outcome.data["elapsed_ms"] is Long)
    }

    @Test
    fun firstFrameCompletesLaunchAndSuppressesLaterExit() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        assertTrue(VanillaLaunchDiagnostics.isPending())
        VanillaLaunchDiagnostics.firstFrame()
        assertFalse(VanillaLaunchDiagnostics.isPending())
        VanillaLaunchDiagnostics.returned(7)

        assertEquals(listOf("launch_requested", "first_frame"), phases)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun preFrameReturnCapturesNumericExitStatusOnce() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.breadcrumb("guest_starting")
        VanillaLaunchDiagnostics.returned(12)
        VanillaLaunchDiagnostics.returned()

        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(null, outcome.error)
        assertEquals(12, outcome.data["guest_exit_status"])
        assertFalse(outcome.data.containsKey("last_status"))
    }

    @Test
    fun deliberateDismissalSuppressesGuestTermination() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.dismiss()
        VanillaLaunchDiagnostics.returned(9)

        assertFalse(VanillaLaunchDiagnostics.isPending())
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun effectiveUpdatesAndLastBoundedLogAreCapturedPerLaunch() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(mapOf("initial" to "yes"))
        val appFiles = createTempDir()
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars("TU_DEBUG=noconform,gmem"), appFiles)!!
        guest.line("first")
        repeat(70) { guest.line("line-$it " + "x".repeat(1024)) }
        guest.terminated(0)

        val outcome = awaitOutcome()
        assertEquals("noconform,gmem", outcome.data["TU_DEBUG"])
        val log = outcome.data["_launch_log"] as String
        assertTrue(log.toByteArray(Charsets.UTF_8).size <= 64 * 1024)
        assertTrue(log.contains("line-69"))
        assertFalse(log.contains("first"))

        VanillaLaunchDiagnostics.begin(emptyMap())
        val second = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        second.line("second attempt")
        outcomeLatch = CountDownLatch(1)
        second.terminated(0)
        assertEquals("second attempt\n", awaitOutcome().data["_launch_log"])
        appFiles.deleteRecursively()
    }

    @Test
    fun adrenoTurnipDebugReplacesSysmemWithoutChangingOtherFlags() {
        assertEquals("noconform,nolrz,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform,sysmem,nolrz"))
        assertEquals("gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("sysmem"))
        assertEquals("noconform,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform,gmem"))
        assertEquals("noconform,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform, gmem, SYSMEM, gmem"))
    }

    @Test
    fun guestTerminationIsBoundToItsLaunchAndRedactsSecrets() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val appFiles = createTempDir()
        VanillaLaunchDiagnostics.begin(emptyMap())
        val stale = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        VanillaLaunchDiagnostics.begin(emptyMap())
        val current = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        stale.terminated(9)
        current.started(42)
        current.line("token=abc123 /data/user/0/app/private Vulkan error")
        current.terminated(139)

        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(139, outcome.data["guest_exit_status"])
        assertEquals(11, outcome.data["guest_signal"])
        assertEquals(42, outcome.data["guest_pid"])
        assertTrue((outcome.data["_launch_log"] as String).contains("token=<redacted> <app-private>"))
        assertEquals("password=<redacted>", VanillaLaunchDiagnostics.redact("password=hunter2"))
        appFiles.deleteRecursively()
    }

    @Test
    fun execFailureIsReportedAsLaunchFailureWithStatus() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val appFiles = createTempDir()
        VanillaLaunchDiagnostics.begin(emptyMap())
        val driver = appFiles.resolve("contents/adrenotools/turnip").apply { mkdirs() }
        driver.resolve("driver.so").writeText("abc")
        val env = EnvVars().apply {
            put("ADRENOTOOLS_DRIVER_PATH", driver.absolutePath)
            put("ADRENOTOOLS_DRIVER_NAME", "driver.so")
            put("VK_ICD_FILENAMES", "/data/user/0/app/wrapper_icd.json")
            put("MESA_VK_WSI_DEBUG", "sw")
            put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1")
            put("UNRELATED_PASSWORD", "do-not-collect")
        }
        val guest = VanillaLaunchDiagnostics.prepareGuest(env, appFiles)!!
        guest.started(73)
        guest.terminated(-1)

        val outcome = awaitOutcome()
        assertEquals("launch_failed", outcome.event)
        assertEquals(-1, outcome.data["guest_exit_status"])
        assertEquals(73, outcome.data["guest_pid"])
        assertEquals("sw", outcome.data["MESA_VK_WSI_DEBUG"])
        assertEquals("1", outcome.data["WRAPPER_NO_PATCH_OPCONSTCOMP"])
        assertEquals("wrapper_icd.json", outcome.data["VK_ICD_FILENAMES"])
        assertFalse(outcome.data.containsKey("UNRELATED_PASSWORD"))
        assertEquals("not_observed", outcome.data["adrenotools_driver_load"])
        assertEquals(mapOf("driver.so" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), outcome.data["adrenotools_driver_sha256"])
        appFiles.deleteRecursively()
    }
}
