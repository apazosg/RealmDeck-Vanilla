package app.gamenative

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VanillaLaunchDiagnosticsTest {
    private data class Outcome(val error: Throwable?, val event: String, val data: Map<String, Any>)
    private val outcomes = mutableListOf<Outcome>()
    private val phases = mutableListOf<String>()

    private val testReporter = object : VanillaLaunchDiagnostics.Reporter {
        override fun breadcrumb(phase: String) { phases += phase }
        override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) {
            outcomes += Outcome(error, event, data)
        }
    }

    @After
    fun resetReporter() {
        VanillaLaunchDiagnostics.reporter = null
    }

    @Test
    fun preparationFailureIncludesPhaseAndSafeExtras() {
        VanillaLaunchDiagnostics.reporter = testReporter
        val failure = IllegalStateException("prep")
        VanillaLaunchDiagnostics.begin(mapOf("model" to "device"))
        VanillaLaunchDiagnostics.breadcrumb("component_preparation", "in_progress")
        VanillaLaunchDiagnostics.preparationFailed(failure)

        assertEquals(1, outcomes.size)
        assertEquals(failure, outcomes.single().error)
        assertEquals("launch_failed", outcomes.single().event)
        assertEquals("component_preparation", outcomes.single().data["last_phase"])
        assertEquals("in_progress", outcomes.single().data["last_status"])
        assertEquals("device", outcomes.single().data["model"])
        assertTrue(outcomes.single().data["elapsed_ms"] is Long)
    }

    @Test
    fun firstFrameCompletesLaunchAndSuppressesLaterExit() {
        VanillaLaunchDiagnostics.reporter = testReporter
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
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.breadcrumb("guest_starting")
        VanillaLaunchDiagnostics.returned(12)
        VanillaLaunchDiagnostics.returned()

        assertEquals(1, outcomes.size)
        assertEquals("launch_returned_to_launcher", outcomes.single().event)
        assertEquals(null, outcomes.single().error)
        assertEquals(12, outcomes.single().data["guest_exit_status"])
        assertFalse(outcomes.single().data.containsKey("last_status"))
    }

    @Test
    fun deliberateDismissalSuppressesGuestTermination() {
        VanillaLaunchDiagnostics.reporter = testReporter
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.dismiss()
        VanillaLaunchDiagnostics.returned(9)

        assertFalse(VanillaLaunchDiagnostics.isPending())
        assertTrue(outcomes.isEmpty())
    }
}
