package app.gamenative.ui.screen.wow.assistant

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ui.screen.wow.WowForeverDialogStyle
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import app.gamenative.ui.theme.WowError
import app.gamenative.ui.theme.WowGold
import app.gamenative.ui.theme.WowMuted
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AssistantScreen(visible: Boolean, onDismiss: () -> Unit, chatAccount: Boolean = false) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val settings = remember(context) { AssistantSettings(context) }
    val client = remember(context) { AssistantClient(context) }
    var enabled by remember { mutableStateOf(settings.enabled && client.savedSession() != null) }
    var chatEnabled by remember(settings) { mutableStateOf(settings.chatEnabled) }
    var responseMode by remember { mutableStateOf(settings.responseMode) }
    var email by rememberSaveable { mutableStateOf(client.savedSession()?.user?.email.orEmpty()) }
    // Keep the draft across dialog closes, but do not save the OTP to instance state.
    var code by remember { mutableStateOf("") }
    var codeRequested by rememberSaveable { mutableStateOf(false) }
    var session by remember { mutableStateOf(client.savedSession()) }
    var account by remember { mutableStateOf<AssistantAccount?>(null) }
    var movements by remember { mutableStateOf<List<AssistantMovement>>(emptyList()) }
    var movementCursor by remember { mutableStateOf<String?>(null) }
    var movementsExpanded by remember { mutableStateOf(false) }
    var movementsLoading by remember { mutableStateOf(false) }
    var movementsError by remember { mutableStateOf<String?>(null) }
    var movementsUserId by remember { mutableStateOf<String?>(null) }
    var movementsRequestGeneration by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showHelp by remember { mutableStateOf(false) }
    val currentSession by rememberUpdatedState(session)

    fun clearMovements() {
        movementsRequestGeneration++
        movements = emptyList(); movementCursor = null; movementsExpanded = false
        movementsLoading = false; movementsError = null; movementsUserId = null
    }

    fun loadMovements(userId: String, cursor: String? = null) {
        if (movementsLoading) return
        val requestGeneration = ++movementsRequestGeneration
        movementsLoading = true
        movementsError = null
        scope.launch {
            try {
                val page = client.ledger(cursor, userId)
                if (requestGeneration == movementsRequestGeneration && session?.user?.id == userId) {
                    movements = if (cursor == null) page.ledger else movements + page.ledger
                    movementCursor = page.nextCursor
                    movementsUserId = userId
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (requestGeneration == movementsRequestGeneration && session?.user?.id == userId) movementsError = "No se pudieron cargar los movimientos."
            } finally {
                if (requestGeneration == movementsRequestGeneration) movementsLoading = false
            }
        }
    }

    fun run(failureMessage: ((String?) -> String)? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null; status = ""
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val code = (e as? AssistantClient.ApiException)?.code
                if (code == "unauthenticated") {
                    session = null
                    account = null
                    clearMovements()
                    client.signOut()
                }
                error = when (code) {
                "unauthenticated" -> "La sesión ha caducado. Inicia sesión de nuevo."
                "insufficient-credits" -> "No hay créditos suficientes."
                "request-in-progress" -> "La solicitud sigue en curso."
                "service-not-configured" -> "El servicio del asistente todavía no está configurado."
                "session-invalidated" -> "La sesión cambió durante la solicitud. Inténtalo de nuevo."
                else -> failureMessage?.invoke(code) ?: "No se pudo completar la operación: ${e.message ?: "error de red"}"
              } } finally { busy = false }
        }
    }

    // Only the dialog is removed on close; its login draft and in-flight operations stay in the launcher.
    if (!visible) return

    LaunchedEffect(session) {
        if (session == null) {
            enabled = false
            settings.enabled = false
        }
    }

    LifecycleResumeEffect(Unit) {
        if (currentSession != null) run {
            val requestedUserId = currentSession!!.user.id
            val loaded = client.account()
            if (currentSession?.user?.id == requestedUserId && loaded.user.id == requestedUserId) {
                clearMovements()
                account = loaded
            }
        }
        onPauseOrDispose { }
    }

    @Composable
    fun AccountPanel(modifier: Modifier) {
        Column(
            modifier.border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape)
                .background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Cuenta y créditos", color = WowGold, style = MaterialTheme.typography.titleSmall)
            if (session == null) {
                Text(
                    "Regístrate y recibe 1 € de crédito de bienvenida.",
                    color = WowGold,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    email, {
                        if (it.trim() != email.trim()) {
                            code = ""
                            codeRequested = false
                            status = ""
                            error = null
                        }
                        email = it
                    }, label = { Text("Correo electrónico") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WowForeverDialogStyle.gold,
                        unfocusedBorderColor = WowForeverDialogStyle.border,
                        focusedLabelColor = WowForeverDialogStyle.gold,
                        cursorColor = WowForeverDialogStyle.gold,
                    ),
                )
                OutlinedButton(
                    onClick = {
                        val address = email.trim()
                        run(failureMessage = { "No se pudo confirmar el envío. Si ya tienes un código, puedes introducirlo aquí." }) {
                            codeRequested = true
                            client.requestCode(address)
                            status = "Código solicitado. Revisa tu correo y la carpeta de spam."
                        }
                    },
                    enabled = !busy && email.contains('@'),
                    modifier = Modifier.fillMaxWidth(),
                    shape = WowForeverDialogStyle.shape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = WowGold),
                ) { Text(if (codeRequested) "Reenviar código" else "Enviar código") }
                OutlinedTextField(
                    code, { code = it }, label = { Text("Código de un solo uso") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WowForeverDialogStyle.gold,
                        unfocusedBorderColor = WowForeverDialogStyle.border,
                        focusedLabelColor = WowForeverDialogStyle.gold,
                        cursorColor = WowForeverDialogStyle.gold,
                    ),
                )
                Button(
                    onClick = {
                        val address = email.trim()
                        val otp = code.trim()
                        run(failureMessage = { failure ->
                            when {
                                session != null -> "No se pudo consultar el saldo de créditos."
                                failure == "authentication-failed" -> "No se pudo verificar el código. Compruébalo o solicita otro."
                                else -> "No se pudo verificar el código. Vuelve a intentarlo."
                            }
                        }) {
                            session = client.verifyCode(address, otp)
                            code = ""
                            codeRequested = false
                            clearMovements()
                            status = "Sesión iniciada."
                            account = client.account()
                        }
                    },
                    enabled = !busy && email.contains('@') && code.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WowForeverDialogStyle.gold, contentColor = WowForeverDialogStyle.ink),
                    shape = WowForeverDialogStyle.shape,
                ) { Text("Verificar código e iniciar sesión") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = WowGold, trackColor = WowForeverDialogStyle.panel)
                if (status.isNotBlank()) Text(status, color = WowGold, style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = WowError, style = MaterialTheme.typography.bodySmall) }
            } else {
                Text(session?.user?.email.orEmpty(), color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodySmall)
                TextButton(
                    onClick = { run { session = null; account = null; clearMovements(); client.signOut(); codeRequested = false; code = ""; status = "Sesión cerrada." } },
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = WowForeverDialogStyle.gold),
                ) { Text("Cerrar sesión", style = MaterialTheme.typography.labelLarge) }
                if (account == null) {
                    Text(if (error == null) "Consultando saldo de créditos…" else "Saldo no disponible.", color = WowMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(
                        account!!.eurValues?.first?.let { "Saldo del asistente: ${formatEUR(it)} (no retirable)" }
                            ?: "Saldo del asistente: ${account!!.balance} créditos",
                        color = WowGold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }

    @Composable
    fun ConfigurationPanel(modifier: Modifier) {
        Column(
            modifier.border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape)
                .background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text("Configuración", color = WowGold, style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Activar asistente", Modifier.weight(1f), color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = enabled && session != null,
                    onCheckedChange = { enabled = it; settings.enabled = it },
                    enabled = session != null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = WowForeverDialogStyle.ink,
                        checkedTrackColor = WowForeverDialogStyle.gold,
                        uncheckedThumbColor = WowForeverDialogStyle.muted,
                        uncheckedTrackColor = WowForeverDialogStyle.background,
                        uncheckedBorderColor = WowForeverDialogStyle.border,
                    ),
                )
            }
            if (session == null) Text("Inicia sesión para activar el asistente.", color = WowMuted, style = MaterialTheme.typography.labelSmall)
            Text("Modo de respuesta", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = responseMode == AssistantResponseMode.VOICE,
                    onClick = { responseMode = AssistantResponseMode.VOICE; settings.responseMode = responseMode },
                    label = { Text("Voz") },
                    leadingIcon = { Icon(Icons.Default.Mic, contentDescription = null) },
                    trailingIcon = if (responseMode == AssistantResponseMode.VOICE) { { Icon(Icons.Default.Check, contentDescription = null) } } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = WowForeverDialogStyle.background,
                        labelColor = WowForeverDialogStyle.muted,
                        selectedContainerColor = WowGold,
                        selectedLabelColor = WowForeverDialogStyle.ink,
                        selectedLeadingIconColor = WowForeverDialogStyle.ink,
                        selectedTrailingIconColor = WowForeverDialogStyle.ink,
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp),
                )
                FilterChip(
                    selected = responseMode == AssistantResponseMode.TEXT,
                    onClick = { responseMode = AssistantResponseMode.TEXT; settings.responseMode = responseMode },
                    label = { Text("Texto") },
                    leadingIcon = { Icon(Icons.Default.TextFields, contentDescription = null) },
                    trailingIcon = if (responseMode == AssistantResponseMode.TEXT) { { Icon(Icons.Default.Check, contentDescription = null) } } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = WowForeverDialogStyle.background,
                        labelColor = WowForeverDialogStyle.muted,
                        selectedContainerColor = WowGold,
                        selectedLabelColor = WowForeverDialogStyle.ink,
                        selectedLeadingIconColor = WowForeverDialogStyle.ink,
                        selectedTrailingIconColor = WowForeverDialogStyle.ink,
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp),
                )
            }
        }
    }

    @Composable
    fun DonationPanel(modifier: Modifier) {
        Column(modifier.border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Donaciones", color = WowGold, style = MaterialTheme.typography.titleSmall)
            Text("Apoya el desarrollo de RealmDeck con una donación voluntaria. Usa el mismo correo que en tu cuenta del asistente.", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodySmall)
            Button(onClick = {
                runCatching { uriHandler.openUri("https://ko-fi.com/realmdeck") }
                    .onFailure { error = "No se pudo abrir Ko-fi." }
            }, modifier = Modifier.fillMaxWidth(), shape = WowForeverDialogStyle.shape,
                colors = ButtonDefaults.buttonColors(containerColor = WowGold, contentColor = WowForeverDialogStyle.ink)) {
                Text("Donar en Ko-fi ↗")
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                Modifier.widthIn(max = if (chatAccount) 840.dp else 640.dp).fillMaxWidth(0.94f)
                    .heightIn(max = minOf(760.dp, maxHeight * 0.92f)).frameBorder(),
                shape = WowForeverDialogStyle.shape,
                color = WowForeverDialogStyle.background,
            ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (chatAccount) "Asistente de chat de WoW" else "Asistente IA", Modifier.weight(1f), color = WowGold, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Close, "Cerrar", tint = WowGold) }
                }
                HorizontalDivider(color = WowForeverDialogStyle.border)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (chatAccount) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Activar chat de voz", Modifier.weight(1f), color = WowGold)
                            Switch(
                                checked = chatEnabled,
                                onCheckedChange = { chatEnabled = it; settings.chatEnabled = it },
                            )
                        }
                        Text("Toca el robot en partida y pulsa «Dictar y enviar». Por ejemplo, «Dile a Ana que no voy» envía «no voy» por susurro.", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (chatAccount && maxWidth >= 520.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AccountPanel(Modifier.weight(1f))
                                DonationPanel(Modifier.weight(1f))
                            }
                        } else if (chatAccount) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                DonationPanel(Modifier.fillMaxWidth())
                                AccountPanel(Modifier.fillMaxWidth())
                            }
                        } else if (maxWidth >= 560.dp) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                AccountPanel(Modifier.weight(1f))
                                ConfigurationPanel(Modifier.weight(1f))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                AccountPanel(Modifier.fillMaxWidth())
                                ConfigurationPanel(Modifier.fillMaxWidth())
                            }
                        }
                    }
                    if (!chatAccount) Column {
                        OutlinedButton(
                            onClick = {
                                runCatching { uriHandler.openUri("https://ko-fi.com/realmdeck") }
                                    .onFailure { error = "No se pudo abrir Ko-fi." }
                            },
                            shape = WowForeverDialogStyle.shape,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = WowGold),
                        ) { Text("Apoyar en Ko-fi ↗") }
                        Text(
                            "Al aportar, usa el mismo correo que en tu cuenta del Asistente IA.",
                            color = WowForeverDialogStyle.muted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (chatAccount) {
                        Text("La cuenta del asistente es independiente de tu cuenta de WoW.", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodySmall)
                    } else Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        TextButton(
                            onClick = { showHelp = !showHelp },
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = WowGold),
                        ) { Text(if (showHelp) "Ocultar ayuda" else "Cómo funciona") }
                        if (showHelp) {
                            Text(
                                "Consulta fuentes, dicta mensajes al chat y busca lugares. Las respuestas por voz las genera IA.",
                                color = WowForeverDialogStyle.muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "El puente del asistente se prepara al iniciar el juego. Para crear puntos de navegación, instala TomTom desde Addons y actívalo en WoW.",
                                color = WowForeverDialogStyle.muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "La cuenta es independiente de Battle.net y Classic Forever. El saldo del asistente no es retirable; algunas aportaciones incluyen su importe nominal en euros.",
                                color = WowForeverDialogStyle.muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(
                                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://foreverdb.net"))) },
                                contentPadding = PaddingValues(0.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = WowGold),
                            ) { Text("Datos de ForeverDB.net", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    account?.let { data ->
                        if (data.packs.isNotEmpty()) {
                            Text("Recargar créditos", color = WowGold, style = MaterialTheme.typography.titleSmall)
                            data.packs.forEach { pack ->
                                OutlinedButton(
                                    onClick = { run {
                                        val checkoutUrl = client.checkout(pack.id, UUID.randomUUID().toString())
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkoutUrl)))
                                    } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = WowForeverDialogStyle.gold),
                                ) { Text("${pack.label} · ${pack.credits} créditos") }
                            }
                        }
                        val eurBalance = data.eurValues?.first
                        val eurConsumed = data.eurValues?.second
                        val consumedPercent = data.consumedPercent
                        val remainingPercent = data.remainingPercent
                        LinearProgressIndicator(progress = { (consumedPercent / 100).toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp), color = WowGold, trackColor = WowGold.copy(alpha = 0.16f))
                        Text("Consumido: ${String.format(Locale.getDefault(), "%.2f", consumedPercent)}% · Disponible: ${String.format(Locale.getDefault(), "%.2f", remainingPercent)}%${if (eurBalance == null || eurConsumed == null) " (de créditos)" else " (de euros)"}", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.labelSmall)
                        Text(if (eurBalance != null && eurConsumed != null) "Uso: ${formatEUR(eurConsumed)} · Saldo: ${formatEUR(eurBalance)}" else "Uso: ${data.consumedCredits} · Saldo: ${data.balance} créditos", color = WowForeverDialogStyle.muted, style = MaterialTheme.typography.bodySmall)
                        TextButton(
                            onClick = {
                                val opening = !movementsExpanded
                                movementsExpanded = opening
                                if (opening && movementsUserId != data.user.id) {
                                    movements = emptyList(); movementCursor = null
                                    loadMovements(data.user.id)
                                }
                            },
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = WowGold),
                        ) {
                            Text(if (movementsExpanded) "Ocultar movimientos" else "Ver movimientos")
                        }
                        if (movementsExpanded) {
                            movements.forEach { MovementRow(it) }
                            if (movementsError != null) {
                                Text(movementsError!!, color = WowError, style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { loadMovements(data.user.id, if (movements.isEmpty()) null else movementCursor) }) { Text("Reintentar") }
                            }
                            if (movementsLoading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = WowForeverDialogStyle.gold, trackColor = WowForeverDialogStyle.panel)
                            if (!movementsLoading && movements.isEmpty() && movementsError == null) Text("Todavía no hay movimientos.", color = WowMuted, style = MaterialTheme.typography.bodySmall)
                            if (movementCursor != null && movementsError == null) TextButton(onClick = { loadMovements(data.user.id, movementCursor) }, enabled = !movementsLoading) { Text("Cargar más") }
                        }
                    }
                    if (session != null) {
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = WowForeverDialogStyle.gold, trackColor = WowForeverDialogStyle.panel)
                        if (status.isNotBlank()) Text(status, color = WowGold, style = MaterialTheme.typography.bodySmall)
                        error?.let { Text(it, color = WowError, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun MovementRow(movement: AssistantMovement) {
    val shownEUR = movement.amountEUR?.let { runCatching { BigDecimal(it) }.getOrNull() }
    Text(
        "${formatMovementDate(movement.createdAt)} · ${movement.kind} · ${shownEUR?.let(::formatEUR) ?: "${movement.credits} créditos"}",
        color = WowForeverDialogStyle.muted,
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun formatEUR(value: BigDecimal): String = NumberFormat.getCurrencyInstance(Locale.GERMANY).apply {
    minimumFractionDigits = 2
    maximumFractionDigits = 2
}.format(value)

private fun formatMovementDate(value: String): String = runCatching {
    DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.getDefault())
        .withZone(ZoneId.systemDefault()).format(Instant.parse(value))
}.getOrDefault(value)
