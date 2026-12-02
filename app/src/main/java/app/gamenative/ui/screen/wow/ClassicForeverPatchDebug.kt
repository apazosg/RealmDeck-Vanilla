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
import androidx.compose.ui.platform.LocalContext
import app.gamenative.R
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
        val serverMode: BattleNetSignIn.ServerMode = BattleNetSignIn.ServerMode.CLASSIC_FOREVER,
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
        return begin(BattleNetSignIn.ServerMode.CLASSIC_FOREVER, nowNanos)
    }

    @Synchronized fun begin(serverMode: BattleNetSignIn.ServerMode, nowNanos: Long = System.nanoTime()): Long {
        ClassicForeverLoginRetry.reset()
        ClassicForeverLoginFlow.reset()
        val id = ids.incrementAndGet()
        state.value = Snapshot(
            sessionId = id,
            serverMode = serverMode,
            originNanos = nowNanos,
            entries = listOf(Entry(0L, "Waiting for login; memory scan not started")),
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
            entries = (current.entries + Entry(mark.elapsedMillis, "Memory scan requested")).takeLast(MAX_ENTRIES),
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
    val context = LocalContext.current
    val snapshot by ClassicForeverPatchDebug.snapshots.collectAsState()
    Column(modifier = modifier.fillMaxWidth().padding(8.dp)) {
        Text(context.getString(R.string.cf_wow_diagnostic_title), style = MaterialTheme.typography.titleSmall)
        Text(
            if (snapshot.sessionId == null) context.getString(R.string.cf_wow_no_session) else snapshot.phase.statusText(context),
            style = MaterialTheme.typography.bodyMedium,
        )
        ClassicForeverLoginFlowPanel(snapshot)
        Text(context.getString(R.string.cf_wow_observable_auth), style = MaterialTheme.typography.bodySmall)
        snapshot.loginMarker?.let {
            Text(context.getString(R.string.cf_wow_estimated_t0, localizedDebugText(it.label), localizedDebugText(it.source), localizedDebugText(it.uncertainty)), style = MaterialTheme.typography.bodySmall)
        } ?: Text(context.getString(R.string.cf_wow_no_real_t0), style = MaterialTheme.typography.bodySmall)
        snapshot.latestMilestone?.let { Text(context.getString(R.string.cf_wow_latest_milestone, localizedDebugText(it)), style = MaterialTheme.typography.bodySmall) }
        snapshot.latestLoginError?.let { Text(context.getString(R.string.cf_wow_latest_login_error, it), style = MaterialTheme.typography.bodySmall) }
        snapshot.scanRequestMark?.let { Text(context.getString(R.string.cf_wow_scan_request, it.elapsedMillis), style = MaterialTheme.typography.bodySmall) }
        snapshot.loginEnterMark?.let { Text(context.getString(R.string.cf_wow_enter_dispatch, localizedDebugText(it.outcome), it.elapsedMillis), style = MaterialTheme.typography.bodySmall) }
        ClassicForeverLoginRetryPanel(snapshot)
        snapshot.entries.forEach { entry ->
            Text("+${entry.elapsedMillis} ms  ${localizedDebugText(entry.message)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun ClassicForeverPatchDebug.Phase.statusText(context: android.content.Context): String = context.getString(when (this) {
    ClassicForeverPatchDebug.Phase.NOT_PATCHED -> R.string.cf_wow_phase_not_patched
    ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN -> R.string.cf_wow_phase_waiting
    ClassicForeverPatchDebug.Phase.SEARCHING -> R.string.cf_wow_phase_searching
    ClassicForeverPatchDebug.Phase.STORE_FOUND -> R.string.cf_wow_phase_found
    ClassicForeverPatchDebug.Phase.APPLYING -> R.string.cf_wow_phase_applying
    ClassicForeverPatchDebug.Phase.PATCHED -> R.string.cf_wow_phase_patched
    ClassicForeverPatchDebug.Phase.ERROR -> R.string.cf_wow_phase_error
    ClassicForeverPatchDebug.Phase.ENDED -> R.string.cf_wow_phase_ended
})

private fun localizedDebugText(value: String): String {
    if (java.util.Locale.getDefault().language != "es") return value
    fun tr(en: String, es: String) = app.gamenative.utils.LocaleHelper.localize(en, es)
    val localized = when {
        value == "manual estimate" -> "estimación manual"
        value == "reference marker" -> "marca de referencia"
        value == "host" -> "anfitrión"
        value == "instrumented" -> "instrumentado"
        value == "unknown" -> "desconocida"
        value == "accepted" -> "aceptado"
        value == "rejected" -> "rechazado"
        value == "not accepted" -> "no aceptado"
        value == "not attempted" -> "no intentado"
        value == "Waiting for login; memory scan not started" -> tr(value, "Esperando el inicio de sesión; el escaneo de memoria no ha comenzado")
        value == "Memory store validated" -> tr(value, "Almacén de memoria validado")
        value == "Patch verified" -> tr(value, "Parche verificado")
        value == "Memory scan requested" -> tr(value, "Escaneo de memoria solicitado")
        value.startsWith("Login Enter dispatch ended: ") -> "Finalizó el envío de Enter para Login: ${localizedDebugText(value.substringAfter(": "))}"
        value.startsWith("Private Glue observed") -> tr(value, "Private Glue detectado${value.removePrefix("Private Glue observed")}")
        value.startsWith("Authentication result ") -> value.replaceFirst("Authentication result", "Resultado de autenticación")
        value.startsWith("Realm-list event observed") -> tr(value, "Evento de lista de reinos detectado${value.removePrefix("Realm-list event observed")}")
        value.startsWith("Realm connection observed") -> tr(value, "Conexión con el reino detectada${value.removePrefix("Realm connection observed")}")
        value.startsWith("Server identity rejection, group ") -> tr(value, value.replaceFirst("Server identity rejection, group", "Rechazo de identidad del servidor, grupo"))
        value.startsWith("Fatal login error ") -> tr(value, value.replaceFirst("Fatal login error", "Error fatal de inicio de sesión"))
        value.startsWith("T0 unavailable; ") -> value.replaceFirst("T0 unavailable", "T0 no disponible")
            .replace("manual estimate", "estimación manual").replace("reference marker", "marca de referencia")
            .replace("(host;", "(anfitrión;").replace("(instrumented;", "(instrumentado;")
            .replace("uncertainty: unknown", "incertidumbre: desconocida").replace("uncertainty:", "incertidumbre:")
        value.startsWith("process discovery: ") -> tr(value, "detección del proceso: ${value.substringAfter(": ")}")
        value.startsWith("Worker error: ") -> tr(value, "Error del proceso de trabajo: ${value.substringAfter(": ")}")
        value.startsWith("Game process found; ") -> tr(value, "Proceso del juego encontrado; ${value.substringAfter("Game process found; ")}")
        value.startsWith("Compatible memory store validated") -> tr(value, value.replace("Compatible memory store validated", "Almacén de memoria compatible validado"))
        value.startsWith("Process discovery START") -> tr(value, value.replace("Process discovery START", "INICIO de detección del proceso"))
        value == "Classic Forever discovery rejected the executable; no patch was applied." -> tr(value, "Classic Forever rechazó el ejecutable; no se aplicó ningún parche.")
        value == "Classic Forever discovery failed; no patch was applied." -> tr(value, "Falló la detección de Classic Forever; no se aplicó ningún parche.")
        value.startsWith("Classic Forever patch is no longer verified (") -> tr(value, value.replace("Classic Forever patch is no longer verified", "El parche de Classic Forever ya no está verificado"))
        value.startsWith("Classic Forever patch inspection timed out") -> tr(value, "Se agotó el tiempo de inspección del parche de Classic Forever dentro de los 10 minutos desde la solicitud de escaneo.")
        value.startsWith("Classic Forever patch failed (") -> tr(value, value.replace("Classic Forever patch failed", "Falló el parche de Classic Forever").replace("; credentials were not logged.", "; las credenciales no se registraron."))
        value.startsWith("Classic Forever patch verified (") -> tr(value, value.replace("Classic Forever patch verified", "Parche de Classic Forever verificado"))
        value.startsWith("Classic Forever patch inspection failed (") -> tr(value, value.replace("Classic Forever patch inspection failed", "Falló la inspección del parche de Classic Forever").replace("; no patch was applied.", "; no se aplicó ningún parche."))
        value == "Classic Forever patch worker failed." -> tr(value, "Falló el proceso de trabajo del parche de Classic Forever.")
        value.contains(" result: ") && value.contains("; error=") -> tr(value, value.replace(" result: ", " resultado: ").replace("; error=", "; error=").replace("; readBytes=", "; bytesLeídos=").replace("; readErrors=", "; erroresLectura=").replace("; complete=", "; completo="))
        value.startsWith("find ") || value.startsWith("inspect ") || value.startsWith("apply ") -> value
            .replaceFirst(value.substringBefore(' '), when (value.substringBefore(' ')) { "find" -> "búsqueda"; "inspect" -> "inspección"; else -> "aplicación" })
            .replace(" begin", " iniciada").replace(" end; duration ", " finalizada; duración ")
        value.startsWith("FIND ") || value.startsWith("INSPECT ") || value.startsWith("APPLY ") -> {
            val op = value.substringBefore(' ')
            tr(value, value.replaceFirst(op, when (op) { "FIND" -> "BUSCAR"; "INSPECT" -> "INSPECCIONAR"; else -> "APLICAR" }))
        }
        else -> value
    }
    return localized.replace(Regex("\\(event (\\d+), read (\\d+)\\)"), "(evento $1, lectura $2)")
}
