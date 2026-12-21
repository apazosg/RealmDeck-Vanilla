package app.gamenative.ui.screen.wow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import app.gamenative.ui.theme.WowGold
import app.gamenative.ui.component.focusHighlight
import app.gamenative.R

@Composable
internal fun WowLauncherPresentation(
    backgroundRes: Int = R.drawable.classic_forever_background,
    header: @Composable RowScope.() -> Unit,
    content: @Composable BoxWithConstraintsScope.(Boolean, Dp, Dp) -> Unit,
    footer: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0C1115))) {
        WowLauncherBackdrop(backgroundRes)
        Column(Modifier.fillMaxSize()) {
            WowLauncherHeader(content = header)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 36.dp, vertical = 10.dp)) {
                val compact = wowLauncherCompact(maxWidth, maxHeight)
                val mainWidth = wowLauncherMainWidth(maxWidth, compact)
                val quickWidth = wowLauncherQuickWidth(maxWidth, compact)
                content(compact, mainWidth, quickWidth)
            }
            WowLauncherFooter(content = footer)
        }
    }
}

@Composable
internal fun WowLauncherBackdrop(backgroundRes: Int) {
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.Image(
            painterResource(backgroundRes), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        )
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xD9000000), Color.Transparent, Color(0x99000000)))))
    }
}

internal fun wowLauncherCompact(maxWidth: Dp, maxHeight: Dp): Boolean = maxHeight < 560.dp || maxWidth < 760.dp

internal fun wowLauncherMainWidth(maxWidth: Dp, compact: Boolean): Dp =
    (maxWidth * if (compact) 0.52f else 0.58f).coerceAtMost(if (compact) 390.dp else 480.dp)

internal fun wowLauncherQuickWidth(maxWidth: Dp, compact: Boolean): Dp =
    (maxWidth * 0.25f).coerceAtMost(if (compact) 190.dp else 210.dp)

@Composable
internal fun WowLauncherActionRow(
    primaryLabel: String,
    primaryEnabled: Boolean,
    onPrimary: () -> Unit,
    filesLabel: String,
    onFiles: () -> Unit,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = onPrimary,
            enabled = primaryEnabled,
            modifier = Modifier.weight(1f).fillMaxSize().focusHighlight(RoundedCornerShape(5.dp)),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8A5728)),
            shape = RoundedCornerShape(5.dp),
        ) {
            Icon(primaryIcon, null, modifier = Modifier.size(18.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
            Text(primaryLabel, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, fontSize = 11.sp)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = onFiles,
            modifier = Modifier.width(122.dp).fillMaxSize().focusHighlight(RoundedCornerShape(5.dp)),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(5.dp),
        ) { Text(filesLabel, color = Color(0xFFC69A48), fontSize = 10.sp, maxLines = 1) }
    }
}

@Composable
internal fun WowLauncherSettingsButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp).background(Color(0xD9161A1D), RoundedCornerShape(5.dp)).focusHighlight(RoundedCornerShape(5.dp)), shape = RoundedCornerShape(5.dp)) {
        Icon(Icons.Default.Settings, contentDescription = null, tint = WowGold)
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.cf_launcher_settings), color = WowGold)
    }
}

@Composable
internal fun WowLauncherSettingsContent(
    onDismiss: () -> Unit,
    gameSettings: @Composable ColumnScope.() -> Unit,
    appSettings: @Composable ColumnScope.() -> Unit,
    legend: @Composable () -> Unit = {},
    showClose: Boolean = true,
) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
            val twoColumns = maxWidth >= 600.dp
            Surface(
                modifier = Modifier.widthIn(max = 1100.dp).fillMaxWidth().heightIn(max = 650.dp).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape),
                shape = WowForeverDialogStyle.shape,
                color = WowForeverDialogStyle.background,
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cf_launcher_settings), Modifier.weight(1f), color = WowGold, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                        if (showClose) TextButton(onClick = onDismiss, modifier = Modifier.focusHighlight(androidx.compose.material3.ButtonDefaults.textShape), colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = WowGold)) { Text(stringResource(R.string.cf_launcher_close)) }
                    }
                    HorizontalDivider(color = WowForeverDialogStyle.border)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    if (twoColumns) {
                        Row(Modifier.weight(1f, fill = false), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
                            Column(Modifier.weight(1f).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), content = gameSettings)
                            Column(Modifier.weight(1f).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp), content = appSettings)
                        }
                    } else {
                        Column(Modifier.weight(1f, fill = false).border(1.dp, WowForeverDialogStyle.border, WowForeverDialogStyle.shape).background(WowForeverDialogStyle.panel, WowForeverDialogStyle.shape).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            gameSettings()
                            appSettings()
                        }
                    }
                    legend()
                }
            }
    }
}

@Composable
internal fun WowLauncherHeader(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(Color(0xB3101215)).padding(start = 12.dp, top = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
internal fun WowLauncherFooter(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(Color(0xB3101215)).padding(start = 32.dp, end = 32.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
