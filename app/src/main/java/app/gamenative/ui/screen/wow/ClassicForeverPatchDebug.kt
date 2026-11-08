package app.gamenative.ui.screen.wow

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Sanitized bounded state for the optional Classic Forever overlay diagnostics. */
internal object ClassicForeverPatchDebug {
    enum class Phase {
        NOT_PATCHED,
        WAITING_FOR_LOGIN,
        SEARCHING,
        STORE_FOUND,
        APPLYING,
        PATCHED,
        ERROR,
        ENDED,
    }

    data class Entry(val elapsedMillis: Long, val message: String)
    enum class Operation { FIND, INSPECT, APPLY }
    data class LoginMarker(val label: String, val wallMillis: Long, val monotonicNanos: Long, val source: String, val uncertainty: String)
    data class TimedLoginMark(val elapsedMillis: Long, val monotonicNanos: Long, val outcome: String)
    data class Snapshot(
        val sessionId: Long? = null,
        val originNanos: Long = 0L,
        val entries: List<Entry> = emptyList(),
        val latestLoginError: Int? = null,
        val latestMilestone: String? = null,
        val attempt: Int = 0,
        val loginMarker: LoginMarker? = null,
        val phase: Phase = Phase.NOT_PATCHED,
        val scanReady: Boolean = false,
        val scanRequestMark: TimedLoginMark? = null,
        val loginEnterMark: TimedLoginMark? = null,
    )
    private val ids = AtomicLong()
    private val state = MutableStateFlow(Snapshot())
    val snapshots = state.asStateFlow()

    @Synchronized fun begin(nowNanos: Long = System.nanoTime()): Long {
        ClassicForeverLoginRetry.reset()
        ClassicForeverLoginFlow.reset()
        val id = ids.incrementAndGet()
        state.value = Snapshot(
            sessionId = id,
            originNanos = nowNanos,
            entries = listOf(Entry(0L, "Waiting for explicit login action; memory scan not started")),
            phase = Phase.WAITING_FOR_LOGIN,
        )
        return id
    }

    @Synchronized fun end(id: Long) { if (state.value.sessionId == id) { ClassicForeverLoginRetry.reset(); ClassicForeverLoginFlow.reset(); state.value = Snapshot() } }
    @Synchronized fun reset() { ClassicForeverLoginRetry.reset(); ClassicForeverLoginFlow.reset(); state.value = Snapshot() }

    @Synchronized fun setLatestLoginError(id: Long, code: Int) {
        val current = state.value
        if (current.sessionId == id) state.value = current.copy(latestLoginError = code)
    }

    @Synchronized fun setPhase(id: Long, phase: Phase) {
        val current = state.value
        if (current.sessionId == id) {
            if (phase != Phase.PATCHED) ClassicForeverLoginRetry.reset()
            val milestone = when (phase) {
                Phase.STORE_FOUND -> "Memory store validated"
                Phase.PATCHED -> "Patch verified"
                else -> current.latestMilestone
            }
            state.value = current.copy(phase = phase, latestMilestone = milestone)
        }
    }

    @Synchronized fun setScanReady(id: Long) {
        val current = state.value
        if (current.sessionId == id) {
            val phase = if (current.scanRequestMark == null) Phase.WAITING_FOR_LOGIN else current.phase
            state.value = current.copy(scanReady = true, phase = phase)
        }
    }

    @Synchronized fun recordScanRequested(id: Long, nowNanos: Long = System.nanoTime()) {
        val current = state.value
        if (current.sessionId != id) return
        val mark = TimedLoginMark(elapsed(current.originNanos, nowNanos), nowNanos, "requested")
        state.value = current.copy(
            phase = Phase.SEARCHING,
            scanRequestMark = mark,
            entries = (current.entries + Entry(mark.elapsedMillis, "Memory scan requested by explicit login action")).takeLast(MAX_ENTRIES),
        )
    }

    @Synchronized fun recordLoginEnter(id: Long, outcome: String, nowNanos: Long = System.nanoTime()) {
        val current = state.value
        if (current.sessionId != id) return
        val safeOutcome = outcome.takeIf { it in setOf("accepted", "not accepted", "not attempted") } ?: "not attempted"
        val mark = TimedLoginMark(elapsed(current.originNanos, nowNanos), nowNanos, safeOutcome)
        state.value = current.copy(
            loginEnterMark = mark,
            entries = (current.entries + Entry(mark.elapsedMillis, "Login Enter dispatch ended: $safeOutcome")).takeLast(MAX_ENTRIES),
        )
    }

    @Synchronized fun add(id: Long, message: String, nowNanos: Long = System.nanoTime()) {
        val current = state.value
        if (current.sessionId != id) return
        val elapsed = elapsed(current.originNanos, nowNanos)
        state.value = current.copy(entries = (current.entries + Entry(elapsed, message)).takeLast(MAX_ENTRIES))
    }

    /** Record only parsed, whitelisted event fields; never pass source log text here. */
    @Synchronized fun recordConnectionEvent(id: Long, event: ClassicForeverLoginSignal.Event) {
        val current = state.value
        if (current.sessionId != id) return
        if (event.kind == ClassicForeverLoginSignal.Kind.PRIVATE_GLUE && event.attempt != current.attempt) {
            state.value = current.copy(attempt = event.attempt, latestMilestone = null, latestLoginError = null)
        }
        val updated = state.value
        if (updated.sessionId != id || event.attempt != updated.attempt) return
        val summary = when (event.kind) {
            ClassicForeverLoginSignal.Kind.PRIVATE_GLUE -> "Private Glue observed"
            ClassicForeverLoginSignal.Kind.AUTHENTICATION -> "Authentication result ${event.code}"
            ClassicForeverLoginSignal.Kind.REALM_LIST -> "Realm-list event observed"
            ClassicForeverLoginSignal.Kind.REALM_CONNECTION -> "Realm connection observed"
            ClassicForeverLoginSignal.Kind.IDENTITY_REJECTION -> "Server identity rejection, group ${event.code}"
            ClassicForeverLoginSignal.Kind.FATAL_LOGIN_ERROR -> "Fatal login error ${event.code}"
        }
        val elapsed = ((event.readMonotonicNanos - updated.originNanos).coerceAtLeast(0L)) / NANOS_PER_MILLI
        val entry = Entry(elapsed, "$summary (event ${event.eventWallMillis}, read ${event.readWallMillis})")
        state.value = updated.copy(
            entries = (updated.entries + entry).takeLast(MAX_ENTRIES),
            latestMilestone = summary,
            latestLoginError = if (event.kind == ClassicForeverLoginSignal.Kind.FATAL_LOGIN_ERROR) event.code else updated.latestLoginError,
        )
    }

    /** Explicit reference only; this does not claim to capture the actual Login click. */
    @Synchronized fun markLoginReference(
        id: Long,
        label: String,
        source: String,
        uncertainty: String,
        wallMillis: Long = System.currentTimeMillis(),
        monotonicNanos: Long = System.nanoTime(),
    ) {
        val current = state.value
        if (current.sessionId != id) return
        val safeLabel = label.takeIf { it in setOf("manual estimate", "reference marker") } ?: "reference marker"
        val safeSource = source.takeIf { it in setOf("manual", "host", "instrumented") } ?: "manual"
        val safeUncertainty = uncertainty.take(80).filter { it.isLetterOrDigit() || it in " .,_-" }.ifBlank { "unknown" }
        state.value = current.copy(loginMarker = LoginMarker(safeLabel, wallMillis, monotonicNanos, safeSource, safeUncertainty))
        add(id, "T0 unavailable; $safeLabel ($safeSource; uncertainty: $safeUncertainty)", monotonicNanos)
    }

    fun operationBegin(id: Long, operation: Operation, nowNanos: Long = System.nanoTime()): Long {
        add(id, "${operation.name.lowercase()} begin", nowNanos)
        return nowNanos
    }

    fun operationEnd(id: Long, operation: Operation, startedNanos: Long, nowNanos: Long = System.nanoTime()) {
        val durationMillis = ((nowNanos - startedNanos).coerceAtLeast(0L)) / NANOS_PER_MILLI
        add(id, "${operation.name.lowercase()} end; duration ${durationMillis} ms", nowNanos)
    }

    private const val MAX_ENTRIES = 16
    private const val NANOS_PER_MILLI = 1_000_000L
    private fun elapsed(originNanos: Long, nowNanos: Long) = ((nowNanos - originNanos).coerceAtLeast(0L)) / NANOS_PER_MILLI
}

/** Mount from the game overlay; status remains visible even without a live Classic Forever session. */
@Composable
fun ClassicForeverPatchDebugPanel(modifier: Modifier = Modifier) {
    val snapshot by ClassicForeverPatchDebug.snapshots.collectAsState()
    Column(modifier = modifier.fillMaxWidth().padding(8.dp)) {
        Text("Diagnóstico de parche Classic Forever", style = MaterialTheme.typography.titleSmall)
        Text(
            if (snapshot.sessionId == null) "Sin sesión Classic Forever activa" else snapshot.phase.statusText(),
            style = MaterialTheme.typography.bodyMedium,
        )
        ClassicForeverLoginFlowPanel(snapshot)
        Text("Autenticación observable; lista de reinos / conexión: NO_OBSERVABLE (formato sin evidencia)", style = MaterialTheme.typography.bodySmall)
        snapshot.loginMarker?.let {
            Text("T0 estimado (no es captura del clic Login): ${it.label}; fuente ${it.source}; incertidumbre: ${it.uncertainty}", style = MaterialTheme.typography.bodySmall)
        } ?: Text("T0 real no disponible (no se capturó el clic Login)", style = MaterialTheme.typography.bodySmall)
        snapshot.latestMilestone?.let { Text("Último hito: $it", style = MaterialTheme.typography.bodySmall) }
        snapshot.latestLoginError?.let { Text("Último error de login: $it", style = MaterialTheme.typography.bodySmall) }
        snapshot.scanRequestMark?.let { Text("Solicitud de escaneo +${it.elapsedMillis} ms (origen diagnóstico; no T0)", style = MaterialTheme.typography.bodySmall) }
        snapshot.loginEnterMark?.let { Text("Fin del despacho Enter ${it.outcome} +${it.elapsedMillis} ms (no T0 del cliente)", style = MaterialTheme.typography.bodySmall) }
        ClassicForeverLoginRetryPanel(snapshot)
        snapshot.entries.forEach { entry ->
            Text("+${entry.elapsedMillis} ms  ${entry.message}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun ClassicForeverPatchDebug.Phase.statusText(): String = when (this) {
    ClassicForeverPatchDebug.Phase.NOT_PATCHED -> "SIN PARCHEAR — esperando inicio del proceso"
    ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN -> "ESPERANDO LOGIN — SIN PARCHEAR"
    ClassicForeverPatchDebug.Phase.SEARCHING -> "BUSCANDO — SIN PARCHEAR"
    ClassicForeverPatchDebug.Phase.STORE_FOUND -> "ALMACÉN VALIDADO — SIN PARCHEAR"
    ClassicForeverPatchDebug.Phase.APPLYING -> "APLICANDO — AÚN NO VERIFICADO"
    ClassicForeverPatchDebug.Phase.PATCHED -> "PARCHEADO Y VERIFICADO"
    ClassicForeverPatchDebug.Phase.ERROR -> "ERROR — PARCHE NO VERIFICADO"
    ClassicForeverPatchDebug.Phase.ENDED -> "FINALIZADO — PARCHE NO VERIFICADO"
}
