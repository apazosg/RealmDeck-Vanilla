package app.gamenative.ui.screen.wow

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.foundation.border
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
import app.gamenative.ui.component.focusHighlight
import app.gamenative.ui.theme.WowGold
import app.gamenative.utils.LocaleHelper
import com.winlator.xserver.Window
import com.winlator.xserver.XServer
import kotlinx.coroutines.delay

/** Explicit, synchronous retry only. This never infers which game field has focus. */
internal object ClassicForeverLoginRetry {
    internal data class Stage(val sessionId: Long, val server: Any, val window: Any, val accountSent: Boolean = false, val passwordSent: Boolean = false, val sending: Boolean = false, val failed: Boolean = false)
    private var stage: Stage? = null

    @Synchronized fun reset() { stage = null }

    @Synchronized internal fun beginField(sessionId: Long, server: Any, window: Any, account: Boolean): Boolean {
        val prior = stage
        if (prior != null && (prior.sessionId != sessionId || prior.server !== server || prior.window !== window)) return false
        val current = prior ?: Stage(sessionId, server, window).also { stage = it }
        if (current.server !== server || current.window !== window || current.sessionId != sessionId) return false
        if (current.failed || current.sending || (account && current.accountSent) || (!account && (!current.accountSent || current.passwordSent))) return false
        stage = current.copy(sending = true)
        return true
    }

    @Synchronized internal fun completeField(sessionId: Long, server: Any, window: Any, success: Boolean, account: Boolean) {
        val current = stage ?: return
        if (current.sessionId != sessionId || current.server !== server || current.window !== window || !current.sending) return
        if (!success) { stage = current.copy(sending = false, failed = true); return }
        stage = if (account) current.copy(accountSent = true, sending = false) else current.copy(passwordSent = true, sending = false)
    }

    @Synchronized internal fun canSubmit(sessionId: Long, server: Any, window: Any): Boolean =
        stage?.let { it.sessionId == sessionId && it.server === server && it.window === window && it.accountSent && it.passwordSent && !it.sending && !it.failed } == true

    @Synchronized internal fun consumeSubmit(sessionId: Long, server: Any, window: Any): Boolean {
        if (!canSubmit(sessionId, server, window)) return false
        stage = null
        return true
    }
}

internal object ClassicForeverLoginFlow {
    private data class Attempt(
        val sessionId: Long,
        val server: Any,
        val window: Any,
        val running: Boolean = false,
    )
    private var attempt: Attempt? = null

    @Synchronized fun reset() { attempt = null }
    @Synchronized fun begin(sessionId: Long, server: Any, window: Any): Boolean {
        val current = attempt
        if (current?.running == true) return false
        attempt = Attempt(sessionId, server, window, running = true)
        return true
    }
    @Synchronized fun finish(sessionId: Long) {
        attempt?.takeIf { it.sessionId == sessionId }?.let { attempt = it.copy(running = false) }
    }
}

internal enum class ClassicForeverSequenceResult {
    SENT, BEGIN_REJECTED, ABORTED_BEFORE_ENTER, ENTER_REJECTED,
}

/** Sends credentials and Enter; visual login detection triggers patching independently. */
internal fun runClassicForeverLoginSequence(
    sessionId: Long,
    server: Any,
    window: Any,
    accountKeys: List<Pair<Int, Int>>,
    passwordKeys: List<Pair<Int, Int>>,
    targetIsSafe: () -> Boolean,
    sendKey: (code: Int, meta: Int, stillSafe: () -> Boolean) -> Boolean,
    sendEnter: (stillSafe: () -> Boolean) -> Boolean,
    replaceFields: Boolean = false,
): ClassicForeverSequenceResult {
    if (!ClassicForeverLoginFlow.begin(sessionId, server, window)) return ClassicForeverSequenceResult.BEGIN_REJECTED
    try {
        fun key(code: Int, meta: Int = 0) = targetIsSafe() && sendKey(code, meta, targetIsSafe)
        fun type(keys: List<Pair<Int, Int>>) =
            (!replaceFields || (key(KeyEvent.KEYCODE_MOVE_HOME) &&
                key(KeyEvent.KEYCODE_MOVE_END, KeyEvent.META_SHIFT_ON) && key(KeyEvent.KEYCODE_DEL))) &&
                keys.all { (code, meta) -> key(code, meta) }
        if (!type(accountKeys) || !key(KeyEvent.KEYCODE_TAB) ||
            !type(passwordKeys) || !targetIsSafe()) return ClassicForeverSequenceResult.ABORTED_BEFORE_ENTER
        return if (sendEnter(targetIsSafe)) ClassicForeverSequenceResult.SENT else ClassicForeverSequenceResult.ENTER_REJECTED
    } finally {
        // Only this invocation, which acquired begin(), may consume its stage.
        ClassicForeverLoginFlow.finish(sessionId)
    }
}

@Composable
internal fun ClassicForeverLoginFlowPanel(snapshot: ClassicForeverPatchDebug.Snapshot) {
    val context = LocalContext.current
    val id = snapshot.sessionId
    var hideAt by remember(id) { mutableStateOf<Long?>(null) }
    var hidden by remember(id) { mutableStateOf(false) }
    if (id == null) ClassicForeverLoginFlow.reset()
    LaunchedEffect(hideAt) {
        val deadline = hideAt ?: return@LaunchedEffect
        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        hidden = true
    }
    if (hidden) return
    FilledIconButton(
        onClick = {
            hideAt = SystemClock.elapsedRealtime() + 120_000L
            startSavedLogin(context, snapshot)
        },
        modifier = Modifier.size(40.dp).border(1.dp, Color(0xFFC69A48), RoundedCornerShape(5.dp)).focusHighlight(RoundedCornerShape(5.dp)),
        shape = RoundedCornerShape(5.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = Color(0xE8161A1D),
            contentColor = WowGold,
        ),
    ) {
        Icon(Icons.Default.Key, contentDescription = context.getString(app.gamenative.R.string.cf_wow_send_login_scan))
    }
}

private fun startSavedLogin(context: Context, snapshot: ClassicForeverPatchDebug.Snapshot) {
    snapshot.sessionId?.let { sendClassicForeverSavedLogin(context, it) }
}

internal fun sendClassicForeverSavedLogin(context: Context, id: Long, form: ClassicForeverLoginForm.Match? = null): Boolean {
    var accountStrokes: MutableList<Pair<Int, Int>>? = null
    var passwordStrokes: MutableList<Pair<Int, Int>>? = null
    try {
        val mode = ClassicForeverPatchDebug.snapshots.value.serverMode
        val login = BattleNetSignIn.load(context, mode) ?: return false
        val account = login.email.toCharArray()
        val password = login.password.toCharArray()
        try {
            accountStrokes = encode(account)
            passwordStrokes = encode(password)
        } finally { account.fill('\u0000'); password.fill('\u0000') }
        val accountKeys = accountStrokes ?: return false
        val passwordKeys = passwordStrokes ?: return false
        if (accountKeys.isEmpty() || passwordKeys.isEmpty()) return false
        val target = activeTarget(context) ?: return false
        fun targetIsSafe() = sameTargetAndSession(target, id) &&
            (form == null || (!AssistantWorldState.isInWorld() &&
                PluviaApp.xServerView === form.surface && target.window === form.window))
        if (!targetIsSafe()) return false
        var enterRecorded = false
        val result = runClassicForeverLoginSequence(
            sessionId = id,
            server = target.server,
            window = target.window,
            accountKeys = accountKeys,
            passwordKeys = passwordKeys,
            targetIsSafe = ::targetIsSafe,
            sendKey = { code, meta, stillSafe -> dispatch(target.server, code, meta, stillSafe) },
            replaceFields = form != null,
            sendEnter = { stillSafe ->
                val accepted = dispatch(target.server, KeyEvent.KEYCODE_ENTER, guard = stillSafe)
                ClassicForeverPatchDebug.recordLoginEnter(id, if (accepted) "accepted" else "not accepted")
                enterRecorded = true
                accepted
            },
        )
        if (result != ClassicForeverSequenceResult.BEGIN_REJECTED && !enterRecorded) {
            ClassicForeverPatchDebug.recordLoginEnter(id, "not attempted")
        }
        return result == ClassicForeverSequenceResult.SENT
    } catch (_: Exception) {
        return false
    } finally {
        accountStrokes?.fill(0 to 0)
        passwordStrokes?.fill(0 to 0)
    }
}

private fun currentSession(id: Long) = ClassicForeverPatchDebug.snapshots.value.sessionId == id

private fun sameTargetAndSession(target: Target, id: Long): Boolean {
    val current = activeTarget(target.activity) ?: return false
    return current.server === target.server && current.window === target.window && currentSession(id)
}

@Composable
internal fun ClassicForeverLoginRetryPanel(snapshot: ClassicForeverPatchDebug.Snapshot) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val enabled = snapshot.phase == ClassicForeverPatchDebug.Phase.PATCHED && snapshot.sessionId != null && activeTarget(context) != null
    if (snapshot.phase != ClassicForeverPatchDebug.Phase.PATCHED) ClassicForeverLoginRetry.reset()
    Button(enabled = enabled, onClick = { expanded = !expanded }, modifier = Modifier.focusHighlight(ButtonDefaults.shape)) { Text(LocaleHelper.localize("Retry saved login", "Reintentar login guardado")) }
    if (!enabled) Text(LocaleHelper.localize("Available with the verified patch and active WoW window.", "Disponible con el parche verificado y la ventana de WoW activa."))
    if (enabled && expanded) Column {
        Text(LocaleHelper.localize("Game fields and possible dialogs are not detected. Close this overlay, select the EMPTY account field, and return here to confirm. Repeat for the password. No Tab or automatic Enter is used. Do not capture or share the screen while entering the account.", "No se detectan los campos ni posibles diálogos del juego. Cierra esta superposición, selecciona el campo de cuenta VACÍO y vuelve aquí para confirmar. Repite con la contraseña. No se usa Tab ni Enter automático. No captures ni compartas la pantalla mientras introduces la cuenta."))
        TextButton(onClick = { status = sendCredential(context, snapshot, account = true) }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(LocaleHelper.localize("Fill account (field already selected)", "Rellenar cuenta (ya seleccioné el campo)")) }
        TextButton(onClick = { status = sendCredential(context, snapshot, account = false) }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(LocaleHelper.localize("Fill password (field already selected)", "Rellenar contraseña (ya seleccioné el campo)")) }
        TextButton(onClick = { status = submit(context, snapshot) }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(LocaleHelper.localize("Submit login", "Enviar login")) }
        TextButton(onClick = { ClassicForeverLoginRetry.reset(); status = LocaleHelper.localize("Confirmations cancelled. Clear both fields before starting again.", "Confirmaciones canceladas. Borra ambos campos antes de volver a iniciar.") }, modifier = Modifier.focusHighlight(ButtonDefaults.textShape)) { Text(LocaleHelper.localize("Cancel / reset", "Cancelar / reiniciar")) }
    }
    status?.let { Text(it) }
}

private data class Target(val server: XServer, val window: Window, val activity: Activity)
private fun activeTarget(context: Context): Target? {
    val activity = context.activity() ?: return null
    if (!activity.hasWindowFocus() || (activity as? LifecycleOwner)?.lifecycle?.currentState != Lifecycle.State.RESUMED) return null
    val renderer = PluviaApp.xServerView ?: return null
    val server = runCatching { renderer.getxServer() }.getOrNull() ?: return null
    val window = runCatching { server.windowManager.focusedWindow }.getOrNull() ?: return null
    return if (PluviaApp.xEnvironment != null && window.attributes.isMapped &&
        window.className?.contains(WowClientDownloader.EXE_NAME, ignoreCase = true) == true) Target(server, window, activity) else null
}

private fun Context.activity(): Activity? { var c: Context = this; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

private fun sendCredential(context: Context, snapshot: ClassicForeverPatchDebug.Snapshot, account: Boolean): String {
    val id = snapshot.sessionId ?: return localize("Retry unavailable.", "Reintento no disponible.")
    val target = activeTarget(context) ?: return localize("Retry unavailable: the game window is not safely focused.", "Reintento no disponible: la ventana del juego no está enfocada de forma segura.")
    if (!livePatched(id)) return localize("Retry stopped: the patched session changed.", "Reintento detenido: la sesión parcheada cambió.")
    val mode = ClassicForeverPatchDebug.snapshots.value.serverMode
    val login = BattleNetSignIn.load(context, mode) ?: return localize("No saved login is available for ${mode.label}.", "No hay un login guardado para ${mode.label}.")
    val chars = (if (account) login.email else login.password).toCharArray()
    val strokes = try { encode(chars) } finally { chars.fill('\u0000') }
    if (strokes == null || strokes.isEmpty()) return localize("Saved credential contains unsupported characters; nothing was sent.", "La credencial guardada contiene caracteres no admitidos; no se envió nada.")
    val targetAgain = activeTarget(context) ?: return localize("Retry stopped: game focus changed.", "Reintento detenido: cambió el foco del juego.")
    if (targetAgain.server !== target.server || targetAgain.window !== target.window || !livePatched(id)) return localize("Retry stopped: game session or window changed.", "Reintento detenido: cambió la sesión o ventana del juego.")
    if (!ClassicForeverLoginRetry.beginField(id, target.server, target.window, account)) return localize("Sequence rejected. Clear both fields and reset before starting again.", "Secuencia rechazada. Borra ambos campos y reinicia antes de volver a empezar.")
    var success = false
    try {
        for ((code, meta) in strokes) {
            if (!sameTarget(target, id)) return localize("Retry stopped. Clear both fields, reset, and start over.", "Reintento detenido. Borra ambos campos, reinicia y vuelve a empezar.")
            if (!dispatch(target.server, code, meta)) return localize("Retry stopped. Clear both fields, reset, and start over.", "Reintento detenido. Borra ambos campos, reinicia y vuelve a empezar.")
        }
        success = sameTarget(target, id)
        return if (!success) localize("Retry stopped. Clear both fields, reset, and start over.", "Reintento detenido. Borra ambos campos, reinicia y vuelve a empezar.")
        else if (account) localize("Account sent. Select the empty password field before continuing.", "Cuenta enviada. Selecciona el campo de contraseña vacío para continuar.") else localize("Password sent. Submit only after confirming both fields.", "Contraseña enviada. Envía solo después de confirmar ambos campos.")
    } finally {
        strokes.fill(0 to 0)
        ClassicForeverLoginRetry.completeField(id, target.server, target.window, success, account)
    }
}

private fun submit(context: Context, snapshot: ClassicForeverPatchDebug.Snapshot): String {
    val id = snapshot.sessionId ?: return localize("Retry unavailable.", "Reintento no disponible.")
    val target = activeTarget(context) ?: return localize("Retry unavailable: the game window is not safely focused.", "Reintento no disponible: la ventana del juego no está enfocada de forma segura.")
    if (!livePatched(id) || !ClassicForeverLoginRetry.canSubmit(id, target.server, target.window)) return localize("Send account and password separately in this session before submitting.", "Envía la cuenta y la contraseña por separado en esta sesión antes de continuar.")
    if (!sameTarget(target, id)) return localize("Retry stopped: game focus changed.", "Reintento detenido: cambió el foco del juego.")
    if (!ClassicForeverLoginRetry.consumeSubmit(id, target.server, target.window)) return localize("Submission already used or sequence incomplete.", "El envío ya se usó o la secuencia está incompleta.")
    return if (dispatch(target.server, KeyEvent.KEYCODE_ENTER)) localize("Login submitted once.", "Login enviado una vez.") else localize("Enter was not accepted. Clear fields and restart before retrying.", "Enter no fue aceptado. Borra los campos y reinicia antes de reintentar.")
}

private fun localize(english: String, spanish: String): String = LocaleHelper.localize(english, spanish)

private fun livePatched(id: Long): Boolean = ClassicForeverPatchDebug.snapshots.value.let { it.sessionId == id && it.phase == ClassicForeverPatchDebug.Phase.PATCHED }

private fun sameTarget(target: Target, id: Long): Boolean {
    val current = activeTarget(target.activity) ?: return false
    return current.server === target.server && current.window === target.window && livePatched(id)
}

private fun dispatch(server: XServer, code: Int, meta: Int = 0, guard: () -> Boolean = { true }): Boolean {
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
    val up = KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
    val keyboard = server.keyboard
    val send: (KeyEvent) -> Boolean = if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_TAB) keyboard::onKeyEvent else keyboard::onVirtualKeyEvent
    return try {
        // Match DesktopHelper's lock order; Keyboard's inject calls reacquire these reentrant locks.
        server.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.INPUT_DEVICE).use {
            guardedKeyDispatch(guard, { send(down) }, { send(up) })
        }
    } catch (_: Throwable) { false }
}

/** Guard immediately before DOWN and again before UP; UP is attempted unconditionally to release accepted keys. */
internal fun guardedKeyDispatch(guard: () -> Boolean, down: () -> Boolean, up: () -> Boolean): Boolean {
    if (!runCatching(guard).getOrDefault(false)) return false
    val accepted = runCatching(down).getOrDefault(false)
    val safeBeforeUp = runCatching(guard).getOrDefault(false)
    val released = try { up() } catch (_: Throwable) { runCatching(up).getOrDefault(false) }
    return accepted && safeBeforeUp && released
}

private fun encode(chars: CharArray): MutableList<Pair<Int, Int>>? {
    if (chars.size !in 1..256 || chars.any { it.code !in 0x20..0x7e }) return null
    val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
    val codes = intArrayOf(KeyEvent.KEYCODE_A,KeyEvent.KEYCODE_B,KeyEvent.KEYCODE_C,KeyEvent.KEYCODE_D,KeyEvent.KEYCODE_E,KeyEvent.KEYCODE_F,KeyEvent.KEYCODE_G,KeyEvent.KEYCODE_H,KeyEvent.KEYCODE_I,KeyEvent.KEYCODE_J,KeyEvent.KEYCODE_K,KeyEvent.KEYCODE_L,KeyEvent.KEYCODE_M,KeyEvent.KEYCODE_N,KeyEvent.KEYCODE_O,KeyEvent.KEYCODE_P,KeyEvent.KEYCODE_Q,KeyEvent.KEYCODE_R,KeyEvent.KEYCODE_S,KeyEvent.KEYCODE_T,KeyEvent.KEYCODE_U,KeyEvent.KEYCODE_V,KeyEvent.KEYCODE_W,KeyEvent.KEYCODE_X,KeyEvent.KEYCODE_Y,KeyEvent.KEYCODE_Z,KeyEvent.KEYCODE_0,KeyEvent.KEYCODE_1,KeyEvent.KEYCODE_2,KeyEvent.KEYCODE_3,KeyEvent.KEYCODE_4,KeyEvent.KEYCODE_5,KeyEvent.KEYCODE_6,KeyEvent.KEYCODE_7,KeyEvent.KEYCODE_8,KeyEvent.KEYCODE_9,KeyEvent.KEYCODE_SPACE,KeyEvent.KEYCODE_COMMA,KeyEvent.KEYCODE_PERIOD,KeyEvent.KEYCODE_SEMICOLON,KeyEvent.KEYCODE_APOSTROPHE,KeyEvent.KEYCODE_LEFT_BRACKET,KeyEvent.KEYCODE_RIGHT_BRACKET,KeyEvent.KEYCODE_GRAVE,KeyEvent.KEYCODE_MINUS,KeyEvent.KEYCODE_EQUALS,KeyEvent.KEYCODE_SLASH,KeyEvent.KEYCODE_BACKSLASH,KeyEvent.KEYCODE_AT,KeyEvent.KEYCODE_STAR,KeyEvent.KEYCODE_POUND,KeyEvent.KEYCODE_PLUS)
    return try {
        chars.map { ch -> codes.asSequence().flatMap { key -> sequenceOf(0, KeyEvent.META_SHIFT_ON).map { key to it } }.firstOrNull { (key, meta) ->
            val event = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, key, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            map.get(key, meta) == ch.code && event.unicodeChar == ch.code
        } ?: return null }.toMutableList()
    } catch (_: Exception) { null }
}
