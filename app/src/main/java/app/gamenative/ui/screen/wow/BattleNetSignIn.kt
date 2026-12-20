package app.gamenative.ui.screen.wow

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.gamenative.Crypto
import app.gamenative.R
import app.gamenative.ui.component.ControllerModalInput
import app.gamenative.ui.component.ControllerDialogActions
import app.gamenative.ui.component.ControllerNavigation
import app.gamenative.ui.component.controllerTextInput
import app.gamenative.ui.component.NoExtractOutlinedTextField as OutlinedTextField
import app.gamenative.ui.component.focusHighlight
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

object BattleNetSignIn {
    private data class LoginWatcher(var job: Job? = null)
    private val watcherLock = Any()
    private val loginWatchers = mutableMapOf<String, LoginWatcher>()

    data class Login(val email: String, val password: String)
    data class VanillaLogin(val account: String, val password: String)
    enum class ServerMode(val prefsName: String, val label: String) {
        OFFICIAL("battle_net_login", "Battle.net"), CLASSIC_FOREVER("classic_forever_login", "Classic Forever"),
        FOREVER_PLUS("forever_plus_login", "Forever Plus"),
        FOREVER_EU("forever_eu_login", "Forever EU"),
    }

    fun load(context: Context, mode: ServerMode = ServerMode.OFFICIAL): Login? {
        val prefs = prefs(context, mode)
        val email = prefs.getString(KEY_EMAIL, null) ?: return null
        val sealed = prefs.getString(KEY_PASSWORD, null) ?: return null
        return try {
            Login(email, String(Crypto.decrypt(Base64.decode(sealed, Base64.NO_WRAP))))
        } catch (e: Exception) {
            Timber.w(e, "Saved Battle.net login unreadable, clearing it")
            forget(context, mode)
            null
        }
    }

    fun save(context: Context, login: Login, mode: ServerMode = ServerMode.OFFICIAL) {
        val sealed = Base64.encodeToString(Crypto.encrypt(login.password.toByteArray()), Base64.NO_WRAP)
        prefs(context, mode).edit().putString(KEY_EMAIL, login.email).putString(KEY_PASSWORD, sealed).apply()
    }

    fun forget(context: Context, mode: ServerMode = ServerMode.OFFICIAL) {
        prefs(context, mode).edit().clear().apply()
    }

    fun loadVanilla(context: Context): VanillaLogin? {
        val prefs = context.getSharedPreferences(VANILLA_PREFS, Context.MODE_PRIVATE)
        val sealedAccount = prefs.getString(VANILLA_KEY_ACCOUNT_ENCRYPTED, null) ?: return null
        val sealedPassword = prefs.getString(VANILLA_KEY_PASSWORD, null) ?: return null
        return try {
            VanillaLogin(
                String(Crypto.decrypt(Base64.decode(sealedAccount, Base64.NO_WRAP))),
                String(Crypto.decrypt(Base64.decode(sealedPassword, Base64.NO_WRAP))),
            )
        } catch (_: Exception) {
            forgetVanilla(context)
            null
        }
    }

    fun saveVanilla(context: Context, login: VanillaLogin) {
        val prefs = context.getSharedPreferences(VANILLA_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(VANILLA_KEY_ACCOUNT_ENCRYPTED, Base64.encodeToString(Crypto.encrypt(login.account.toByteArray()), Base64.NO_WRAP))
            .putString(VANILLA_KEY_PASSWORD, Base64.encodeToString(Crypto.encrypt(login.password.toByteArray()), Base64.NO_WRAP))
            .apply()
    }

    fun forgetVanilla(context: Context) {
        context.getSharedPreferences(VANILLA_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun writeLoginFile(gameRoot: File, login: Login) {
        synchronized(watcherLock) {
            invalidateWatcher(gameRoot)
            writeLoginFileUnlocked(gameRoot, login)
        }
    }

    internal fun stageLoginFile(
        gameRoot: File,
        login: Login,
        timeoutMillis: Long = WATCHER_TIMEOUT_MS,
        pollIntervalMillis: Long = WATCHER_POLL_INTERVAL_MS,
        nowMillis: () -> Long = System::currentTimeMillis,
    ): Job {
        synchronized(watcherLock) {
            invalidateWatcher(gameRoot)
            writeLoginFileUnlocked(gameRoot, login)
            return startLoginWatcherLocked(gameRoot, timeoutMillis, pollIntervalMillis, nowMillis)
        }
    }

    private fun writeLoginFileUnlocked(gameRoot: File, login: Login) {
        try {
            val file = File(File(gameRoot, WowClientDownloader.FLAVOR_DIR), "login.txt")
            file.parentFile?.mkdirs()
            file.writeText("${login.email}\n${login.password}\n")
        } catch (e: Exception) {
            Timber.e(e, "Failed to write login.txt")
        }
    }

    // Also clears a login.txt left in the beta folder, which the full release no longer reads.
    fun removeLoginFile(gameRoot: File) {
        synchronized(watcherLock) {
            invalidateWatcher(gameRoot)
            removeLoginFileUnlocked(gameRoot)
        }
    }

    private fun removeLoginFileUnlocked(gameRoot: File) {
        listOf(WowClientDownloader.FLAVOR_DIR, WowClientDownloader.LEGACY_FLAVOR_DIR).forEach { flavorDir ->
            try {
                val file = File(File(gameRoot, flavorDir), "login.txt")
                if (file.exists()) {
                    file.writeBytes(ByteArray(file.length().coerceAtMost(4096).toInt()))
                    file.delete()
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to remove login.txt")
            }
        }
    }

    internal fun removeLoginFileOrThrow(gameRoot: File) {
        removeLoginFile(gameRoot)
        val remains = listOf(WowClientDownloader.FLAVOR_DIR, WowClientDownloader.LEGACY_FLAVOR_DIR)
            .any { File(File(gameRoot, it), "login.txt").exists() }
        check(!remains) { "Couldn't safely clear a previous login file; launch cancelled." }
    }

    fun startLoginWatcher(gameRoot: File) {
        synchronized(watcherLock) {
            invalidateWatcher(gameRoot)
            startLoginWatcherLocked(gameRoot, WATCHER_TIMEOUT_MS, WATCHER_POLL_INTERVAL_MS, System::currentTimeMillis)
        }
    }

    private fun startLoginWatcherLocked(gameRoot: File, timeoutMillis: Long, pollIntervalMillis: Long, nowMillis: () -> Long): Job {
        val key = watcherKey(gameRoot)
        val watcher = LoginWatcher()
        loginWatchers[key] = watcher
        watcher.job = CoroutineScope(Dispatchers.IO).launch {
            try {
                val hotfixLog = File(File(gameRoot, WowClientDownloader.FLAVOR_DIR), "Logs/Hotfix.log")
                synchronized(watcherLock) {
                    if (loginWatchers[key] !== watcher) return@launch
                    hotfixLog.delete()
                }
                // A fresh install's first boot streams assets and plays the intro cinematic before reaching the login screen.
                val deadline = nowMillis() + timeoutMillis
                while (isActive && nowMillis() < deadline) {
                    delay(pollIntervalMillis)
                    if (hotfixLog.exists() && hotfixLog.length() > 50_000L) break
                }
                synchronized(watcherLock) {
                    if (loginWatchers[key] === watcher) {
                        removeLoginFileUnlocked(gameRoot)
                        loginWatchers.remove(key)
                    }
                }
            } finally {
                synchronized(watcherLock) {
                    if (loginWatchers[key] === watcher) loginWatchers.remove(key)
                }
            }
        }
        return watcher.job!!
    }

    private fun invalidateWatcher(gameRoot: File) {
        loginWatchers.remove(watcherKey(gameRoot))?.job?.cancel()
    }

    private fun watcherKey(gameRoot: File): String = gameRoot.absoluteFile.normalize().path

    private fun prefs(context: Context, mode: ServerMode) = context.getSharedPreferences(mode.prefsName, Context.MODE_PRIVATE)

    private const val VANILLA_PREFS = "vanilla_autologin"
    private const val VANILLA_KEY_ACCOUNT_ENCRYPTED = "account_encrypted"
    private const val VANILLA_KEY_PASSWORD = "password_encrypted"
    private const val KEY_EMAIL = "email"
    private const val KEY_PASSWORD = "password"
    private const val WATCHER_TIMEOUT_MS = 600_000L
    private const val WATCHER_POLL_INTERVAL_MS = 1_000L
}

@Composable
fun BattleNetCredentialDialog(
    serverMode: BattleNetSignIn.ServerMode = BattleNetSignIn.ServerMode.OFFICIAL,
    onDismiss: () -> Unit,
    onConfirm: (BattleNetSignIn.Login) -> Unit,
) {
    val context = LocalContext.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val emailFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(DIALOG_SETTLE_MS)
        emailFocus.requestFocus()
        if (!ControllerNavigation.isController) keyboard?.show()
    }
    AlertDialog(
        modifier = Modifier.frameBorder(),
        onDismissRequest = onDismiss,
        title = { Text(context.getString(R.string.cf_wow_login_title, serverMode.label)) },
        text = {
            ControllerModalInput(onDismiss)
            Column {
                Text(
                    context.getString(R.string.cf_wow_saved_notice, serverMode.label,
                        if (serverMode == BattleNetSignIn.ServerMode.OFFICIAL) context.getString(R.string.cf_wow_autologin_notice) else ""),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    readOnly = ControllerNavigation.isController,
                    label = { Text(context.getString(if (serverMode != BattleNetSignIn.ServerMode.OFFICIAL) R.string.cf_wow_username_email else R.string.cf_wow_email)) },
                    placeholder = { if (serverMode == BattleNetSignIn.ServerMode.FOREVER_PLUS) Text("usuario@forever.plus") },
                    singleLine = true,
                    modifier = Modifier.focusRequester(emailFocus).controllerTextInput(email, { email = it }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WowForeverDialogStyle.gold,
                        unfocusedBorderColor = WowForeverDialogStyle.border,
                        focusedLabelColor = WowForeverDialogStyle.gold,
                        cursorColor = WowForeverDialogStyle.gold,
                        focusedTextColor = WowForeverDialogStyle.muted,
                        unfocusedTextColor = WowForeverDialogStyle.muted,
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (serverMode == BattleNetSignIn.ServerMode.OFFICIAL) KeyboardType.Email else KeyboardType.Text,
                        showKeyboardOnFocus = !ControllerNavigation.isController,
                    ),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    readOnly = ControllerNavigation.isController,
                    label = { Text(context.getString(R.string.cf_wow_password)) },
                    singleLine = true,
                    modifier = Modifier.controllerTextInput(password, { password = it }, password = true),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password,
                        showKeyboardOnFocus = !ControllerNavigation.isController),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WowForeverDialogStyle.gold,
                        unfocusedBorderColor = WowForeverDialogStyle.border,
                        focusedLabelColor = WowForeverDialogStyle.gold,
                        cursorColor = WowForeverDialogStyle.gold,
                        focusedTextColor = WowForeverDialogStyle.muted,
                        unfocusedTextColor = WowForeverDialogStyle.muted,
                    ),
                )
            }
        },
        confirmButton = {
            ControllerDialogActions(
                confirmButton = {
                    TextButton(
                        modifier = Modifier.focusHighlight(ButtonDefaults.textShape),
                        enabled = email.isNotBlank() && password.isNotEmpty(),
                        onClick = { onConfirm(BattleNetSignIn.Login(email.trim(), password)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold),
                    ) { Text(context.getString(R.string.cf_wow_save)) }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss, modifier = Modifier.focusHighlight(ButtonDefaults.textShape), colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold)) { Text(context.getString(R.string.cf_wow_cancel)) }
                },
            )
        },
        containerColor = WowForeverDialogStyle.background,
        titleContentColor = WowForeverDialogStyle.gold,
        textContentColor = WowForeverDialogStyle.muted,
        shape = WowForeverDialogStyle.shape,
    )
}

private const val DIALOG_SETTLE_MS = 300L
