package app.gamenative.ui.screen.wow

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ClassicForeverLoginOverlay(modifier: Modifier = Modifier) {
    val snapshot by ClassicForeverPatchDebug.snapshots.collectAsState()
    if (snapshot.sessionId == null) return

    key(snapshot.sessionId) {
        Column(
            modifier = modifier.widthIn(max = 400.dp),
            horizontalAlignment = Alignment.End,
        ) {
            ClassicForeverLoginFlowPanel(snapshot)
        }
    }
}
