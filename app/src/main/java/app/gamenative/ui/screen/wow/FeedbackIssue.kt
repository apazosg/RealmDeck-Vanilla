package app.gamenative.ui.screen.wow

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.gamenative.BuildConfig
import app.gamenative.Diagnostics
import app.gamenative.R
import app.gamenative.ui.component.ControllerModalInput
import app.gamenative.ui.component.focusHighlight
import app.gamenative.ui.screen.wow.WowForeverDialogStyle.frameBorder
import app.gamenative.ui.theme.WowError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private enum class FeedbackKind { BUG, SUGGESTION }

@Composable
internal fun FeedbackIssueDialog(context: Context, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val statusBars = WindowInsetsCompat.Type.statusBars()
    val immersive = ViewCompat.getRootWindowInsets(LocalView.current)?.isVisible(statusBars) == false
    var kind by remember { mutableStateOf<FeedbackKind?>(null) }
    var description by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val ticket = created
    val style = WowForeverDialogStyle

    fun send() {
        val submittedKind = kind ?: return
        sending = true
        error = false
        val submittedDescription = description
        val gameSession = Diagnostics.feedbackGameSessionId()
        val payload = runCatching {
            JSONObject().put("kind", if (submittedKind == FeedbackKind.BUG) "bug" else "suggestion")
                .put("description", submittedDescription)
                .put("installationId", Diagnostics.installationId(context))
                .apply { gameSession?.let { put("sessionId", it) } }
                .put("model", Build.MODEL).put("appVersion", BuildConfig.VERSION_NAME)
        }.getOrNull()
        scope.launch {
            val result = payload?.let { withContext(Dispatchers.IO) { submitFeedback(it) } }
            sending = false
            if (result != null) created = result else error = true
        }
    }

    Dialog(
        onDismissRequest = { if (!sending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ControllerModalInput { if (!sending) onDismiss() }
        val editing = ticket == null && kind != null
        val wideForm = editing && LocalConfiguration.current.screenWidthDp >= 680
        val compact = wideForm && WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window, immersive) {
            // Match the launcher instead of spending scarce landscape space on a second status bar.
            if (immersive && window != null) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(statusBars)
                }
            }
        }
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme.copy(
                primary = style.gold,
                onPrimary = style.ink,
                secondaryContainer = style.gold,
                onSecondaryContainer = style.ink,
                onSurface = style.muted,
                onSurfaceVariant = style.muted,
                outline = style.gold.copy(alpha = 0.65f),
                error = WowError,
            ),
        ) {
            Surface(
                modifier = Modifier.safeDrawingPadding()
                    .padding(horizontal = 8.dp, vertical = if (compact) 2.dp else 8.dp)
                    .widthIn(max = if (wideForm) 800.dp else 520.dp)
                    .fillMaxWidth().frameBorder(),
                shape = style.shape,
                color = style.background,
                contentColor = style.muted,
            ) {
                val heading: @Composable () -> Unit = {
                    Text(
                        stringResource(if (ticket == null) R.string.feedback_title else R.string.feedback_created),
                        style = MaterialTheme.typography.titleMedium,
                        color = style.gold,
                    )
                }
                val kindPicker: @Composable (Modifier) -> Unit = { modifier ->
                    SingleChoiceSegmentedButtonRow(modifier) {
                        FeedbackKind.entries.forEachIndexed { index, option ->
                            val shape = SegmentedButtonDefaults.itemShape(index, FeedbackKind.entries.size)
                            SegmentedButton(
                                selected = false,
                                onClick = { kind = option },
                                shape = shape,
                                modifier = Modifier.focusHighlight(shape),
                            ) {
                                val label = if (option == FeedbackKind.BUG) R.string.feedback_bug else R.string.feedback_suggestion
                                Text(stringResource(label))
                            }
                        }
                    }
                }
                val descriptionStyle = MaterialTheme.typography.bodyLarge.let { body ->
                    if (compact) body.copy(lineHeight = MaterialTheme.typography.bodyMedium.lineHeight) else body
                }
                val descriptionField: @Composable (Modifier, Int, Int) -> Unit = { modifier, minLines, maxLines ->
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it.take(65000) },
                        modifier = modifier,
                        readOnly = sending,
                        textStyle = descriptionStyle,
                        label = { Text(stringResource(R.string.feedback_description)) },
                        minLines = minLines,
                        maxLines = maxLines,
                        shape = style.shape,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                }
                val errorNote: @Composable () -> Unit = {
                    if (error) Text(stringResource(R.string.feedback_error), color = WowError, style = MaterialTheme.typography.bodySmall)
                }
                val actions: @Composable () -> Unit = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onDismiss,
                            enabled = !sending,
                            modifier = Modifier.focusHighlight(style.shape),
                            shape = style.shape,
                        ) {
                            Text(stringResource(if (ticket == null) R.string.cancel else R.string.close))
                        }
                        if (ticket != null) {
                            Button(
                                onClick = { runCatching { uriHandler.openUri(ticket.second) } },
                                modifier = Modifier.focusHighlight(style.shape),
                                shape = style.shape,
                            ) {
                                Text(stringResource(R.string.feedback_issue_link, ticket.first))
                            }
                        } else if (editing) {
                            Button(
                                enabled = !sending && description.isNotBlank(),
                                modifier = Modifier.focusHighlight(style.shape),
                                shape = style.shape,
                                onClick = ::send,
                            ) {
                                Text(stringResource(if (sending) R.string.feedback_sending else R.string.feedback_send))
                            }
                        }
                    }
                }
                val panelPadding = Modifier.padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 8.dp)
                if (wideForm) {
                    BoxWithConstraints(panelPadding) {
                        // Allow for field insets (32 dp) and the floating label (8 dp).
                        val twoLineFormHeight = 40.dp + with(LocalDensity.current) { descriptionStyle.lineHeight.toDp() * 2 }
                        val lines = if (compact && maxHeight < twoLineFormHeight) 1 else 2
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                descriptionField(Modifier.fillMaxWidth(), lines, if (compact) lines else 4)
                                errorNote()
                            }
                            actions()
                        }
                    }
                } else {
                    Column(panelPadding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!editing) heading()
                        if (editing) {
                            Column(
                                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                descriptionField(Modifier.fillMaxWidth(), 2, 4)
                            }
                            errorNote()
                        } else if (ticket == null) {
                            kindPicker(Modifier.fillMaxWidth())
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            actions()
                        }
                    }
                }
            }
        }
    }
}

private fun submitFeedback(payload: JSONObject): Pair<Int, String>? {
    var connection: HttpURLConnection? = null
    return try {
        val request = URL("https://wow-forever-mali-backend.vercel.app/api/feedback/issues").openConnection() as HttpURLConnection
        connection = request
        request.requestMethod = "POST"
        request.connectTimeout = 15000
        request.readTimeout = 20000
        request.doOutput = true
        request.setRequestProperty("Content-Type", "application/json")
        request.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        if (request.responseCode != 201) return null
        val response = JSONObject(request.inputStream.bufferedReader().use { it.readText() })
        val number = response.getInt("number")
        val url = response.getString("url")
        if (number <= 0 || url != "https://github.com/apazosg/RealmDeck-Vanilla/issues/$number") null else number to url
    } catch (_: Exception) {
        null
    } finally {
        connection?.disconnect()
    }
}
