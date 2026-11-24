package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.SystemClock
import app.gamenative.PluviaApp
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A confirmed world entry grants one reconnect when the login form next returns. */
internal object ClassicForeverReconnect {
    private class Session(val context: Context, val logs: File, val id: Long) {
        var watch: Job? = null
        var enteredWorldAtMillis = 0L
        var pendingWorldAtMillis: Long? = null
        var loginAttempt = 0
        var worldAttempt = -1
    }

    private var active: Session? = null

    @Synchronized
    fun start(context: Context, root: File, id: Long) {
        active?.watch?.cancel()
        active = Session(context, File(root, "${WowClientDownloader.FLAVOR_DIR}/Logs").absoluteFile, id)
    }

    @Synchronized
    fun stop(id: Long) {
        val session = active?.takeIf { it.id == id } ?: return
        active = null
        session.watch?.cancel()
    }

    @Synchronized
    fun onWorldEntered(logs: File) {
        val session = active?.takeIf { it.logs == logs.absoluteFile } ?: return
        val now = System.currentTimeMillis()
        if (session.worldAttempt == session.loginAttempt) {
            if (session.watch == null) session.pendingWorldAtMillis = now
            return
        }
        arm(session, now)
    }

    private fun arm(session: Session, worldAtMillis: Long) {
        session.worldAttempt = session.loginAttempt
        session.enteredWorldAtMillis = worldAtMillis
        session.watch = CoroutineScope(Dispatchers.Main).launch {
            val watch = coroutineContext[Job] ?: return@launch
            var visibleSince: Long? = null
            var previous: ClassicForeverLoginForm.Match? = null
            while (isActive) {
                val match = if (canSeeGame()) {
                    withTimeoutOrNull(1_000L) { ClassicForeverLoginForm.inspect() }
                } else null
                if (match == null || match.surface !== previous?.surface || match.window !== previous.window) {
                    visibleSince = null
                }
                previous = match
                if (match != null) {
                    val now = SystemClock.elapsedRealtime()
                    val since = visibleSince ?: now.also { visibleSince = it }
                    if (now - since >= FORM_STABLE_MS &&
                        canSeeGame() && PluviaApp.xServerView === match.surface &&
                        claim(session, watch)
                    ) {
                        ClassicForeverPatchDebug.add(session.id, "Login form returned after world entry (${now - since} ms)")
                        val sent = sendClassicForeverSavedLogin(session.context, session.id, match)
                        ClassicForeverPatchDebug.add(session.id, if (sent) "Saved reconnect submitted once" else "Saved reconnect not submitted")
                        return@launch
                    }
                }
                delay(FORM_POLL_MS)
            }
        }
    }

    @Synchronized
    fun onLoginEvent(id: Long, event: ClassicForeverLoginSignal.Event) {
        val session = active?.takeIf { it.id == id } ?: return
        if (event.kind != ClassicForeverLoginSignal.Kind.PRIVATE_GLUE) return
        session.loginAttempt = event.attempt
        val pendingWorld = session.pendingWorldAtMillis
        session.pendingWorldAtMillis = null
        if (event.eventWallMillis < session.enteredWorldAtMillis) {
            // The two log files can be flushed/read out of order.
            session.worldAttempt = event.attempt
            return
        }
        if (pendingWorld != null && event.eventWallMillis < pendingWorld) {
            arm(session, pendingWorld)
            return
        }
        // A manual login already in progress uses up this return to the form.
        session.watch?.cancel()
        session.watch = null
    }

    private fun canSeeGame(): Boolean =
        PluviaApp.isActivityInForeground && !PluviaApp.isOverlayPaused && !PluviaApp.isBootingSplashShowing

    @Synchronized
    private fun claim(session: Session, watch: Job): Boolean {
        if (active !== session || session.watch !== watch || !watch.isActive) return false
        session.watch = null
        return true
    }

    private const val FORM_POLL_MS = 750L
    private const val FORM_STABLE_MS = 750L
}
