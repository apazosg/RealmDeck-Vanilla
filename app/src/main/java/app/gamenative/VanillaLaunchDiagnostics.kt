package app.gamenative

/** Vanilla-only launch breadcrumbs and one-shot pre-world launch outcomes. */
internal object VanillaLaunchDiagnostics {
    interface Reporter {
        fun breadcrumb(phase: String)
        fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>)
    }

    @Volatile
    internal var reporter: Reporter? = null

    private val lock = Any()
    private var active = false
    private var completed = false
    private var startedAt = 0L
    private var phase = "idle"
    private var status = ""
    private val extras = linkedMapOf<String, Any>()

    internal fun begin(data: Map<String, Any>) = synchronized(lock) {
        active = true
        completed = false
        startedAt = System.nanoTime() / 1_000_000L
        phase = "launch_requested"
        status = ""
        extras.clear()
        extras.putAll(data)
        reporter?.breadcrumb(phase)
    }

    internal fun breadcrumb(nextPhase: String, currentStatus: String? = null) = synchronized(lock) {
        if (!active || completed) return@synchronized
        phase = nextPhase
        if (currentStatus != null) status = currentStatus
        reporter?.breadcrumb(nextPhase)
    }

    internal fun update(data: Map<String, Any>) = synchronized(lock) {
        if (active && !completed) extras.putAll(data)
    }

    internal fun isPending(): Boolean = synchronized(lock) { active && !completed }

    internal fun dismiss() = synchronized(lock) {
        if (active) completed = true
    }

    internal fun preparationFailed(error: Throwable) = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        capture(error, "launch_failed", null)
    }

    internal fun firstFrame() = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        reporter?.breadcrumb("first_frame")
    }

    internal fun returned(exitStatus: Int? = null) = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        capture(null, "launch_returned_to_launcher", exitStatus)
    }

    private fun capture(error: Throwable?, event: String, exitStatus: Int?) {
        val data = LinkedHashMap(extras)
        data["elapsed_ms"] = (System.nanoTime() / 1_000_000L - startedAt).coerceAtLeast(0L)
        data["last_phase"] = phase
        if (status.isNotBlank()) data["last_status"] = status
        if (exitStatus != null) data["guest_exit_status"] = exitStatus
        reporter?.captureFailure(error, event, data)
    }
}
