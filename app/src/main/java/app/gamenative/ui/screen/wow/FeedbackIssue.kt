package app.gamenative.ui.screen.wow

import android.content.Context
import android.net.Uri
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

private enum class FeedbackKind { BUG, SUGGESTION }

@Composable
internal fun FeedbackIssueDialog(context: Context, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val statusBars = WindowInsetsCompat.Type.statusBars()
    val immersive = ViewCompat.getRootWindowInsets(LocalView.current)?.isVisible(statusBars) == false
    var kind by remember { mutableStateOf<FeedbackKind?>(null) }
    var description by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val style = WowForeverDialogStyle

    fun send() {
        val submittedKind = kind ?: return
        error = false
        val submittedDescription = description.trim()
        val title = submittedDescription.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120)
            ?: "RealmDeck Vanilla feedback"
        val body = buildString {
            appendLine(submittedDescription)
            appendLine()
            appendLine("- **Type:** ${if (submittedKind == FeedbackKind.BUG) "Bug report" else "Feature suggestion"}")
            appendLine("- **Installation ID:** ${Diagnostics.installationId(context)}")
            Diagnostics.feedbackGameSessionId()?.let { appendLine("- **Session ID:** $it") }
            appendLine("- **Device model:** ${Build.MODEL}")
            appendLine("- **Realmdeck version:** ${BuildConfig.VERSION_NAME}")
        }
        val url = Uri.parse("https://github.com/apazosg/RealmDeck-Vanilla/issues/new")
            .buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("body", body)
            .build()
        runCatching { uriHandler.openUri(url.toString()) }
            .onSuccess { onDismiss() }
            .onFailure { error = true }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ControllerModalInput { onDismiss() }
        val editing = kind != null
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
                        stringResource(R.string.feedback_title),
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
                            modifier = Modifier.focusHighlight(style.shape),
                            shape = style.shape,
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        if (editing) {
                            Button(
                                enabled = description.isNotBlank(),
                                modifier = Modifier.focusHighlight(style.shape),
                                shape = style.shape,
                                onClick = ::send,
                            ) {
                                Text(stringResource(R.string.feedback_send))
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
                        } else {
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
