package app.gamenative.ui.component

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R

@Composable
internal fun Modifier.controllerTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean = false,
    onDone: () -> Unit = {},
): Modifier {
    var open by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val softwareKeyboard = LocalSoftwareKeyboardController.current
    val close = {
        open = false
        fieldFocus.requestFocus()
        Unit
    }

    if (open) {
        ControllerTextKeyboard(
            value = value,
            onValueChange = onValueChange,
            password = password,
            onDismiss = close,
            onDone = { close(); onDone() },
        )
    }

    return focusRequester(fieldFocus).onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        if (native.keyCode != KeyEvent.KEYCODE_BUTTON_A &&
            !(native.keyCode == KeyEvent.KEYCODE_DPAD_CENTER && ControllerNavigation.isController)
        ) return@onPreviewKeyEvent false

        when (native.action) {
            KeyEvent.ACTION_DOWN -> pressed = true
            KeyEvent.ACTION_UP -> {
                if (pressed && !native.isCanceled) {
                    softwareKeyboard?.hide()
                    open = true
                }
                pressed = false
            }
        }
        true
    }
}

@Composable
private fun ControllerTextKeyboard(
    value: String,
    onValueChange: (String) -> Unit,
    password: Boolean,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    var uppercase by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf(false) }
    val firstKeyFocus = remember { FocusRequester() }
    val erase = {
        if (value.isNotEmpty()) onValueChange(value.substring(0, value.offsetByCodePoints(value.length, -1)))
    }
    val rows = if (symbols) {
        listOf("1234567890", "!@#$%&*()-", "_+=[]{};:", "'\"\\|<>/?.,`~")
    } else {
        listOf("1234567890", "qwertyuiop", "asdfghjklñ", "zxcvbnm")
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ControllerModalInput {
            if (value.isEmpty()) onDismiss() else erase()
        }
        LaunchedEffect(Unit) { firstKeyFocus.requestFocus() }
        Surface(
            modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(0.96f),
            shape = RoundedCornerShape(8.dp),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.keyboard), style = MaterialTheme.typography.titleSmall)
                Text(
                    text = if (password) "•".repeat(value.codePointCount(0, value.length)) else value.ifEmpty { " " },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                rows.forEachIndexed { rowIndex, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEachIndexed { index, character ->
                            val text = if (uppercase && !symbols) character.uppercase() else character.toString()
                            ControllerKeyboardKey(
                                label = text,
                                onClick = { onValueChange(value + text) },
                                modifier = Modifier.weight(1f).then(
                                    if (rowIndex == 1 && index == 0) Modifier.focusRequester(firstKeyFocus) else Modifier,
                                ),
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ControllerKeyboardKey(
                        label = if (uppercase) "⇧ ABC" else "⇧ abc",
                        onClick = { uppercase = !uppercase },
                        modifier = Modifier.weight(1.2f),
                    )
                    ControllerKeyboardKey(
                        label = if (symbols) "ABC" else "#+=",
                        onClick = { symbols = !symbols },
                        modifier = Modifier.weight(1f),
                    )
                    ControllerKeyboardKey(
                        label = stringResource(R.string.controller_keyboard_space),
                        onClick = { onValueChange("$value ") },
                        modifier = Modifier.weight(2f),
                    )
                    ControllerKeyboardKey(label = "⌫", onClick = erase, modifier = Modifier.weight(1f))
                    ControllerKeyboardKey(
                        label = stringResource(R.string.done),
                        onClick = onDone,
                        modifier = Modifier.weight(1.2f),
                    )
                }
                ControllerNavigationLegend(
                    backLabel = stringResource(if (value.isEmpty()) R.string.controller_legend_back else R.string.delete),
                )
            }
        }
    }
}

@Composable
private fun ControllerKeyboardKey(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    var pressed by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = modifier.height(36.dp).focusHighlight(shape).onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (native.keyCode != KeyEvent.KEYCODE_BUTTON_A) return@onPreviewKeyEvent false
            when (native.action) {
                KeyEvent.ACTION_DOWN -> pressed = true
                KeyEvent.ACTION_UP -> {
                    if (pressed && !native.isCanceled) onClick()
                    pressed = false
                }
            }
            true
        },
        shape = shape,
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(label, maxLines = 1)
    }
}
