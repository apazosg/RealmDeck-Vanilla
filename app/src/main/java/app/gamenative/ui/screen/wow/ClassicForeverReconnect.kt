package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.SystemClock
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Retries the initial login after patch verification and reconnects on later form appearances. */
internal object ClassicForeverReconnect {
    private class Session(val context: Context, val id: Long) {
        var watch: Job? = null
        var loginAttempt = 0
    }

    private var active: Session? = null

    @Synchronized
    fun start(context: Context, id: Long) {
        active?.watch?.cancel()
        active = Session(context, id)
    }

    @Synchronized
    fun stop(id: Long) {
        val session = active?.takeIf { it.id == id } ?: return
        active = null
        session.watch?.cancel()
    }

    @Synchronized
    fun onLoginScreen(id: Long, attempt: Int) {
        val session = active?.takeIf { it.id == id } ?: return
        if (attempt <= session.loginAttempt) return
        session.loginAttempt = attempt
        session.watch?.cancel()
        session.watch = null
        session.watch = CoroutineScope(Dispatchers.Main).launch {
            val watch = coroutineContext[Job] ?: return@launch
            var visibleSince: Long? = null
            var previous: ClassicForeverLoginForm.Match? = null
            while (isActive && !AssistantWorldState.isInWorld()) {
                val patchVerified = ClassicForeverPatchDebug.snapshots.value.let {
                    it.sessionId == id && it.phase == ClassicForeverPatchDebug.Phase.PATCHED
                }
                val match = if (canSeeGame() && (attempt != 1 || patchVerified)) {
                    withTimeoutOrNull(ClassicForeverLoginForm.INSPECTION_TIMEOUT_MS + 500L) {
                        ClassicForeverLoginForm.inspect()
                    }
                } else null
                if (!isActive || AssistantWorldState.isInWorld()) return@launch
                if (match == null || match.surface !== previous?.surface || match.window !== previous.window) {
                    visibleSince = null
                }
                previous = match
                if (match != null) {
                    val now = SystemClock.elapsedRealtime()
                    val since = visibleSince ?: now.also { visibleSince = it }
                    if (now - since >= FORM_STABLE_MS &&
                        canSeeGame() && PluviaApp.xServerView === match.surface &&
                        claim(session, attempt, watch)
                    ) {
                        ClassicForeverPatchDebug.add(session.id, "Login form returned visually (${now - since} ms)")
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
    fun onLoginScreenLeft(id: Long, attempt: Int) {
        val session = active?.takeIf { it.id == id } ?: return
        if (session.loginAttempt != attempt) return
        session.watch?.cancel()
        session.watch = null
    }

    private fun canSeeGame(): Boolean =
        PluviaApp.isActivityInForeground && !PluviaApp.isOverlayPaused && !PluviaApp.isBootingSplashShowing

    @Synchronized
    private fun claim(session: Session, attempt: Int, watch: Job): Boolean {
        if (active !== session || session.loginAttempt != attempt || session.watch !== watch || !watch.isActive) return false
        session.watch = null
        return true
    }

    private const val FORM_POLL_MS = 750L
    private const val FORM_STABLE_MS = 750L
}
